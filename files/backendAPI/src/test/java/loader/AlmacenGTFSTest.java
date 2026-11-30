package loader;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import repositorio.RedTransporte;

/** US-033: qué horarios se cargan al arrancar y cómo se guarda en disco una copia descargada. */
class AlmacenGTFSTest {

    private static final LocalDate INICIO = LocalDate.of(2026, 11, 29);
    private static final LocalDate FIN = LocalDate.of(2026, 12, 28);

    @TempDir
    Path raiz;

    private Path repo() { return raiz.resolve("data"); }
    private Path descargas() { return raiz.resolve("descargas"); }

    private AlmacenGTFS almacen() {
        return new AlmacenGTFS(repo().toString(), descargas().toString());
    }

    private static void escribir(Path carpeta, Map<String, String> archivos) throws IOException {
        Files.createDirectories(carpeta);
        for (Map.Entry<String, String> e : archivos.entrySet()) Files.writeString(carpeta.resolve(e.getKey()), e.getValue());
    }

    @Test
    void sinCopiaDescargadaUsaLaDelRepositorio() throws IOException {
        escribir(repo(), GtfsDePrueba.archivos("C1", INICIO, FIN));
        AlmacenGTFS almacen = almacen();

        RedTransporte red = almacen.cargarAlArrancar();

        assertEquals(3, red.getAllEstaciones().size());
        assertEquals(AlmacenGTFS.Origen.REPOSITORIO, almacen.getOrigen());
        assertNotNull(almacen.getFechaCopia());
    }

    /** Criterio 7: si Renfe no responde al arrancar, se usa la última copia guardada en disco. */
    @Test
    void conCopiaDescargadaLaPrefiereALaDelRepositorio() throws IOException {
        escribir(repo(), GtfsDePrueba.archivos("C1", INICIO.minusMonths(1), FIN.minusMonths(1)));
        Path temporal = almacen().crearDirectorioTemporal();
        escribir(temporal, GtfsDePrueba.archivos("C5", INICIO, FIN));
        Instant descarga = Instant.parse("2026-11-29T03:00:00Z");
        almacen().instalar(temporal, descarga, "https://renfe-pruebas.test/gtfs.zip");

        AlmacenGTFS almacen = almacen(); // como si la app se reiniciara
        RedTransporte red = almacen.cargarAlArrancar();

        assertEquals(FIN, red.getFinValidez());
        assertEquals("C5", red.getAllLineas().get(0).getShortName());
        assertEquals(AlmacenGTFS.Origen.DESCARGA, almacen.getOrigen());
        assertEquals(descarga, almacen.getFechaCopia());
    }

    @Test
    void instalarSustituyeLaCopiaAnteriorYNoDejaCarpetasTemporales() throws IOException {
        AlmacenGTFS almacen = almacen();
        Path primera = almacen.crearDirectorioTemporal();
        escribir(primera, GtfsDePrueba.archivos("C1", INICIO, FIN));
        almacen.instalar(primera, Instant.parse("2026-11-20T03:00:00Z"), "https://a.test/z.zip");
        Path segunda = almacen.crearDirectorioTemporal();
        escribir(segunda, GtfsDePrueba.archivos("C2", INICIO, FIN));
        almacen.instalar(segunda, Instant.parse("2026-11-29T03:00:00Z"), "https://a.test/z.zip");

        try (var hijos = Files.list(descargas())) {
            assertEquals(1, hijos.count(), "solo queda la carpeta 'actual'");
        }
        assertTrue(Files.readString(descargas().resolve("actual/routes.txt")).contains("C2"));
        assertTrue(Files.exists(descargas().resolve("actual/descarga.properties")));
        assertEquals(AlmacenGTFS.Origen.DESCARGA, almacen.getOrigen());
    }

    /** Si la copia descargada está dañada, se vuelve a la del repositorio en vez de arrancar vacío. */
    @Test
    void copiaDescargadaIlegibleVuelveALaDelRepositorio() throws IOException {
        escribir(repo(), GtfsDePrueba.archivos("C1", INICIO, FIN));
        Path actual = descargas().resolve("actual");
        escribir(actual, Map.of("stops.txt", "stop_id,stop_name,stop_lat,stop_lon\nA,Origen,no-es-un-numero,-3\n",
                "stop_times.txt", "trip_id,arrival_time,departure_time,stop_id,stop_sequence\n"));
        AlmacenGTFS almacen = almacen();

        RedTransporte red = almacen.cargarAlArrancar();

        assertEquals(3, red.getAllEstaciones().size());
        assertEquals(AlmacenGTFS.Origen.REPOSITORIO, almacen.getOrigen());
    }

    /** Arranque sin red ni copia local: la app arranca con un aviso en vez de romperse. */
    @Test
    void sinNingunaCopiaArrancaConLaRedVacia() {
        AlmacenGTFS almacen = almacen();

        RedTransporte red = assertDoesNotThrow(almacen::cargarAlArrancar);

        assertTrue(red.getAllEstaciones().isEmpty());
        assertNull(red.getFinValidez());
        assertEquals(AlmacenGTFS.Origen.NINGUNO, almacen.getOrigen());
        assertNull(almacen.getFechaCopia());
    }

    /** Un puntero de Git LFS (sin 'git lfs pull') no se toma por horarios. */
    @Test
    void punteroDeGitLfsNoSeCargaYNoRompeElArranque() throws IOException {
        escribir(repo(), GtfsDePrueba.archivos("C1", INICIO, FIN));
        Files.writeString(repo().resolve("stop_times.txt"),
                "version https://git-lfs.github.com/spec/v1\noid sha256:abc\nsize 273251412\n");
        AlmacenGTFS almacen = almacen();

        RedTransporte red = assertDoesNotThrow(almacen::cargarAlArrancar);

        assertTrue(red.getAllEstaciones().isEmpty());
        assertEquals(AlmacenGTFS.Origen.NINGUNO, almacen.getOrigen());
        assertFalse(Files.exists(descargas()));
    }
}
