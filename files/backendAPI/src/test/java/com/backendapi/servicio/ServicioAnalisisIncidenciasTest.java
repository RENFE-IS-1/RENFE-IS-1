package com.backendapi.servicio;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyIterable;
import static org.mockito.Mockito.*;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.StreamSupport;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;

import com.backendapi.modelo.Incidencia;
import com.backendapi.modelo.InformeImpactoIncidencias;
import com.backendapi.modelo.InformeImpactoIncidencias.ImpactoLinea;
import com.backendapi.modelo.OrigenIncidencia;
import com.backendapi.modelo.RolUsuario;
import com.backendapi.modelo.Usuario;
import com.backendapi.repositorio.IncidenciaRepository;

import modelo.Estacion;
import modelo.Linea;
import modelo.ParadaHorario;
import modelo.RetrasoParada;
import modelo.Viaje;
import repositorio.RedTransporte;

/**
 * Tests unitarios de ServicioAnalisisIncidencias (US-030).
 *
 * Usa una red pequeña inventada (líneas C3 y C4 y tres estaciones) y un repositorio simulado que
 * responde a las consultas a partir de una lista de incidencias en memoria, así que no necesita base
 * de datos ni Internet.
 */
class ServicioAnalisisIncidenciasTest {

    /** Hora fija para que los tests no dependan de cuándo se ejecutan. */
    private static final LocalDateTime AHORA = LocalDateTime.of(2026, 11, 23, 12, 0);

    /** Periodo de dos horas del lunes 23 por la mañana; su referencia es el lunes 16 a la misma hora. */
    private static final LocalDateTime DESDE = LocalDateTime.of(2026, 11, 23, 7, 0);
    private static final LocalDateTime HASTA = LocalDateTime.of(2026, 11, 23, 9, 0);

    private RedTransporte red;
    private IncidenciaRepository repositorio;
    private ServicioAnalisisIncidencias servicio;
    private final List<Incidencia> guardadas = new ArrayList<>();
    private final Usuario analista = usuario(1L, RolUsuario.ANALISTA);

    /**
     * Red de prueba: Aranjuez solo tiene la C3, Atocha tiene la C3 y la C4 y Parla solo la C4.
     * El repositorio simulado filtra "guardadas" igual que lo haría la consulta real.
     */
    @BeforeEach
    void preparar() {
        red = new RedTransporte();
        red.addLinea(new Linea("R_C3", "C3", "Aranjuez - Chamartín", "8F2D86"));
        red.addLinea(new Linea("R_C4", "C4", "Parla - Colmenar Viejo", "2C5AA0"));
        red.addEstacion(new Estacion("E_ARA", "Aranjuez", 40.03, -3.60));
        red.addEstacion(new Estacion("E_ATO", "Atocha", 40.40, -3.69));
        red.addEstacion(new Estacion("E_PAR", "Parla", 40.23, -3.77));
        red.addViaje(new Viaje("V_C3", "R_C3", "SVC"));
        red.addViaje(new Viaje("V_C4", "R_C4", "SVC"));
        red.addParadaHorario(new ParadaHorario("V_C3", 28800, 28800, "E_ARA", 1));
        red.addParadaHorario(new ParadaHorario("V_C3", 30000, 30000, "E_ATO", 2));
        red.addParadaHorario(new ParadaHorario("V_C4", 28800, 28800, "E_PAR", 1));
        red.addParadaHorario(new ParadaHorario("V_C4", 30000, 30000, "E_ATO", 2));
        red.addExcepcionCalendario("SVC", LocalDate.of(2026, 11, 1), 1);
        red.addExcepcionCalendario("SVC", LocalDate.of(2026, 12, 31), 1);
        red.setHorariosTiempoRealActivos(true);

        repositorio = mock(IncidenciaRepository.class);
        when(repositorio.buscarSolapadasConPeriodo(any(), any())).thenAnswer(inv -> {
            LocalDateTime desde = inv.getArgument(0);
            LocalDateTime hasta = inv.getArgument(1);
            return guardadas.stream()
                    .filter(i -> i.getInicio().isBefore(hasta) && (i.getFin() == null || i.getFin().isAfter(desde)))
                    .toList();
        });
        when(repositorio.findFirstByOrigenNotOrderByInicioAsc(any())).thenAnswer(inv ->
                guardadas.stream().filter(i -> i.getOrigen() != inv.getArgument(0))
                        .min(Comparator.comparing(Incidencia::getInicio)));
        when(repositorio.findAllById(anyIterable())).thenAnswer(inv -> {
            Iterable<Long> ids = inv.getArgument(0);
            List<Long> lista = StreamSupport.stream(ids.spliterator(), false).toList();
            return guardadas.stream().filter(i -> lista.contains(i.getId())).toList();
        });
        servicio = new ServicioAnalisisIncidencias(repositorio, red);
    }

