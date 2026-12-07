package com.backendapi;

import com.backendapi.servicio.ServicioIncidencias;
import loader.ClienteApiRenfe;
import repositorio.RedTransporte;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.function.LongSupplier;

import modelo.GtfsRtJsonDto;

/**
 * Vuelve a pedir los datos en tiempo real de Renfe cada cierto tiempo (renfe.api.intervalo-ms,
 * un minuto por defecto). La primera descarga se hace justo después de arrancar, en segundo plano,
 * así el servidor no espera a la API de Renfe para empezar a responder.
 *
 * Si una descarga falla no se espera el minuto entero: se vuelve a intentar a los
 * renfe.api.reintento-ms (10 s por defecto) hasta que salga bien. Así, si Renfe no responde justo al
 * arrancar, los datos en tiempo real llegan en cuanto se recupera y no un minuto después.
 *
 * Después de cada descarga revisa los retrasos y los avisos oficiales para registrar incidencias (US-017).
 */
@Component
public class ActualizadorTiempoReal {

    private static final ZoneId MADRID = ZoneId.of("Europe/Madrid");

    private final ClienteApiRenfe cliente;
    private final RedTransporte red;
    private final ServicioIncidencias servicioIncidencias;
    private final boolean activo;
    private final long intervaloMs;
    private final LongSupplier relojMs;

    /** Momento (en ms) del último intento de descarga; -1 si todavía no se ha intentado ninguna. */
    private long ultimaDescargaMs = -1;

    /**
     * Momento (en ms) de la última descarga correcta de las posiciones de los trenes; -1 si ninguna.
     * Va aparte porque el mapa (US-024) solo depende de las posiciones, no de los avisos ni retrasos.
     */
    private volatile long ultimaDescargaPosicionesMs = -1;

    /** Momento (en ms) de la última descarga en la que los datos en tiempo real respondieron bien. */
    private volatile long ultimaActualizacionExitosaMs = -1;

    @Autowired
    public ActualizadorTiempoReal(ClienteApiRenfe cliente, RedTransporte red,
                                  ServicioIncidencias servicioIncidencias,
                                  @Value("${renfe.api.activo:true}") boolean activo,
                                  @Value("${renfe.api.intervalo-ms:60000}") long intervaloMs) {
        this(cliente, red, servicioIncidencias, activo, intervaloMs, System::currentTimeMillis);
    }

    ActualizadorTiempoReal(ClienteApiRenfe cliente, RedTransporte red, ServicioIncidencias servicioIncidencias,
                           boolean activo, long intervaloMs, LongSupplier relojMs) {
        this.cliente = cliente;
        this.red = red;
        this.servicioIncidencias = servicioIncidencias;
        this.activo = activo;
        this.intervaloMs = intervaloMs;
        this.relojMs = relojMs;
    }

    @Scheduled(initialDelay = 0, fixedDelayString = "${renfe.api.reintento-ms:10000}")
    public void actualizar() {
        if (!activo) return;
        long ahoraMs = relojMs.getAsLong();
        if (!tocaDescargar(ahoraMs)) return;
        ultimaDescargaMs = ahoraMs;
        cliente.actualizarTiempoReal(red);

        if (isTiempoRealOperativo()) {
            this.ultimaActualizacionExitosaMs = relojMs.getAsLong();
        }
        if (red.isPosicionesTiempoRealActivas()) {
            this.ultimaDescargaPosicionesMs = relojMs.getAsLong();
        }

        LocalDateTime ahora = LocalDateTime.now(MADRID);
        try {
            servicioIncidencias.detectarIncidenciasPorRetraso(ahora);
        } catch (Exception e) {
            System.err.println("Fallo al detectar incidencias por retraso: " + e.getMessage());
        }
        try {
            servicioIncidencias.registrarAvisosOficiales(ahora);
        } catch (Exception e) {
            System.err.println("Fallo al registrar los avisos oficiales: " + e.getMessage());
        }
    }

    boolean tocaDescargar(long ahoraMs) {
        if (ultimaDescargaMs < 0) return true;
        if (!isTiempoRealOperativo()) return true;
        return ahoraMs - ultimaDescargaMs >= intervaloMs;
    }

    /** Indica si al menos los horarios o posiciones en tiempo real están activos. */
    public boolean isTiempoRealOperativo() {
        return red.isPosicionesTiempoRealActivas()
                && red.isHorariosTiempoRealActivos()
                && red.isIncidenciasTiempoRealActivas();
    }

    /** Devuelve el timestamp (epoch ms) de la última sincronización correcta, o -1 si nunca ha conectado. */
    public long getUltimaActualizacionExitosaMs() {
        return ultimaActualizacionExitosaMs;
    }

    /** Momento (epoch ms) de la última descarga correcta de posiciones de trenes, o -1 si ninguna (US-024). */
    public long getUltimaDescargaPosicionesMs() {
        return ultimaDescargaPosicionesMs;
    }

    /** Hora a la que Renfe tomó las últimas posiciones, o null si no la manda (TT-003.6). */
    public java.time.Instant getHoraDatosPosiciones() {
        return cliente.getHoraDatosPosiciones();
    }

    /** Devuelve las posiciones de trenes delegando en el cliente de Renfe */
    public List<GtfsRtJsonDto.VehiclePosition> getPosicionesEnVivo() {
        return cliente.getPosicionesEnVivo();
    }
}