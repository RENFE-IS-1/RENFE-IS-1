package com.backendapi;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.client.ExpectedCount.never;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;

import com.backendapi.modelo.EstadoHorarios;

import consultas.ConsultaLlegadas;
import loader.AlmacenGTFS;
import loader.DescargadorGTFS;
import loader.GtfsDePrueba;
import modelo.Llegada;
import modelo.Ruta;
import repositorio.RedTransporte;
import servicio.ServicioBuscadorRutas;

/**
 * US-033: regla de la comprobación diaria, validación del ZIP y cambio de horarios sin parar la app.
 * Renfe se simula con MockRestServiceServer y el día con un reloj fijo: nada sale a Internet.
 */
class ActualizadorHorariosTest {

    private static final String URL = "https://renfe-pruebas.test/fomento_transit.zip";
    private static final MediaType ZIP = MediaType.parseMediaType("application/zip");
    private static final ZoneId MADRID = ZoneId.of("Europe/Madrid");
    private static final LocalDate HOY = LocalDate.of(2026, 11, 29);

    @TempDir
    Path raiz;

    private final RestTemplate restTemplate = new RestTemplate();
    private final MockRestServiceServer renfe = MockRestServiceServer.bindTo(restTemplate).build();
    private final RelojMovible reloj = new RelojMovible(HOY);

    private AlmacenGTFS almacen;
    private RedTransporte red;

    /** Reloj que se puede adelantar para simular el día siguiente. */
    private static final class RelojMovible extends Clock {
        private Instant ahora;
        RelojMovible(LocalDate dia) { ahora = dia.atTime(4, 0).atZone(MADRID).toInstant(); }
        void pasarDias(int dias) { ahora = ahora.plusSeconds(dias * 86_400L); }
        @Override public ZoneId getZone() { return MADRID; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return ahora; }
    }

    /** Arranca como la app: con una copia en el "repositorio" de la línea C1 válida hasta {@code fin}. */
    private void arrancarConCopia(LocalDate fin, LocalDate fechaArchivos) throws IOException {
        Path repo = raiz.resolve("data");
        Files.createDirectories(repo);
        for (Map.Entry<String, String> e : GtfsDePrueba.archivos("C1", fin.minusDays(30), fin).entrySet()) {
            Path p = repo.resolve(e.getKey());
            Files.writeString(p, e.getValue());
            Files.setLastModifiedTime(p, FileTime.from(fechaArchivos.atTime(12, 0).atZone(MADRID).toInstant()));
        }
        almacen = new AlmacenGTFS(repo.toString(), raiz.resolve("descargas").toString());
        red = almacen.cargarAlArrancar();
    }

    private ActualizadorHorarios actualizador(int minEstaciones, double proporcionMinViajes) {
        DescargadorGTFS descargador = new DescargadorGTFS(restTemplate, 1_000_000, 10_000_000);
        return new ActualizadorHorarios(red, almacen, descargador,
                new ActualizadorHorarios.Configuracion(URL, true, 7, 7, minEstaciones, 1, proporcionMinViajes), reloj);
    }

    private ActualizadorHorarios actualizador() {
        return actualizador(2, 0.5);
    }

    private void renfeResponde(Map<String, String> archivos) {
        renfe.expect(requestTo(URL)).andRespond(withSuccess(GtfsDePrueba.zip(archivos), ZIP));
    }

    private String lineaCargada() {
        return red.getAllLineas().get(0).getShortName();
    }

    /** Carpetas que quedan dentro de la de descargas (no debe quedar ninguna temporal). */
    private List<String> carpetasDeDescargas() throws IOException {
        Path descargas = raiz.resolve("descargas");
        if (!Files.exists(descargas)) return List.of();
        try (Stream<Path> hijos = Files.list(descargas)) {
            return hijos.map(p -> p.getFileName().toString()).sorted().toList();
        }
    }

    // --- Regla de la comprobación diaria ---

    @Test
    void noDescargaSiQuedanMuchosDiasYLaCopiaEsReciente() throws IOException {
        arrancarConCopia(HOY.plusDays(20), HOY.minusDays(2));
        renfe.expect(never(), requestTo(URL));

        assertEquals(ActualizadorHorarios.Resultado.NO_HACIA_FALTA, actualizador().comprobar());
        renfe.verify();
    }

    @Test
    void enElLimiteDeSieteDiasTodaviaNoDescarga() throws IOException {
        arrancarConCopia(HOY.plusDays(7), HOY.minusDays(7));
        renfe.expect(never(), requestTo(URL));

        assertEquals(ActualizadorHorarios.Resultado.NO_HACIA_FALTA, actualizador().comprobar());
        assertNull(actualizador().motivoParaDescargar(HOY));
    }

