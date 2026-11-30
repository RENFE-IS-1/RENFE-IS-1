package com.backendapi;

import com.backendapi.modelo.EstadoHorarios;
import loader.AlmacenGTFS;
import loader.DescargadorGTFS;
import loader.GTFSLoader;
import repositorio.RedTransporte;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;

/**
 * US-033: mantiene los horarios GTFS al día sin parar la app.
 *
 * Cada día (renfe.gtfs.cron, a las 04:00 por defecto) y al arrancar comprueba los horarios en uso.
 * Descarga el ZIP de Renfe (renfe.gtfs.url) solo si:
 * - quedan menos de renfe.gtfs.dias-margen días (7) para que caduquen, o
 * - la copia tiene más de renfe.gtfs.dias-antiguedad-max días (7), para recoger obras, cambios de
 *   horario y festivos que Renfe añade en las versiones nuevas.
 *
 * Antes de usar el ZIP lo valida (archivos obligatorios, que GTFSLoader lo lea, un mínimo de
 * estaciones y viajes, que no esté caducado y que no tenga muchos menos viajes que el actual). Si es
 * bueno, lo guarda en disco y cambia los horarios en memoria; si algo falla, sigue con los que tenía
 * y lo vuelve a intentar en la comprobación del día siguiente.
 */
@Component
public class ActualizadorHorarios {

    static final ZoneId MADRID = ZoneId.of("Europe/Madrid");
    private static final DateTimeFormatter FECHA = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    /** Con menos días que estos la web avisa de que los horarios van a caducar. */
    static final int DIAS_AVISO = 3;

    /** Resultado de una comprobación. */
    public enum Resultado { NO_HACIA_FALTA, ACTUALIZADO, FALLO, DESACTIVADO }

    /** Reglas configurables (application.properties, renfe.gtfs.*). */
    public record Configuracion(String url, boolean activo, int diasMargen, int diasAntiguedadMax,
                                int minEstaciones, int minViajes, double proporcionMinViajes) {}

    private final RedTransporte red;
    private final AlmacenGTFS almacen;
    private final DescargadorGTFS descargador;
    private final Configuracion config;
    private final Clock reloj;

    private volatile Instant ultimaComprobacion;
    private volatile Instant ultimaActualizacion;
    private volatile String ultimoError;
    private volatile Instant ultimoFallo;

    @Autowired
    public ActualizadorHorarios(RedTransporte red, AlmacenGTFS almacen, DescargadorGTFS descargador,
                                @Value("${renfe.gtfs.url}") String url,
                                // Por defecto sigue a renfe.api.activo: los tests lo ponen a false y no descargan nada
                                @Value("${renfe.gtfs.activo:${renfe.api.activo:true}}") boolean activo,
                                @Value("${renfe.gtfs.dias-margen:7}") int diasMargen,
                                @Value("${renfe.gtfs.dias-antiguedad-max:7}") int diasAntiguedadMax,
                                @Value("${renfe.gtfs.min-estaciones:50}") int minEstaciones,
                                @Value("${renfe.gtfs.min-viajes:1000}") int minViajes,
                                @Value("${renfe.gtfs.proporcion-min-viajes:0.5}") double proporcionMinViajes) {
        this(red, almacen, descargador, new Configuracion(url, activo, diasMargen, diasAntiguedadMax,
                minEstaciones, minViajes, proporcionMinViajes), Clock.system(MADRID));
    }

    /** Para los tests: con un reloj fijo se puede simular cualquier día. */
    public ActualizadorHorarios(RedTransporte red, AlmacenGTFS almacen, DescargadorGTFS descargador,
                                Configuracion config, Clock reloj) {
        this.red = red;
        this.almacen = almacen;
        this.descargador = descargador;
        this.config = config;
        this.reloj = reloj;
    }

    /** Al arrancar, una primera comprobación en segundo plano para no retrasar el arranque. */
    @EventListener(ApplicationReadyEvent.class)
    public void alArrancar() {
        if (!config.activo()) return;
        Thread hilo = new Thread(this::comprobar, "actualizador-horarios");
        hilo.setDaemon(true);
        hilo.start();
    }

    /** Comprobación diaria. Si la anterior falló, esta es el reintento. */
    @Scheduled(cron = "${renfe.gtfs.cron:0 0 4 * * *}", zone = "Europe/Madrid")
    public void comprobarCadaDia() {
        if (config.activo()) comprobar();
    }

    /**
     * Comprueba los horarios y, si hace falta, descarga, valida e instala unos nuevos. Nunca lanza
     * excepciones: si algo falla, se anota en el estado y se siguen usando los horarios anteriores.
     */
    public synchronized Resultado comprobar() {
        if (!config.activo()) return Resultado.DESACTIVADO;
        LocalDate hoy = LocalDate.now(reloj);
        ultimaComprobacion = Instant.now(reloj);
        String motivo = motivoParaDescargar(hoy);
        if (motivo == null) {
            System.out.println("Horarios GTFS al día (válidos hasta " + red.getFinValidez() + "): no hace falta descargar.");
            return Resultado.NO_HACIA_FALTA;
        }
        System.out.println("Descargando horarios GTFS de " + config.url() + " porque " + motivo + ".");
        Path temporal = null;
        try {
            temporal = almacen.crearDirectorioTemporal();
            descargador.descargar(config.url(), temporal);
            RedTransporte nueva = validar(temporal, hoy);
            Instant ahora = Instant.now(reloj);
            almacen.instalar(temporal, ahora, config.url());
            temporal = null; // ya es la copia en uso: no se borra
            red.reemplazarHorarios(nueva);
            ultimaActualizacion = ahora;
            ultimoError = null;
            System.out.println("Horarios GTFS actualizados: " + red.getAllEstaciones().size() + " estaciones, "
                    + red.getAllViajes().size() + " viajes, válidos del " + red.getInicioValidez()
                    + " al " + red.getFinValidez() + ".");
            return Resultado.ACTUALIZADO;
        } catch (Exception e) {
            ultimoError = e.getMessage();
            ultimoFallo = Instant.now(reloj);
            System.err.println("No se pudieron actualizar los horarios GTFS (se siguen usando los anteriores"
                    + " y se reintentará mañana): " + e.getMessage());
            return Resultado.FALLO;
        } finally {
            AlmacenGTFS.borrar(temporal);
        }
    }