    /** Crea un usuario con id y rol. */
    private static Usuario usuario(long id, RolUsuario rol) {
        Usuario u = new Usuario("Usuario " + id, "u" + id + "@cercanias.es", "hash", rol, true);
        ReflectionTestUtils.setField(u, "id", id);
        return u;
    }

    /** Guarda una incidencia en el repositorio simulado; fin null = sigue activa. */
    private Incidencia guardar(String linea, OrigenIncidencia origen, LocalDateTime inicio, LocalDateTime fin) {
        Incidencia i = new Incidencia(linea, "RETRASO", "Prueba", origen, null, inicio);
        if (fin != null) i.finalizar(fin);
        ReflectionTestUtils.setField(i, "id", (long) guardadas.size() + 1);
        guardadas.add(i);
        return i;
    }

    /** Analiza el periodo DESDE-HASTA de todas las líneas. */
    private InformeImpactoIncidencias analizarPeriodo() {
        return servicio.analizarImpacto(analista, DESDE, HASTA, null, null, AHORA);
    }

    /** Busca el impacto de una línea en el informe. */
    private static ImpactoLinea impacto(InformeImpactoIncidencias informe, String linea) {
        return informe.lineasAfectadas().stream().filter(i -> i.linea().equals(linea)).findFirst().orElseThrow();
    }

    /** Comprueba que una llamada falla con el código HTTP indicado. */
    private static void esperarError(HttpStatus estado, Runnable llamada) {
        ResponseStatusException e = assertThrows(ResponseStatusException.class, llamada::run);
        assertEquals(estado, e.getStatusCode());
    }

    // ---------- Permisos ----------

    /** Solo un analista puede ver el análisis: un viajero o un gestor reciben 403. */
    @Test
    void soloAnalista_viajeroYGestorReciben403() {
        esperarError(HttpStatus.FORBIDDEN, () ->
                servicio.analizarImpacto(usuario(2L, RolUsuario.VIAJERO), DESDE, HASTA, null, null, AHORA));
        esperarError(HttpStatus.FORBIDDEN, () ->
                servicio.analizarImpacto(usuario(3L, RolUsuario.GESTOR), DESDE, HASTA, null, null, AHORA));
    }

    // ---------- Criterio 1: elegir periodos, líneas e incidencias ----------

    /** Sin línea ni incidencias se analizan todas las líneas con incidencias en el periodo. */
    @Test
    void sinFiltros_analizaLasLineasConIncidenciasEnElPeriodo() {
        guardar("C3", OrigenIncidencia.AVISO_OFICIAL, DESDE, DESDE.plusMinutes(30));
        guardar("C4", OrigenIncidencia.DETECCION_PROPIA, DESDE.plusMinutes(10), DESDE.plusMinutes(20));
        guardar("C4", OrigenIncidencia.DETECCION_PROPIA, HASTA.plusHours(1), HASTA.plusHours(2)); // fuera

        InformeImpactoIncidencias informe = analizarPeriodo();

        assertEquals(List.of("C3", "C4"), informe.lineasAfectadas().stream().map(ImpactoLinea::linea).toList());
        assertEquals(2, informe.incidencias().size());
    }

    /** Con ?linea= solo se analiza esa línea, aunque se escriba en minúsculas. */
    @Test
    void conLinea_analizaSoloEsaLinea() {
        guardar("C3", OrigenIncidencia.AVISO_OFICIAL, DESDE, DESDE.plusMinutes(30));
        guardar("C4", OrigenIncidencia.AVISO_OFICIAL, DESDE, DESDE.plusMinutes(30));

        InformeImpactoIncidencias informe = servicio.analizarImpacto(analista, DESDE, HASTA, "c4", null, AHORA);

        assertEquals("C4", informe.lineaSeleccionada());
        assertEquals(List.of("C4"), informe.lineasAfectadas().stream().map(ImpactoLinea::linea).toList());
        assertEquals(1, informe.incidencias().size());
    }

