package com.backendapi;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import java.time.LocalDateTime;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import com.backendapi.servicio.ServicioIncidencias;

import loader.ClienteApiRenfe;
import repositorio.RedTransporte;

/**
 * Tests unitarios de ActualizadorTiempoReal: comprueban que, tras cada descarga de Renfe, se lanza la
 * detección de incidencias (US-017) y que, si una descarga falla, se reintenta enseguida en lugar de
 * esperar el intervalo completo. Usa mocks y un reloj simulado, así que no descarga nada, no necesita
 * base de datos y no espera de verdad.
 */
class ActualizadorTiempoRealTest {

    /** Intervalo entre descargas cuando todo va bien (como renfe.api.intervalo-ms). */
    private static final long INTERVALO_MS = 60_000;

    private ClienteApiRenfe cliente;
    private RedTransporte red;
    private ServicioIncidencias servicioIncidencias;
    /** Hora simulada en ms; los tests la avanzan para simular el paso del tiempo. */
    private long ahoraMs;

    /** Prepara el cliente de Renfe y el servicio de incidencias simulados, una red vacía y el reloj a 0. */
    @BeforeEach
    void preparar() {
        cliente = mock(ClienteApiRenfe.class);
        red = new RedTransporte();
        servicioIncidencias = mock(ServicioIncidencias.class);
        ahoraMs = 0;
    }

    /** Crea el actualizador con el reloj simulado de este test. */
    private ActualizadorTiempoReal crearActualizador(boolean activo) {
        return new ActualizadorTiempoReal(cliente, red, servicioIncidencias, activo, INTERVALO_MS, () -> ahoraMs);
    }

    /** Hace que la descarga simulada termine con los tres datos bien (true) o con todos fallando (false). */
    private void descargaTermina(boolean bien) {
        doAnswer(inv -> {
            red.setPosicionesTiempoRealActivas(bien);
            red.setHorariosTiempoRealActivos(bien);
            red.setIncidenciasTiempoRealActivas(bien);
            return null;
        }).when(cliente).actualizarTiempoReal(red);
    }

    /** Con la descarga activa: primero se actualizan los datos de Renfe y después se detectan retrasos y avisos oficiales. */
    @Test
    void actualizar_activo_descargaYDespuesDetectaIncidencias() {
        ActualizadorTiempoReal actualizador = crearActualizador(true);

        actualizador.actualizar();

        InOrder orden = inOrder(cliente, servicioIncidencias);
        orden.verify(cliente).actualizarTiempoReal(red);
        orden.verify(servicioIncidencias).detectarIncidenciasPorRetraso(any(LocalDateTime.class));
        orden.verify(servicioIncidencias).registrarAvisosOficiales(any(LocalDateTime.class));
    }

    /** Con la descarga desactivada (renfe.api.activo=false, como en los tests) no se descarga ni se detecta nada. */
    @Test
    void actualizar_inactivo_noHaceNada() {
        ActualizadorTiempoReal actualizador = crearActualizador(false);

        actualizador.actualizar();

        verifyNoInteractions(cliente, servicioIncidencias);
    }

    /**
     * Si la detección por retrasos falla, el error no corta la actualización ni llega al programador
     * de tareas, y los avisos oficiales se registran igualmente.
     */
    @Test
    void actualizar_errorAlDetectar_noRompeLaActualizacion() {
        doThrow(new RuntimeException("Base de datos no disponible"))
                .when(servicioIncidencias).detectarIncidenciasPorRetraso(any(LocalDateTime.class));
        ActualizadorTiempoReal actualizador = crearActualizador(true);

        assertDoesNotThrow(actualizador::actualizar);
        verify(cliente).actualizarTiempoReal(red);
        verify(servicioIncidencias).registrarAvisosOficiales(any(LocalDateTime.class));
    }

    /** Si el registro de avisos oficiales falla, el error tampoco corta la actualización. */
    @Test
    void actualizar_errorAlRegistrarAvisos_noRompeLaActualizacion() {
        doThrow(new RuntimeException("Base de datos no disponible"))
                .when(servicioIncidencias).registrarAvisosOficiales(any(LocalDateTime.class));
        ActualizadorTiempoReal actualizador = crearActualizador(true);

        assertDoesNotThrow(actualizador::actualizar);
        verify(servicioIncidencias).detectarIncidenciasPorRetraso(any(LocalDateTime.class));
    }

