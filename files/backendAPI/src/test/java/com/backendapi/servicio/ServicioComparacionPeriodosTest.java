package com.backendapi.servicio;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import com.backendapi.modelo.Incidencia;
import com.backendapi.modelo.OrigenIncidencia;
import com.backendapi.modelo.RolUsuario;
import com.backendapi.modelo.Usuario;
import com.backendapi.repositorio.IncidenciaRepository;
import com.backendapi.servicio.ServicioComparacionPeriodos.FilaComparacion;
import com.backendapi.servicio.ServicioComparacionPeriodos.IndicadorComparacion;
import com.backendapi.servicio.ServicioComparacionPeriodos.InformeComparacionPeriodos;

import modelo.Linea;
import modelo.ServicioCalendario;
import repositorio.RedTransporte;

/**
 * Pruebas de US-029 (comparar indicadores entre dos periodos). El repositorio de incidencias es
 * simulado y la red es una red de prueba con un calendario del 01/12 al 30/12/2026, como los
 * horarios oficiales de diciembre; así no hace falta base de datos ni descargar horarios.
 */
class ServicioComparacionPeriodosTest {

    private static final ZoneId MADRID = ZoneId.of("Europe/Madrid");
    private static final LocalDate INICIO_HORARIOS = LocalDate.of(2026, 12, 1);
    private static final LocalDateTime AHORA = LocalDateTime.of(2026, 12, 20, 12, 0);

    private IncidenciaRepository incidencias;
    private RedTransporte red;
    private ServicioComparacionPeriodos servicio;
    private Usuario analista;

    @BeforeEach
    void preparar() {
        incidencias = mock(IncidenciaRepository.class);
        red = new RedTransporte();
        red.addLinea(new Linea("R1", "C1", "C1", "000000"));
        red.addLinea(new Linea("R3", "C3", "C3", "000000"));
        boolean[] todos = { true, true, true, true, true, true, true };
        red.addServicioCalendario(new ServicioCalendario("S", todos, INICIO_HORARIOS, LocalDate.of(2026, 12, 30)));
        red.setFechaDatos(INICIO_HORARIOS.atStartOfDay(MADRID).toInstant());
        servicio = new ServicioComparacionPeriodos(incidencias, red);
        analista = new Usuario("Ana", "ana@cercanias.es", "hash", RolUsuario.ANALISTA, true);
        // El histórico de incidencias empieza el 01/11/2026
        when(incidencias.findFirstByOrderByInicioAsc())
                .thenReturn(Optional.of(incidencia("C1", LocalDateTime.of(2026, 11, 1, 0, 0), null)));
        when(incidencias.buscarSolapadasConPeriodo(any(), any())).thenReturn(List.of());
    }

    /** Criterio 6: solo las cuentas de analista pueden comparar periodos. */
    @Test
    void cuentaQueNoEsAnalista_accesoDenegado() {
        Usuario viajero = new Usuario("Vi", "vi@cercanias.es", "hash", RolUsuario.VIAJERO, true);
        ResponseStatusException e = assertThrows(ResponseStatusException.class, () -> comparar(viajero,
                IndicadorComparacion.MINUTOS_INCIDENCIA_POR_LINEA, d(12, 2), d(12, 4), d(12, 9), d(12, 11)));
        assertEquals(HttpStatus.FORBIDDEN, e.getStatusCode());
        assertThrows(ResponseStatusException.class, () -> comparar(null,
                IndicadorComparacion.MINUTOS_INCIDENCIA_POR_LINEA, d(12, 2), d(12, 4), d(12, 9), d(12, 11)));
    }

    /** Criterios 1 y 2: valor de cada periodo y diferencia en número y en %. */
    @Test
    void minutosDeIncidenciaPorLinea_valoresYDiferencia() {
        LocalDateTime p1 = LocalDateTime.of(2026, 12, 2, 0, 0);
        LocalDateTime p2 = LocalDateTime.of(2026, 12, 9, 0, 0);
        when(incidencias.buscarSolapadasConPeriodo(eq(p1), any()))
                .thenReturn(List.of(incidencia("C1", p1.plusHours(8), p1.plusHours(9))));          // 60 min
        when(incidencias.buscarSolapadasConPeriodo(eq(p2), any()))
                .thenReturn(List.of(incidencia("C1", p2.plusHours(8), p2.plusHours(9).plusMinutes(30)))); // 90 min

        InformeComparacionPeriodos informe = comparar(analista,
                IndicadorComparacion.MINUTOS_INCIDENCIA_POR_LINEA, d(12, 2), d(12, 4), d(12, 9), d(12, 11));

        FilaComparacion c1 = fila(informe, "C1");
        assertEquals(60.0, c1.valorPeriodo1());
        assertEquals(90.0, c1.valorPeriodo2());
        assertEquals(30.0, c1.diferenciaAbsoluta());
        assertEquals(50.0, c1.diferenciaPorcentual());
        FilaComparacion c3 = fila(informe, "C3");
        assertEquals(0.0, c3.valorPeriodo1());
        assertNull(c3.diferenciaPorcentual(), "Sin valor de partida no hay porcentaje (no se divide entre 0)");
        assertEquals("minutos", informe.unidad());
    }

