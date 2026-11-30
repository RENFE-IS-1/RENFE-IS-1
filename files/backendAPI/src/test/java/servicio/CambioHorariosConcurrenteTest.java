package servicio;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import consultas.ConsultaLlegadas;
import loader.GTFSLoader;
import loader.GtfsDePrueba;
import modelo.Llegada;
import modelo.Ruta;
import repositorio.RedTransporte;

/**
 * US-033, riesgo "errores de concurrencia al cambiar la red": las búsquedas que están en marcha
 * mientras se cambian los horarios no fallan ni mezclan datos de las dos versiones.
 */
class CambioHorariosConcurrenteTest {

    private static final LocalDate INICIO = LocalDate.of(2026, 11, 29);
    private static final LocalDate FIN = LocalDate.of(2026, 12, 28);
    private static final LocalDateTime SALIDA = LocalDateTime.of(2026, 12, 1, 7, 0);

    @TempDir
    Path carpeta;

    private RedTransporte cargar(String linea) throws IOException {
        Path dir = carpeta.resolve(linea);
        Files.createDirectories(dir);
        for (Map.Entry<String, String> e : GtfsDePrueba.archivos(linea, INICIO, FIN).entrySet()) {
            Files.writeString(dir.resolve(e.getKey()), e.getValue());
        }
        RedTransporte red = new RedTransporte();
        new GTFSLoader().cargarDesdeDirectorio(dir.toString(), red);
        return red;
    }

    @Test
    void busquedasDuranteElCambioNoFallanNiMezclanHorarios() throws Exception {
        RedTransporte red = cargar("C1");
        RedTransporte conC1 = cargar("C1");
        RedTransporte conC2 = cargar("C2");
        ServicioBuscadorRutas buscador = new ServicioBuscadorRutas(red);
        ConsultaLlegadas llegadas = new ConsultaLlegadas(red);

        AtomicBoolean seguir = new AtomicBoolean(true);
        Set<String> lineasVistas = ConcurrentHashMap.newKeySet();
        ExecutorService hilos = Executors.newFixedThreadPool(6);
        try {
            List<Future<Integer>> trabajos = new ArrayList<>();
            for (int h = 0; h < 6; h++) {
                trabajos.add(hilos.submit(() -> {
                    int hechas = 0;
                    while (seguir.get() || hechas < 20) {
                        // Siempre una ruta A→C con dos trenes de la MISMA línea: si se mezclaran
                        // horarios viejos y nuevos saldría vacía, con dos líneas o con un error
                        List<Ruta> rutas = buscador.buscarRutas(red.getEstacion("A"), red.getEstacion("C"), SALIDA);
                        assertEquals(1, rutas.size(), "siempre una ruta");
                        Set<String> lineas = ConcurrentHashMap.newKeySet();
                        rutas.get(0).getTramos().forEach(t -> lineas.add(t.getLinea().getShortName()));
                        assertEquals(1, lineas.size(), "todos los tramos de la misma versión: " + lineas);
                        lineasVistas.addAll(lineas);

                        List<Llegada> proximas = llegadas.proximasLlegadas(red.getEstacion("B"), SALIDA, 5);
                        // Dos trenes por B al día: los de hoy y los de mañana, todos de la misma versión
                        assertEquals(4, proximas.size(), "las llegadas a B de hoy y mañana");
                        assertEquals(1, proximas.stream().map(l -> l.linea().getShortName()).distinct().count());
                        hechas++;
                    }
                    return hechas;
                }));
            }
            for (int i = 0; i < 200; i++) {
                red.reemplazarHorarios(i % 2 == 0 ? conC2 : conC1);
                Thread.onSpinWait();
            }
            seguir.set(false);
            for (Future<Integer> t : trabajos) assertTrue(t.get(30, TimeUnit.SECONDS) >= 20);
        } finally {
            hilos.shutdownNow();
        }
        assertEquals(200, red.getVersionHorarios());
        assertTrue(lineasVistas.contains("C1") || lineasVistas.contains("C2"));
    }

    /** Un cambio de horarios espera a que termine la consulta que los está leyendo. */
    @Test
    void elCambioEsperaALasConsultasEnMarcha() throws Exception {
        RedTransporte red = cargar("C1");
        RedTransporte conC2 = cargar("C2");
        java.util.concurrent.CountDownLatch dentro = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch soltar = new java.util.concurrent.CountDownLatch(1);
        ExecutorService hilos = Executors.newFixedThreadPool(2);
        try {
            Future<String> lectura = hilos.submit(() -> red.leerHorarios(() -> {
                String antes = red.getAllLineas().get(0).getShortName();
                dentro.countDown();
                try { soltar.await(5, TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                return antes + "-" + red.getAllLineas().get(0).getShortName();
            }));
            dentro.await(5, TimeUnit.SECONDS);
            Future<?> cambio = hilos.submit(() -> red.reemplazarHorarios(conC2));
            Thread.sleep(100);
            assertEquals(0, red.getVersionHorarios(), "el cambio todavía espera");
            soltar.countDown();
            assertEquals("C1-C1", lectura.get(5, TimeUnit.SECONDS), "la consulta terminó con los horarios con los que empezó");
            cambio.get(5, TimeUnit.SECONDS);
            assertEquals("C2", red.getAllLineas().get(0).getShortName());
        } finally {
            hilos.shutdownNow();
        }
    }
}
