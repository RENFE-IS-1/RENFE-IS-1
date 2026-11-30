package loader;

import org.springframework.http.HttpMethod;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestTemplate;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Enumeration;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * US-033: descarga el ZIP del GTFS de Renfe y lo descomprime en una carpeta.
 *
 * Por seguridad (riesgo "ZIP malicioso o gigante"):
 * - solo acepta direcciones https;
 * - corta la descarga si el ZIP pasa de un tamaño máximo, y lo mismo al descomprimir (un ZIP
 *   pequeño puede esconder gigas de datos);
 * - solo extrae los archivos GTFS conocidos, por su nombre exacto y sin carpetas, así ningún nombre
 *   raro como "../../algo" puede escribir fuera de la carpeta de destino.
 */
public class DescargadorGTFS {

    /** Archivos del GTFS que se extraen (los demás, como shapes.txt, no los usa la app). */
    static final List<String> ARCHIVOS = List.of("agency.txt", "calendar.txt", "calendar_dates.txt",
            "routes.txt", "stops.txt", "stop_times.txt", "transfers.txt", "trips.txt");

    /** Archivos sin los que el GTFS no sirve. */
    public static final List<String> OBLIGATORIOS = List.of("stops.txt", "routes.txt", "trips.txt",
            "stop_times.txt", "calendar.txt");

    private final RestTemplate restTemplate;
    private final long maxBytesZip;
    private final long maxBytesDescomprimido;

    public DescargadorGTFS(long timeoutMs, long maxBytesZip, long maxBytesDescomprimido) {
        this(crearRestTemplate(timeoutMs), maxBytesZip, maxBytesDescomprimido);
    }

    /** Para los tests, con un RestTemplate que responde con datos simulados. */
    public DescargadorGTFS(RestTemplate restTemplate, long maxBytesZip, long maxBytesDescomprimido) {
        this.restTemplate = restTemplate;
        this.maxBytesZip = maxBytesZip;
        this.maxBytesDescomprimido = maxBytesDescomprimido;
    }

    private static RestTemplate crearRestTemplate(long timeoutMs) {
        SimpleClientHttpRequestFactory fabrica = new SimpleClientHttpRequestFactory();
        fabrica.setConnectTimeout(Duration.ofMillis(timeoutMs));
        fabrica.setReadTimeout(Duration.ofMillis(timeoutMs));
        return new RestTemplate(fabrica);
    }

    /**
     * Descarga el ZIP de {@code url} y deja sus archivos GTFS en {@code destino} (una carpeta vacía).
     *
     * @throws IOException si la descarga o el ZIP fallan; el mensaje explica el motivo
     */
    public void descargar(String url, Path destino) throws IOException {
        if (url == null || !url.toLowerCase().startsWith("https://")) {
            throw new IOException("La URL del GTFS tiene que empezar por https:// (es '" + url + "').");
        }
        Path zip = destino.resolve("descarga.zip.tmp");
        try {
            descargarZip(url, zip);
            descomprimir(zip, destino);
        } catch (IOException e) {
            throw e;
        } catch (RuntimeException e) {
            // Errores de RestTemplate: HTTP 4xx/5xx, tiempo de espera agotado, sin conexión...
            throw new IOException("No se pudo descargar el GTFS de " + url + ": " + e.getMessage(), e);
        } finally {
            Files.deleteIfExists(zip);
        }
    }

    private void descargarZip(String url, Path zip) {
        restTemplate.execute(URI.create(url), HttpMethod.GET, null, respuesta -> {
            long declarado = respuesta.getHeaders().getContentLength();
            if (declarado > maxBytesZip) {
                throw new IOException("El ZIP pesa " + declarado + " bytes y el máximo es " + maxBytesZip + ".");
            }
            try (InputStream in = respuesta.getBody(); OutputStream out = Files.newOutputStream(zip)) {
                copiarConLimite(in, out, maxBytesZip, "El ZIP descargado pasa del máximo de " + maxBytesZip + " bytes.");
            }
            return null;
        });
    }

    private void descomprimir(Path zip, Path destino) throws IOException {
        long total = 0;
        int extraidos = 0;
        try (ZipFile archivo = new ZipFile(zip.toFile())) {
            Enumeration<? extends ZipEntry> entradas = archivo.entries();
            while (entradas.hasMoreElements()) {
                ZipEntry entrada = entradas.nextElement();
                String nombre = entrada.getName();
                // Solo nombres exactos de la lista: nada de carpetas ni "../" (zip slip)
                if (entrada.isDirectory() || !ARCHIVOS.contains(nombre)) continue;
                try (InputStream in = archivo.getInputStream(entrada);
                     OutputStream out = Files.newOutputStream(destino.resolve(nombre))) {
                    total += copiarConLimite(in, out, maxBytesDescomprimido - total,
                            "El ZIP descomprimido pasa del máximo de " + maxBytesDescomprimido + " bytes.");
                }
                extraidos++;
            }
        } catch (java.util.zip.ZipException e) {
            throw new IOException("El archivo descargado no es un ZIP válido: " + e.getMessage(), e);
        }
        if (extraidos == 0) throw new IOException("El ZIP no contiene ningún archivo GTFS.");
    }

    /** Copia como mucho {@code limite} bytes; si hay más, lanza una IOException con el mensaje. */
    private static long copiarConLimite(InputStream in, OutputStream out, long limite, String mensaje) throws IOException {
        byte[] buffer = new byte[64 * 1024];
        long copiados = 0;
        int leidos;
        while ((leidos = in.read(buffer)) != -1) {
            copiados += leidos;
            if (copiados > limite) throw new IOException(mensaje);
            out.write(buffer, 0, leidos);
        }
        return copiados;
    }
}