    /** Criterio 3: días con datos de cada periodo y aviso si alguno no tiene datos de todo el periodo. */
    @Test
    void periodoConParteSinDatos_cuentaLosDiasYAvisa() {
        InformeComparacionPeriodos informe = comparar(analista,
                IndicadorComparacion.MINUTOS_INCIDENCIA_POR_LINEA, d(10, 29), d(11, 4), d(12, 9), d(12, 15));

        assertEquals(7, informe.periodo1().diasTotales());
        assertEquals(4, informe.periodo1().diasConDatos(), "El histórico empieza el 01/11");
        assertFalse(informe.periodo1().coberturaCompleta());
        assertTrue(informe.periodo2().coberturaCompleta());
        assertEquals(1, informe.avisosCobertura().size());
    }

    /** Criterio 4: dos periodos con los mismos horarios no avisan, aunque la app los haya renovado antes. */
    @Test
    void mismosHorariosEnLosDosPeriodos_noAvisa() {
        RedTransporte renovada = new RedTransporte();
        boolean[] todos = { true, true, true, true, true, true, true };
        renovada.addServicioCalendario(new ServicioCalendario("S", todos, INICIO_HORARIOS, LocalDate.of(2026, 12, 30)));
        renovada.setFechaDatos(INICIO_HORARIOS.atStartOfDay(MADRID).toInstant());
        red.reemplazarHorarios(renovada); // antes, cualquier renovación hacía saltar el aviso siempre

        InformeComparacionPeriodos informe = comparar(analista,
                IndicadorComparacion.MINUTOS_INCIDENCIA_POR_LINEA, d(12, 2), d(12, 4), d(12, 9), d(12, 11));

        assertFalse(informe.horariosCambiaron());
        assertNull(informe.avisoHorarios());
    }

    /** Criterio 4: si los horarios cambiaron entre los dos periodos, se avisa con el texto fijo. */
    @Test
    void horariosNuevosEntreLosDosPeriodos_avisa() {
        InformeComparacionPeriodos informe = comparar(analista,
                IndicadorComparacion.MINUTOS_INCIDENCIA_POR_LINEA, d(11, 20), d(11, 26), d(12, 2), d(12, 8));

        assertTrue(informe.horariosCambiaron());
        assertEquals("Los horarios de Renfe cambiaron entre los dos periodos", informe.avisoHorarios());
    }

    /** Criterio 4: la fecha de descarga de los horarios también cuenta como cambio. */
    @Test
    void descargaDeHorariosDentroDelTramo_avisa() {
        red.setFechaDatos(Instant.parse("2026-12-10T03:00:00Z"));
        assertTrue(servicio.detectarCambioHorariosEntrePeriodos(d(12, 2), d(12, 4), d(12, 14), d(12, 16)));
        assertFalse(servicio.detectarCambioHorariosEntrePeriodos(d(12, 11), d(12, 12), d(12, 14), d(12, 16)));
    }

    /** Criterio 5: junto a la comparación aparece el texto sobre la causa. */
    @Test
    void siempreIncluyeLaNotaSobreLaCausa() {
        InformeComparacionPeriodos informe = comparar(analista,
                IndicadorComparacion.MINUTOS_INCIDENCIA_POR_LINEA, d(12, 2), d(12, 4), d(12, 9), d(12, 11));
        assertEquals("La diferencia no indica por sí sola la causa", informe.notaCausalidad());
    }

    /** Fechas incoherentes o indicador sin elegir: error 400. */
    @Test
    void datosDeEntradaErroneos_badRequest() {
        ResponseStatusException finAntes = assertThrows(ResponseStatusException.class, () -> comparar(analista,
                IndicadorComparacion.MINUTOS_INCIDENCIA_POR_LINEA, d(12, 5), d(12, 2), d(12, 9), d(12, 11)));
        assertEquals(HttpStatus.BAD_REQUEST, finAntes.getStatusCode());
        ResponseStatusException sinIndicador = assertThrows(ResponseStatusException.class, () -> comparar(analista,
                null, d(12, 2), d(12, 4), d(12, 9), d(12, 11)));
        assertEquals(HttpStatus.BAD_REQUEST, sinIndicador.getStatusCode());
    }

    private InformeComparacionPeriodos comparar(Usuario u, IndicadorComparacion indicador,
                                                LocalDate p1Desde, LocalDate p1Hasta, LocalDate p2Desde, LocalDate p2Hasta) {
        return servicio.comparar(u, indicador, p1Desde, p1Hasta, p2Desde, p2Hasta, null, null, null, AHORA);
    }

    private static FilaComparacion fila(InformeComparacionPeriodos informe, String clave) {
        return informe.filas().stream().filter(f -> f.clave().equals(clave)).findFirst().orElseThrow();
    }

    private static Incidencia incidencia(String linea, LocalDateTime inicio, LocalDateTime fin) {
        Incidencia i = new Incidencia(linea, "RETRASO", "Prueba", OrigenIncidencia.DETECCION_PROPIA, null, inicio);
        if (fin != null) i.finalizar(fin);
        return i;
    }

    private static LocalDate d(int mes, int dia) {
        return LocalDate.of(2026, mes, dia);
    }
}