    /** Una línea que no existe en la red da 400. */
    @Test
    void lineaInexistente_da400() {
        esperarError(HttpStatus.BAD_REQUEST, () -> servicio.analizarImpacto(analista, DESDE, HASTA, "C99", null, AHORA));
    }

    /** Al elegir una incidencia sin fechas, el periodo es el de la propia incidencia. */
    @Test
    void conIncidenciaSinFechas_usaElPeriodoDeLaIncidencia() {
        Incidencia i = guardar("C3", OrigenIncidencia.AVISO_OFICIAL, DESDE, DESDE.plusMinutes(45));

        InformeImpactoIncidencias informe = servicio.analizarImpacto(analista, null, null, null, List.of(i.getId()), AHORA);

        assertEquals(DESDE, informe.periodo().desde());
        assertEquals(DESDE.plusMinutes(45), informe.periodo().hasta());
        assertEquals(45, informe.incidencias().get(0).minutosEnPeriodo());
        assertEquals(100.0, impacto(informe, "C3").observado().porcentajeTiempoAfectado());
    }

    /** Una incidencia que no existe da 404 y una que no estuvo en el periodo da 400. */
    @Test
    void incidenciaInexistenteOFueraDelPeriodo_daError() {
        Incidencia fuera = guardar("C3", OrigenIncidencia.AVISO_OFICIAL, HASTA.plusHours(1), HASTA.plusHours(2));

        esperarError(HttpStatus.NOT_FOUND, () -> servicio.analizarImpacto(analista, DESDE, HASTA, null, List.of(99L), AHORA));
        esperarError(HttpStatus.BAD_REQUEST, () -> servicio.analizarImpacto(analista, DESDE, HASTA, null, List.of(fuera.getId()), AHORA));
    }

    /** Si se eligen línea e incidencias, las incidencias tienen que ser de esa línea. */
    @Test
    void incidenciaDeOtraLinea_da400() {
        Incidencia c3 = guardar("C3", OrigenIncidencia.AVISO_OFICIAL, DESDE, DESDE.plusMinutes(30));
        esperarError(HttpStatus.BAD_REQUEST, () -> servicio.analizarImpacto(analista, DESDE, HASTA, "C4", List.of(c3.getId()), AHORA));
    }

    /** Periodos no válidos: al revés, en el futuro o de más de un año. */
    @Test
    void periodoNoValido_da400() {
        esperarError(HttpStatus.BAD_REQUEST, () -> servicio.analizarImpacto(analista, HASTA, DESDE, null, null, AHORA));
        esperarError(HttpStatus.BAD_REQUEST, () -> servicio.analizarImpacto(analista, AHORA.plusHours(1), AHORA.plusHours(2), null, null, AHORA));
        esperarError(HttpStatus.BAD_REQUEST, () -> servicio.analizarImpacto(analista, AHORA.minusDays(400), AHORA, null, null, AHORA));
    }

    // ---------- Criterio 2: indicadores y comparación con la referencia ----------

    /**
     * Dos incidencias que se solapan cuentan los minutos una sola vez, y lo que cae fuera del periodo
     * no cuenta: 6:30-7:30 y 7:15-8:00 dan 60 minutos dentro de 7:00-9:00, el 50 % del periodo.
     */
    @Test
    void indicadores_cuentanUnaVezLosSolapesYRecortanAlPeriodo() {
        guardar("C3", OrigenIncidencia.AVISO_OFICIAL, DESDE.minusMinutes(30), DESDE.plusMinutes(30));
        guardar("C3", OrigenIncidencia.DETECCION_PROPIA, DESDE.plusMinutes(15), DESDE.plusMinutes(60));

        var observado = impacto(analizarPeriodo(), "C3").observado();

        assertEquals(InformeImpactoIncidencias.OBSERVADO, observado.tipoResultado());
        assertEquals(2, observado.numeroIncidencias());
        assertEquals(60, observado.minutosConIncidencia());
        assertEquals(50.0, observado.porcentajeTiempoAfectado());
        assertEquals(1, observado.incidenciasPorOrigen().get(OrigenIncidencia.AVISO_OFICIAL));
        assertEquals(1, observado.incidenciasPorOrigen().get(OrigenIncidencia.DETECCION_PROPIA));
    }