    /** Si la descarga salió bien, en los siguientes ciclos no se vuelve a descargar hasta que pasa el intervalo. */
    @Test
    void actualizar_descargaCorrecta_esperaAlIntervalo() {
        descargaTermina(true);
        ActualizadorTiempoReal actualizador = crearActualizador(true);

        actualizador.actualizar();          // al arrancar: descarga
        ahoraMs = 10_000;
        actualizador.actualizar();          // 10 s después: no toca
        ahoraMs = 59_999;
        actualizador.actualizar();          // justo antes del minuto: no toca
        verify(cliente, times(1)).actualizarTiempoReal(red);

        ahoraMs = 60_000;
        actualizador.actualizar();          // al cumplirse el minuto: descarga
        verify(cliente, times(2)).actualizarTiempoReal(red);
    }

    /** Si la descarga falla (p. ej. Renfe no responde al arrancar), se reintenta en el siguiente ciclo sin esperar el minuto. */
    @Test
    void actualizar_descargaFallida_reintentaEnElSiguienteCiclo() {
        descargaTermina(false);
        ActualizadorTiempoReal actualizador = crearActualizador(true);

        actualizador.actualizar();
        ahoraMs = 10_000;
        actualizador.actualizar();

        verify(cliente, times(2)).actualizarTiempoReal(red);
    }

    /** Basta con que falle uno de los tres datos (aquí las incidencias) para reintentar enseguida. */
    @Test
    void actualizar_fallaSoloUnDato_reintentaEnElSiguienteCiclo() {
        doAnswer(inv -> {
            red.setPosicionesTiempoRealActivas(true);
            red.setHorariosTiempoRealActivos(true);
            red.setIncidenciasTiempoRealActivas(false);
            return null;
        }).when(cliente).actualizarTiempoReal(red);
        ActualizadorTiempoReal actualizador = crearActualizador(true);

        actualizador.actualizar();
        ahoraMs = 10_000;
        actualizador.actualizar();

        verify(cliente, times(2)).actualizarTiempoReal(red);
    }

    /** Tras un fallo y un reintento correcto, se vuelve a esperar el intervalo completo desde ese reintento. */
    @Test
    void actualizar_reintentoCorrecto_vuelveAlIntervaloNormal() {
        descargaTermina(false);
        ActualizadorTiempoReal actualizador = crearActualizador(true);
        actualizador.actualizar();          // 0 s: falla

        descargaTermina(true);
        ahoraMs = 10_000;
        actualizador.actualizar();          // 10 s: reintento, sale bien
        ahoraMs = 20_000;
        actualizador.actualizar();          // 20 s: no toca
        verify(cliente, times(2)).actualizarTiempoReal(red);

        ahoraMs = 70_000;
        actualizador.actualizar();          // 70 s: un minuto después del reintento, descarga
        verify(cliente, times(3)).actualizarTiempoReal(red);
    }

    /**
     * US-024: la hora de las posiciones del mapa es la de la última descarga correcta de posiciones.
     * Si una descarga posterior falla, se conserva la anterior (y el mapa avisará de datos antiguos).
     */
    @Test
    void guardaLaHoraDeLaUltimaDescargaCorrectaDePosiciones() {
        ActualizadorTiempoReal actualizador = crearActualizador(true);
        org.junit.jupiter.api.Assertions.assertEquals(-1, actualizador.getUltimaDescargaPosicionesMs());

        ahoraMs = 1_000;
        descargaTermina(true);
        actualizador.actualizar();
        org.junit.jupiter.api.Assertions.assertEquals(1_000, actualizador.getUltimaDescargaPosicionesMs());

        ahoraMs = 1_000 + INTERVALO_MS;
        descargaTermina(false);
        actualizador.actualizar();
        org.junit.jupiter.api.Assertions.assertEquals(1_000, actualizador.getUltimaDescargaPosicionesMs());
    }
}