    /**
     * Motivo para descargar unos horarios nuevos, o null si los actuales siguen sirviendo.
     * Es la regla de la US-033: menos de diasMargen días de validez o copia de más de diasAntiguedadMax días.
     */
    String motivoParaDescargar(LocalDate hoy) {
        LocalDate fin = red.getFinValidez();
        if (fin == null) return "no hay horarios cargados";
        long dias = ChronoUnit.DAYS.between(hoy, fin);
        if (dias < 0) return "los horarios caducaron el " + fin.format(FECHA);
        if (dias < config.diasMargen()) return "quedan " + dias + " días para que caduquen";
        Instant copia = almacen.getFechaCopia();
        if (copia == null) return "no se sabe cuándo se descargó la copia en uso";
        long antiguedad = ChronoUnit.DAYS.between(copia.atZone(reloj.getZone()).toLocalDate(), hoy);
        if (antiguedad > config.diasAntiguedadMax()) return "la copia tiene " + antiguedad + " días";
        return null;
    }

    /**
     * Comprueba que el GTFS de la carpeta sirve y devuelve la red ya cargada. Lanza una
     * IllegalStateException con el motivo si no sirve.
     */
    RedTransporte validar(Path carpeta, LocalDate hoy) {
        for (String archivo : DescargadorGTFS.OBLIGATORIOS) {
            Path p = carpeta.resolve(archivo);
            if (!Files.isRegularFile(p) || p.toFile().length() == 0) {
                throw new IllegalStateException("Al GTFS descargado le falta " + archivo + ".");
            }
        }
        RedTransporte nueva = new RedTransporte();
        try {
            new GTFSLoader().cargarDesdeDirectorio(carpeta.toString(), nueva);
        } catch (RuntimeException e) {
            throw new IllegalStateException("GTFSLoader no pudo leer el GTFS descargado: " + e.getMessage(), e);
        }
        int estaciones = nueva.getAllEstaciones().size();
        int viajes = nueva.getAllViajes().size();
        if (estaciones < config.minEstaciones()) {
            throw new IllegalStateException("El GTFS descargado solo tiene " + estaciones
                    + " estaciones de Madrid (mínimo " + config.minEstaciones() + ").");
        }
        if (viajes < config.minViajes()) {
            throw new IllegalStateException("El GTFS descargado solo tiene " + viajes
                    + " viajes de Madrid (mínimo " + config.minViajes() + ").");
        }
        LocalDate fin = nueva.getFinValidez();
        if (fin == null || fin.isBefore(hoy)) {
            throw new IllegalStateException("El GTFS descargado ya está caducado (válido hasta " + fin + ").");
        }
        // Comparación con la versión anterior: si cambia demasiado, probablemente esté mal
        int viajesActuales = red.getAllViajes().size();
        if (viajesActuales > 0 && viajes < viajesActuales * config.proporcionMinViajes()) {
            throw new IllegalStateException("El GTFS descargado tiene " + viajes + " viajes frente a los "
                    + viajesActuales + " actuales: cambia demasiado y no se usa.");
        }
        LocalDate finActual = red.getFinValidez();
        if (finActual != null && fin.isBefore(finActual)) {
            throw new IllegalStateException("El GTFS descargado (válido hasta " + fin
                    + ") es más antiguo que el que ya se usa (hasta " + finActual + ").");
        }
        return nueva;
    }

    /** Estado de los horarios para GET /api/estado-datos y para el aviso de la web. */
    public EstadoHorarios estado() {
        LocalDate hoy = LocalDate.now(reloj);
        LocalDate inicio = red.getInicioValidez();
        LocalDate fin = red.getFinValidez();
        String estado;
        String mensaje;
        Long dias = null;
        if (fin == null) {
            estado = EstadoHorarios.SIN_DATOS;
            mensaje = "No hay horarios cargados: las rutas y llegadas no están disponibles.";
        } else {
            dias = ChronoUnit.DAYS.between(hoy, fin);
            if (dias < 0) {
                estado = EstadoHorarios.CADUCADO;
                mensaje = "Los horarios caducaron el " + fin.format(FECHA)
                        + ": las rutas y llegadas pueden no ser correctas.";
            } else if (dias < DIAS_AVISO) {
                estado = EstadoHorarios.POR_CADUCAR;
                mensaje = "Los horarios caducan el " + fin.format(FECHA) + " (quedan " + dias
                        + (dias == 1 ? " día" : " días") + ").";
            } else {
                estado = EstadoHorarios.VIGENTE;
                mensaje = "Horarios válidos hasta el " + fin.format(FECHA) + ".";
            }
        }
        return new EstadoHorarios(estado, mensaje, inicio, fin, dias, almacen.getOrigen().name(),
                almacen.getFechaCopia(), ultimaComprobacion, ultimaActualizacion, ultimoError, ultimoFallo);
    }
}