    /** Las declaraciones de viajeros se suman en el indicador. */
    @Test
    void indicadores_sumanLosViajerosQueDeclararon() {
        Incidencia declarada = guardar("C3", OrigenIncidencia.DECLARADA_POR_USUARIO, DESDE, DESDE.plusMinutes(30));
        declarada.sumarDeclarante(DESDE);
        declarada.sumarDeclarante(DESDE);

        assertEquals(2, impacto(analizarPeriodo(), "C3").observado().declaracionesViajeros());
    }

    /**
     * Un periodo de una semana o menos se compara con el mismo periodo una semana antes, con los
     * mismos indicadores, y se da la diferencia.
     */
    @Test
    void referencia_esLaSemanaAnteriorYSeCalculaLaDiferencia() {
        guardar("C3", OrigenIncidencia.AVISO_OFICIAL, DESDE, DESDE.plusMinutes(60));                    // 60 min
        guardar("C3", OrigenIncidencia.DETECCION_PROPIA, DESDE.minusDays(7), DESDE.minusDays(7).plusMinutes(12)); // 12 min

        InformeImpactoIncidencias informe = analizarPeriodo();
        ImpactoLinea c3 = impacto(informe, "C3");

        assertEquals(DESDE.minusDays(7), informe.periodoReferencia().desde());
        assertEquals(HASTA.minusDays(7), informe.periodoReferencia().hasta());
        assertTrue(c3.comparacionDisponible());
        assertNull(c3.motivoSinComparacion());
        assertEquals(12, c3.referencia().minutosConIncidencia());
        assertEquals(48, c3.diferencia().minutosConIncidencia());
        assertEquals(0, c3.diferencia().numeroIncidencias());
        assertEquals(40.0, c3.diferencia().puntosPorcentaje());
    }

    /** Un periodo de más de una semana se compara con el periodo de la misma duración justo anterior. */
    @Test
    void referencia_dePeriodoLargo_esElPeriodoAnterior() {
        LocalDateTime desde = AHORA.minusDays(10);
        guardar("C3", OrigenIncidencia.AVISO_OFICIAL, AHORA.minusDays(30), AHORA.minusDays(30).plusHours(1));

        InformeImpactoIncidencias informe = servicio.analizarImpacto(analista, desde, AHORA, null, null, AHORA);

        assertEquals(AHORA.minusDays(20), informe.periodoReferencia().desde());
        assertEquals(desde, informe.periodoReferencia().hasta());
    }

    /**
     * Si el histórico empieza después del inicio de la referencia, no se compara: los datos no lo
     * permiten. Se explica el motivo y se añade a las limitaciones.
     */
    @Test
    void sinHistoricoDeReferencia_noCompara() {
        guardar("C3", OrigenIncidencia.AVISO_OFICIAL, DESDE, DESDE.plusMinutes(30));

        InformeImpactoIncidencias informe = analizarPeriodo();
        ImpactoLinea c3 = impacto(informe, "C3");

        assertFalse(informe.cobertura().referenciaCubierta());
        assertFalse(c3.comparacionDisponible());
        assertNull(c3.referencia());
        assertNull(c3.diferencia());
        assertNotNull(c3.motivoSinComparacion());
        assertTrue(informe.limitaciones().stream().anyMatch(t -> t.contains("No se compara con la referencia")));
    }

    /** Un aviso de Renfe que empezó hace meses no demuestra que haya datos del periodo anterior: no se compara. */
    @Test
    void avisoOficialAntiguo_noCuentaComoHistorico() {
        guardar("C3", OrigenIncidencia.AVISO_OFICIAL, DESDE.minusMonths(2), null);
        guardar("C3", OrigenIncidencia.DETECCION_PROPIA, DESDE.plusMinutes(5), DESDE.plusMinutes(30));

        InformeImpactoIncidencias informe = analizarPeriodo();

        assertEquals(DESDE.plusMinutes(5), informe.cobertura().primerRegistroIncidencias());
        assertFalse(impacto(informe, "C3").comparacionDisponible());
    }