    @Test
    void descargaSiQuedanMenosDeSieteDias() throws IOException {
        arrancarConCopia(HOY.plusDays(6), HOY.minusDays(1));
        assertTrue(actualizador().motivoParaDescargar(HOY).contains("quedan 6 días"));
        renfeResponde(GtfsDePrueba.archivos("C2", HOY, HOY.plusDays(30)));

        assertEquals(ActualizadorHorarios.Resultado.ACTUALIZADO, actualizador().comprobar());

        assertEquals("C2", lineaCargada());
        assertEquals(HOY.plusDays(30), red.getFinValidez());
        renfe.verify();
    }

    @Test
    void descargaSiLaCopiaTieneMasDeUnaSemana() throws IOException {
        arrancarConCopia(HOY.plusDays(20), HOY.minusDays(8));
        assertTrue(actualizador().motivoParaDescargar(HOY).contains("8 días"));
        renfeResponde(GtfsDePrueba.archivos("C2", HOY, HOY.plusDays(30)));

        assertEquals(ActualizadorHorarios.Resultado.ACTUALIZADO, actualizador().comprobar());
        assertEquals("C2", lineaCargada());
    }

    @Test
    void descargaSiLosHorariosYaHanCaducado() throws IOException {
        arrancarConCopia(HOY.minusDays(8), HOY.minusDays(30)); // como el GTFS del repo, caducado el 21/11
        assertTrue(actualizador().motivoParaDescargar(HOY).contains("caducaron"));
        renfeResponde(GtfsDePrueba.archivos("C2", HOY, HOY.plusDays(30)));

        assertEquals(ActualizadorHorarios.Resultado.ACTUALIZADO, actualizador().comprobar());
        assertEquals(EstadoHorarios.VIGENTE, actualizador().estado().estado());
    }

    /** Arranque sin horarios: la primera comprobación los descarga. */
    @Test
    void sinHorariosCargadosLosDescarga() throws IOException {
        almacen = new AlmacenGTFS(raiz.resolve("vacio").toString(), raiz.resolve("descargas").toString());
        red = almacen.cargarAlArrancar();
        assertEquals("no hay horarios cargados", actualizador().motivoParaDescargar(HOY));
        renfeResponde(GtfsDePrueba.archivos("C2", HOY, HOY.plusDays(30)));

        assertEquals(ActualizadorHorarios.Resultado.ACTUALIZADO, actualizador().comprobar());
        assertEquals(3, red.getAllEstaciones().size());
    }

    // --- ZIP válido: se guarda en disco y sustituye la red ---

    @Test
    void zipValidoSeGuardaEnDiscoYSeUsaAlReiniciar() throws IOException {
        arrancarConCopia(HOY.plusDays(3), HOY.minusDays(1));
        renfeResponde(GtfsDePrueba.archivos("C2", HOY, HOY.plusDays(30)));
        ActualizadorHorarios actualizador = actualizador();

        actualizador.comprobar();

        assertEquals(List.of("actual"), carpetasDeDescargas());
        EstadoHorarios estado = actualizador.estado();
        assertEquals("DESCARGA", estado.origen());
        assertEquals(reloj.instant(), estado.fechaCopia());
        assertEquals(reloj.instant(), estado.ultimaActualizacion());
        assertNull(estado.ultimoError());
        // Si la app se reinicia y Renfe no responde, arranca con esta copia
        AlmacenGTFS trasReiniciar = new AlmacenGTFS(raiz.resolve("data").toString(), raiz.resolve("descargas").toString());
        assertEquals(HOY.plusDays(30), trasReiniciar.cargarAlArrancar().getFinValidez());
    }

