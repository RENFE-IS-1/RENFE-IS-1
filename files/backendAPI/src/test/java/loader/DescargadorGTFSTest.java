package loader;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;

/** US-033: descarga y descompresión del ZIP del GTFS con un Renfe simulado (MockRestServiceServer). */
class DescargadorGTFSTest {

    private static final String URL = "https://renfe-pruebas.test/fomento_transit.zip";
    private static final MediaType ZIP = MediaType.parseMediaType("application/zip");
    private static final LocalDate INICIO = LocalDate.of(2026, 11, 29);
    private static final LocalDate FIN = LocalDate.of(2026, 12, 28);

    @TempDir
    Path destino;

    private final RestTemplate restTemplate = new RestTemplate();
    private final MockRestServiceServer servidor = MockRestServiceServer.bindTo(restTemplate).build();

    private DescargadorGTFS descargador(long maxZip, long maxDescomprimido) {
        return new DescargadorGTFS(restTemplate, maxZip, maxDescomprimido);
    }

    @Test
    void descargaYDescomprimeLosArchivosGtfs() throws IOException {
        servidor.expect(requestTo(URL)).andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(GtfsDePrueba.zip(GtfsDePrueba.archivos("C1", INICIO, FIN)), ZIP));

        descargador(1_000_000, 1_000_000).descargar(URL, destino);

        for (String archivo : DescargadorGTFS.OBLIGATORIOS) assertTrue(Files.isRegularFile(destino.resolve(archivo)), archivo);
        assertTrue(Files.readString(destino.resolve("calendar.txt")).contains("20261228"));
        assertFalse(Files.exists(destino.resolve("descarga.zip.tmp")), "el ZIP temporal se borra");
        servidor.verify();
    }

    /** Riesgo "ZIP malicioso": un nombre con ../ o con carpetas no se escribe fuera del destino. */
    @Test
    void ignoraArchivosConRutasPeligrosasOQueNoSonDelGtfs() throws IOException {
        Map<String, String> archivos = new LinkedHashMap<>(GtfsDePrueba.archivos("C1", INICIO, FIN));
        archivos.put("../fuera.txt", "malicioso");
        archivos.put("carpeta/stops.txt", "otro");
        archivos.put("virus.exe", "MZ");
        servidor.expect(requestTo(URL)).andRespond(withSuccess(GtfsDePrueba.zip(archivos), ZIP));

        descargador(1_000_000, 1_000_000).descargar(URL, destino);

        assertFalse(Files.exists(destino.getParent().resolve("fuera.txt")));
        assertFalse(Files.exists(destino.resolve("carpeta")));
        assertFalse(Files.exists(destino.resolve("virus.exe")));
        assertTrue(Files.readString(destino.resolve("stops.txt")).contains("Origen"));
    }

    @Test
    void errorDelServidorLanzaIOException() {
        servidor.expect(requestTo(URL)).andRespond(withServerError());

        IOException e = assertThrows(IOException.class, () -> descargador(1_000_000, 1_000_000).descargar(URL, destino));
        assertTrue(e.getMessage().contains("No se pudo descargar"), e.getMessage());
    }

    @Test
    void tiempoDeEsperaAgotadoLanzaIOException() {
        servidor.expect(requestTo(URL)).andRespond(withException(new SocketTimeoutException("Read timed out")));

        IOException e = assertThrows(IOException.class, () -> descargador(1_000_000, 1_000_000).descargar(URL, destino));
        assertTrue(e.getMessage().contains("timed out"), e.getMessage());
    }

    /** Un ZIP que dice pesar más del máximo se rechaza sin leerlo. */
    @Test
    void rechazaZipQueDeclaraUnTamanoEnorme() {
        HttpHeaders cabeceras = new HttpHeaders();
        cabeceras.setContentLength(5_000_000_000L);
        servidor.expect(requestTo(URL)).andRespond(withSuccess(new byte[10], ZIP).headers(cabeceras));

        IOException e = assertThrows(IOException.class, () -> descargador(1_000_000, 1_000_000).descargar(URL, destino));
        assertTrue(e.getMessage().contains("máximo"), e.getMessage());
    }

    /** Aunque no diga su tamaño, la descarga se corta al pasar del máximo. */
    @Test
    void cortaLaDescargaAlPasarDelMaximo() {
        byte[] zip = GtfsDePrueba.zip(GtfsDePrueba.archivos("C1", INICIO, FIN));
        servidor.expect(requestTo(URL)).andRespond(withSuccess(zip, ZIP));

        IOException e = assertThrows(IOException.class, () -> descargador(zip.length / 2, 1_000_000).descargar(URL, destino));
        assertTrue(e.getMessage().contains("máximo"), e.getMessage());
    }

    /** "Bomba ZIP": pocos bytes comprimidos que al descomprimir ocupan muchísimo. */
    @Test
    void cortaLaDescompresionAlPasarDelMaximo() {
        Map<String, String> archivos = new LinkedHashMap<>(GtfsDePrueba.archivos("C1", INICIO, FIN));
        archivos.put("shapes.txt", "x");
        archivos.put("stop_times.txt", "trip_id\n" + "0".repeat(2_000_000));
        servidor.expect(requestTo(URL)).andRespond(withSuccess(GtfsDePrueba.zip(archivos), ZIP));

        IOException e = assertThrows(IOException.class, () -> descargador(1_000_000, 1_000_000).descargar(URL, destino));
        assertTrue(e.getMessage().contains("descomprimido"), e.getMessage());
    }

    @Test
    void archivoQueNoEsUnZipLanzaIOException() {
        servidor.expect(requestTo(URL)).andRespond(withSuccess("<html>Error</html>", MediaType.TEXT_HTML));

        IOException e = assertThrows(IOException.class, () -> descargador(1_000_000, 1_000_000).descargar(URL, destino));
        assertTrue(e.getMessage().contains("ZIP"), e.getMessage());
    }

    /** Riesgo "contenido malicioso": solo se descarga por HTTPS. */
    @Test
    void rechazaUrlsQueNoSonHttps() {
        IOException e = assertThrows(IOException.class,
                () -> descargador(1_000_000, 1_000_000).descargar("http://renfe-pruebas.test/gtfs.zip", destino));
        assertTrue(e.getMessage().contains("https"), e.getMessage());
        servidor.verify(); // no se ha hecho ninguna petición
    }

    @Test
    void zipSinArchivosGtfsLanzaIOException() {
        servidor.expect(requestTo(URL)).andRespond(withSuccess(GtfsDePrueba.zip(Map.of("leeme.md", "hola")), ZIP));

        IOException e = assertThrows(IOException.class, () -> descargador(1_000_000, 1_000_000).descargar(URL, destino));
        assertEquals("El ZIP no contiene ningún archivo GTFS.", e.getMessage());
    }
}