    /** Un periodo que llega al futuro solo se mide hasta ahora, y la referencia dura lo mismo. */
    @Test
    void periodoQueLlegaAlFuturo_seMideHastaAhora() {
        guardar("C3", OrigenIncidencia.AVISO_OFICIAL, AHORA.minusMinutes(30), null); // activa

        InformeImpactoIncidencias informe = servicio.analizarImpacto(analista, AHORA.minusHours(1), AHORA.plusHours(1), "C3", null, AHORA);

        assertEquals(60, informe.periodo().minutosObservables());
        assertEquals(60, informe.periodoReferencia().minutosObservables());
        assertEquals(30, impacto(informe, "C3").observado().minutosConIncidencia());
        assertEquals(50.0, impacto(informe, "C3").observado().porcentajeTiempoAfectado());
    }

    // ---------- Criterio 3: zonas y líneas afectadas y cobertura ----------

    /** Las líneas salen ordenadas de la más perjudicada (más minutos con incidencia) a la menos. */
    @Test
    void lineas_ordenadasDeMasAMenosPerjudicada() {
        guardar("C3", OrigenIncidencia.AVISO_OFICIAL, DESDE, DESDE.plusMinutes(10));
        guardar("C4", OrigenIncidencia.AVISO_OFICIAL, DESDE, DESDE.plusMinutes(90));

        assertEquals(List.of("C4", "C3"), analizarPeriodo().lineasAfectadas().stream().map(ImpactoLinea::linea).toList());
    }

    /**
     * Con incidencia solo en la C3, Aranjuez se queda sin alternativa y Atocha no (tiene la C4).
     * El resultado va marcado como ESTIMADO.
     */
    @Test
    void accesibilidad_marcaLasEstacionesSinAlternativa() {
        guardar("C3", OrigenIncidencia.AVISO_OFICIAL, DESDE, DESDE.plusMinutes(30));

        var acc = impacto(analizarPeriodo(), "C3").accesibilidad();

        assertEquals(InformeImpactoIncidencias.ESTIMADO, acc.tipoResultado());
        assertEquals(2, acc.estacionesDeLinea());
        assertEquals(1, acc.estacionesConAlternativa());
        assertEquals(List.of("Aranjuez"), acc.estacionesSinAlternativa());
        assertEquals(50.0, acc.porcentajeSinAlternativa());
        assertNotNull(acc.supuesto());
    }

    /** Si la C3 y la C4 tienen incidencias a la vez, Atocha también se queda sin alternativa. */
    @Test
    void accesibilidad_sinAlternativaSiTodasLasLineasTienenIncidencias() {
        guardar("C3", OrigenIncidencia.AVISO_OFICIAL, DESDE, DESDE.plusMinutes(30));
        guardar("C4", OrigenIncidencia.AVISO_OFICIAL, DESDE, DESDE.plusMinutes(30));

        assertEquals(List.of("Aranjuez", "Atocha"),
                impacto(analizarPeriodo(), "C3").accesibilidad().estacionesSinAlternativa());
    }

    /** La cobertura dice desde cuándo hay histórico, cuántas incidencias se usaron y si los horarios cubren el periodo. */
    @Test
    void cobertura_describeLosDatosUsados() {
        guardar("C3", OrigenIncidencia.DETECCION_PROPIA, DESDE.minusDays(20), DESDE.minusDays(20).plusMinutes(5));
        guardar("C3", OrigenIncidencia.AVISO_OFICIAL, DESDE, DESDE.plusMinutes(30));

        var cobertura = analizarPeriodo().cobertura();

        assertEquals(DESDE.minusDays(20), cobertura.primerRegistroIncidencias());
        assertTrue(cobertura.periodoCubierto());
        assertTrue(cobertura.referenciaCubierta());
        assertEquals(1, cobertura.incidenciasEnPeriodo());
        assertEquals(0, cobertura.incidenciasEnReferencia());
        assertTrue(cobertura.horariosVigentesEnPeriodo());
        assertTrue(cobertura.tiempoRealDisponible());
    }