    /** El buscador y las llegadas creados al arrancar usan los horarios nuevos sin reiniciar la app. */
    @Test
    void rutasYLlegadasUsanLosHorariosNuevosSinReiniciar() throws IOException {
        arrancarConCopia(HOY.plusDays(3), HOY.minusDays(1));
        ServicioBuscadorRutas buscador = new ServicioBuscadorRutas(red);
        ConsultaLlegadas llegadas = new ConsultaLlegadas(red);
        LocalDateTime manana = HOY.plusDays(1).atTime(7, 0);
        assertEquals("C1", primeraLinea(buscador.buscarRutas(red.getEstacion("A"), red.getEstacion("B"), manana)));
        assertEquals("C1", llegadas.proximasLlegadas(red.getEstacion("B"), manana, 1).get(0).linea().getShortName());
        renfeResponde(GtfsDePrueba.archivos("C2", HOY, HOY.plusDays(30)));

        actualizador().comprobar();

        assertEquals("C2", primeraLinea(buscador.buscarRutas(red.getEstacion("A"), red.getEstacion("B"), manana)));
        List<Llegada> nuevas = llegadas.proximasLlegadas(red.getEstacion("B"), manana, 1);
        assertEquals("C2", nuevas.get(0).linea().getShortName());
        assertEquals("T1C2", nuevas.get(0).tripId(), "es el tren de los horarios nuevos");
        // Con los horarios nuevos ya hay trenes dentro de 20 días
        assertFalse(buscador.buscarRutas(red.getEstacion("A"), red.getEstacion("B"), HOY.plusDays(20).atTime(7, 0)).isEmpty());
    }

    private static String primeraLinea(List<Ruta> rutas) {
        assertFalse(rutas.isEmpty(), "debería haber al menos una ruta");
        return rutas.get(0).getTramos().get(0).getLinea().getShortName();
    }

    // --- ZIP que no sirve: se rechaza y se mantiene la red anterior ---

    @Test
    void zipSinCalendarSeRechazaYSeMantieneLaRedAnterior() throws IOException {
        arrancarConCopia(HOY.plusDays(3), HOY.minusDays(1));
        Map<String, String> sinCalendar = new LinkedHashMap<>(GtfsDePrueba.archivos("C2", HOY, HOY.plusDays(30)));
        sinCalendar.remove("calendar.txt");
        renfeResponde(sinCalendar);
        ActualizadorHorarios actualizador = actualizador();

        assertEquals(ActualizadorHorarios.Resultado.FALLO, actualizador.comprobar());

        assertEquals("C1", lineaCargada());
        assertEquals(HOY.plusDays(3), red.getFinValidez());
        assertTrue(actualizador.estado().ultimoError().contains("calendar.txt"));
        assertEquals("REPOSITORIO", actualizador.estado().origen());
        assertEquals(List.of(), carpetasDeDescargas(), "no quedan carpetas temporales");
    }

    @Test
    void zipCorruptoSeRechaza() throws IOException {
        arrancarConCopia(HOY.plusDays(3), HOY.minusDays(1));
        renfe.expect(requestTo(URL)).andRespond(withSuccess("esto no es un zip", ZIP));
        ActualizadorHorarios actualizador = actualizador();

        assertEquals(ActualizadorHorarios.Resultado.FALLO, actualizador.comprobar());
        assertEquals("C1", lineaCargada());
        assertTrue(actualizador.estado().ultimoError().contains("ZIP"));
    }

    @Test
    void zipCasiVacioSeRechazaPorTenerPocasEstaciones() throws IOException {
        arrancarConCopia(HOY.plusDays(3), HOY.minusDays(1));
        renfeResponde(GtfsDePrueba.archivos("C2", HOY, HOY.plusDays(30)));
        ActualizadorHorarios actualizador = actualizador(50, 0.5); // pide 50 estaciones y el ZIP trae 3

        assertEquals(ActualizadorHorarios.Resultado.FALLO, actualizador.comprobar());
        assertEquals("C1", lineaCargada());
        assertTrue(actualizador.estado().ultimoError().contains("3 estaciones"));
    }

    @Test
    void zipYaCaducadoSeRechaza() throws IOException {
        arrancarConCopia(HOY.plusDays(3), HOY.minusDays(1));
        renfeResponde(GtfsDePrueba.archivos("C2", HOY.minusDays(30), HOY.minusDays(1)));
        ActualizadorHorarios actualizador = actualizador();

        assertEquals(ActualizadorHorarios.Resultado.FALLO, actualizador.comprobar());
        assertTrue(actualizador.estado().ultimoError().contains("caducado"));
    }

    /** Comparación con la versión anterior: muchos menos viajes que la actual indica un GTFS erróneo. */
    @Test
    void zipConMuchosMenosViajesQueElActualSeRechaza() throws IOException {
        arrancarConCopia(HOY.plusDays(3), HOY.minusDays(1));
        Map<String, String> unViaje = new LinkedHashMap<>(GtfsDePrueba.archivos("C2", HOY, HOY.plusDays(30)));
        unViaje.put("trips.txt", "route_id,service_id,trip_id\n10TC2,SVC,T1C2\n");
        renfeResponde(unViaje);
        ActualizadorHorarios actualizador = actualizador(2, 0.9); // 1 viaje frente a 2: menos del 90 %

        assertEquals(ActualizadorHorarios.Resultado.FALLO, actualizador.comprobar());
        assertEquals("C1", lineaCargada());
        assertTrue(actualizador.estado().ultimoError().contains("cambia demasiado"));
    }