    /** Si los horarios GTFS ya caducaron en el periodo, se indica en la cobertura y en las limitaciones. */
    @Test
    void cobertura_avisaDeHorariosCaducados() {
        LocalDateTime desde = LocalDateTime.of(2027, 1, 10, 7, 0);
        guardar("C3", OrigenIncidencia.AVISO_OFICIAL, desde, desde.plusMinutes(30));

        InformeImpactoIncidencias informe = servicio.analizarImpacto(analista, desde, desde.plusHours(2), null, null, desde.plusDays(1));

        assertFalse(informe.cobertura().horariosVigentesEnPeriodo());
        assertTrue(informe.limitaciones().stream().anyMatch(t -> t.contains("horarios GTFS")));
    }

    // ---------- Criterio 4: observado frente a estimado y limitaciones ----------

    /** Las limitaciones siempre explican la falta de histórico de retrasos y que no se atribuye causalidad. */
    @Test
    void limitaciones_explicanFaltaDeDatosYNoCausalidad() {
        List<String> limitaciones = analizarPeriodo().limitaciones();

        assertTrue(limitaciones.stream().anyMatch(t -> t.contains("no guarda el histórico de retrasos")));
        assertTrue(limitaciones.stream().anyMatch(t -> t.contains("no demuestran")));
        assertTrue(limitaciones.stream().anyMatch(t -> t.contains("estimación")));
    }

    /**
     * Con una incidencia activa y un periodo que llega a ahora se dan los retrasos actuales de la línea.
     * Solo cuentan los trenes de Madrid: el del GTFS y el que empieza por "10"; el "50..." (otro núcleo)
     * se ignora aunque su trip_id diga C3.
     */
    @Test
    void retrasoActual_soloTrenesDeMadrid() {
        guardar("C3", OrigenIncidencia.DETECCION_PROPIA, AHORA.minusMinutes(30), null);
        Map<String, List<RetrasoParada>> retrasos = new HashMap<>();
        retrasos.put("V_C3", List.of(RetrasoParada.deTodoElViaje(900)));          // GTFS, C3, 15 min
        retrasos.put("1099C3-", List.of(RetrasoParada.deTodoElViaje(300)));       // Madrid, 5 min
        retrasos.put("5099C3-", List.of(RetrasoParada.deTodoElViaje(3600)));      // Valencia: no cuenta
        red.reemplazarRetrasos(retrasos);

        var retraso = impacto(servicio.analizarImpacto(analista, AHORA.minusHours(1), AHORA, null, null, AHORA), "C3").retrasoActual();

        assertEquals(InformeImpactoIncidencias.OBSERVADO, retraso.tipoResultado());
        assertEquals(2, retraso.trenesConDatos());
        assertEquals(1, retraso.trenesConRetrasoDe10MinutosOMas());
        assertEquals(10.0, retraso.retrasoMedioMinutos());
    }

    /** En un periodo pasado no hay retrasos actuales: la aplicación no guarda el histórico de retrasos. */
    @Test
    void retrasoActual_noSeDaEnPeriodosPasados() {
        guardar("C3", OrigenIncidencia.AVISO_OFICIAL, DESDE, DESDE.plusMinutes(30));
        assertNull(impacto(analizarPeriodo(), "C3").retrasoActual());
    }

    /** El método auxiliar de línea de un tren ignora los trip_id de otros núcleos. */
    @Test
    void lineaDeViajeMadrid_filtraOtrosNucleos() {
        assertEquals("C3", servicio.lineaDeViajeMadrid("V_C3"));
        assertEquals("C4a", servicio.lineaDeViajeMadrid("1012C4A99"));
        assertNull(servicio.lineaDeViajeMadrid("4012C3-"));
        assertNull(servicio.lineaDeViajeMadrid(null));
    }

    /** Sin incidencias en el periodo el informe sale vacío pero con cobertura y limitaciones. */
    @Test
    void sinIncidencias_informeVacioConLimitaciones() {
        InformeImpactoIncidencias informe = analizarPeriodo();
        assertTrue(informe.lineasAfectadas().isEmpty());
        assertNull(informe.cobertura().primerRegistroIncidencias());
        assertFalse(informe.limitaciones().isEmpty());
        verify(repositorio, atLeastOnce()).buscarSolapadasConPeriodo(any(), any());
        assertEquals(Set.of(), Set.copyOf(informe.incidenciasSeleccionadas()));
    }
}