    @Test
    void zipMasAntiguoQueElActualSeRechaza() throws IOException {
        arrancarConCopia(HOY.plusDays(5), HOY.minusDays(1));
        renfeResponde(GtfsDePrueba.archivos("C2", HOY, HOY.plusDays(3)));
        ActualizadorHorarios actualizador = actualizador();

        assertEquals(ActualizadorHorarios.Resultado.FALLO, actualizador.comprobar());
        assertTrue(actualizador.estado().ultimoError().contains("más antiguo"));
    }

    /** Criterio 5: si Renfe falla, se sigue con lo que había y se reintenta al día siguiente. */
    @Test
    void siRenfeFallaSeReintentaAlDiaSiguiente() throws IOException {
        arrancarConCopia(HOY.plusDays(3), HOY.minusDays(1));
        renfe.expect(requestTo(URL)).andRespond(withServerError());
        renfeResponde(GtfsDePrueba.archivos("C2", HOY, HOY.plusDays(30)));
        ActualizadorHorarios actualizador = actualizador();

        assertEquals(ActualizadorHorarios.Resultado.FALLO, actualizador.comprobar());
        EstadoHorarios trasFallo = actualizador.estado();
        assertNotNull(trasFallo.ultimoError());
        assertEquals(reloj.instant(), trasFallo.ultimoFallo());
        assertEquals("C1", lineaCargada());

        reloj.pasarDias(1);
        assertEquals(ActualizadorHorarios.Resultado.ACTUALIZADO, actualizador.comprobar());
        assertEquals("C2", lineaCargada());
        assertNull(actualizador.estado().ultimoError());
        renfe.verify();
    }

    @Test
    void desactivadoNoDescargaNada() throws IOException {
        arrancarConCopia(HOY.minusDays(8), HOY.minusDays(30));
        renfe.expect(never(), requestTo(URL));
        ActualizadorHorarios desactivado = new ActualizadorHorarios(red, almacen,
                new DescargadorGTFS(restTemplate, 1_000_000, 10_000_000),
                new ActualizadorHorarios.Configuracion(URL, false, 7, 7, 2, 1, 0.5), reloj);

        assertEquals(ActualizadorHorarios.Resultado.DESACTIVADO, desactivado.comprobar());
        desactivado.comprobarCadaDia();
        renfe.verify();
    }

    // --- Estado para la web (criterio 6) ---

    @Test
    void estadoVigenteConMuchosDias() throws IOException {
        arrancarConCopia(HOY.plusDays(10), HOY);
        EstadoHorarios estado = actualizador().estado();

        assertEquals(EstadoHorarios.VIGENTE, estado.estado());
        assertEquals(10L, estado.diasRestantes());
        assertEquals(HOY.plusDays(10), estado.validoHasta());
        assertEquals("Horarios válidos hasta el 09/12/2026.", estado.mensaje());
    }

    @Test
    void estadoPorCaducarConMenosDeTresDias() throws IOException {
        arrancarConCopia(HOY.plusDays(2), HOY);
        EstadoHorarios estado = actualizador().estado();

        assertEquals(EstadoHorarios.POR_CADUCAR, estado.estado());
        assertEquals("Los horarios caducan el 01/12/2026 (quedan 2 días).", estado.mensaje());
    }

    @Test
    void estadoCaducado() throws IOException {
        arrancarConCopia(LocalDate.of(2026, 11, 21), HOY.minusDays(15));
        EstadoHorarios estado = actualizador().estado();

        assertEquals(EstadoHorarios.CADUCADO, estado.estado());
        assertEquals(-8L, estado.diasRestantes());
        assertTrue(estado.mensaje().startsWith("Los horarios caducaron el 21/11/2026"));
    }

    @Test
    void estadoSinDatos() {
        almacen = new AlmacenGTFS(raiz.resolve("vacio").toString(), raiz.resolve("descargas").toString());
        red = almacen.cargarAlArrancar();
        EstadoHorarios estado = actualizador().estado();

        assertEquals(EstadoHorarios.SIN_DATOS, estado.estado());
        assertNull(estado.diasRestantes());
        assertEquals("NINGUNO", estado.origen());
    }
}
