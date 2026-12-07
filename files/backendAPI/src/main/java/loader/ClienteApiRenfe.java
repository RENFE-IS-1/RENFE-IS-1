package loader;

import interfaces.FuenteDatosExterna;
import modelo.AvisoOficial;
import modelo.GtfsRtJsonDto;
import modelo.RetrasoParada;
import modelo.Viaje;
import repositorio.RedTransporte;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Descarga los datos en tiempo real de Renfe (GTFS-RT en JSON): posiciones de los trenes, retrasos
 * e incidencias. Si una descarga falla, se marca como no activa y el programa sigue con los
 * horarios programados del GTFS.
 */
@Component
public class ClienteApiRenfe implements FuenteDatosExterna {

    private final RestTemplate restTemplate;
    
    @Value("${renfe.api.url.posiciones}")
    private String urlPosiciones;
    
    @Value("${renfe.api.url.horarios}")
    private String urlHorarios;

    @Value("${renfe.api.url.incidencias}")
    private String urlIncidencias;

    // Almacena en memoria la lista de vehículos en tiempo real obtenida de Renfe
    private final List<GtfsRtJsonDto.VehiclePosition> posicionesEnVivo = Collections.synchronizedList(new ArrayList<>());
    /** Hora a la que Renfe tomó las últimas posiciones descargadas (no la de la descarga); null si no se sabe. */
    private volatile Instant horaDatosPosiciones;

    /**
     * Cada petición espera como mucho renfe.api.timeout-ms (5 s por defecto) para conectar y otro
     * tanto para leer. Sin límite, si la API de Renfe no responde la petición se quedaría esperando
     * para siempre.
     */
    @Autowired
    public ClienteApiRenfe(@Value("${renfe.api.timeout-ms:5000}") long timeoutMs) {
        this(crearRestTemplate(timeoutMs));
    }

    /** Constructor acotado al paquete para probar el cliente con respuestas HTTP simuladas. */
    ClienteApiRenfe(RestTemplate restTemplate) {
        this.restTemplate = restTemplate;
    }

    private static RestTemplate crearRestTemplate(long timeoutMs) {
        SimpleClientHttpRequestFactory fabrica = new SimpleClientHttpRequestFactory();
        fabrica.setConnectTimeout(Duration.ofMillis(timeoutMs));
        fabrica.setReadTimeout(Duration.ofMillis(timeoutMs));
        return new RestTemplate(fabrica);
    }

    @Override
    public void conectar() {
    }

    @Override
    public void cargarDatos(RedTransporte red) {
        actualizarTiempoReal(red);
    }

    @Override
    public void actualizarTiempoReal(RedTransporte red) {
        boolean exitoPosiciones = actualizarPosiciones(red);
        red.setPosicionesTiempoRealActivas(exitoPosiciones);

        boolean exitoHorarios = actualizarHorarios(red);
        red.setHorariosTiempoRealActivos(exitoHorarios);

        boolean exitoIncidencias = actualizarIncidencias(red);
        red.setIncidenciasTiempoRealActivas(exitoIncidencias);

        if (!exitoPosiciones) System.err.println("Fallo T-API: Posiciones. Fallback GTFS activado para ubicaciones.");
        if (!exitoHorarios) System.err.println("Fallo T-API: Horarios. Fallback GTFS activado para cálculos de tiempo.");
        if (!exitoIncidencias) System.err.println("Fallo T-API: Incidencias no disponibles.");
    }

    boolean actualizarPosiciones(RedTransporte red) {
        try {
            GtfsRtJsonDto datos = restTemplate.getForObject(urlPosiciones, GtfsRtJsonDto.class);
            if (datos == null || datos.getEntity() == null) {
                posicionesEnVivo.clear();
                horaDatosPosiciones = null;
                return false;
            }

            List<GtfsRtJsonDto.VehiclePosition> nuevasPosiciones = new ArrayList<>();
            for (GtfsRtJsonDto.Entity e : datos.getEntity()) {
                if (e != null && posicionValida(e.getVehicle())) {
                    nuevasPosiciones.add(e.getVehicle());

                    if (e.getVehicle().getTrip() != null) {
                        String tripId = e.getVehicle().getTrip().getTripId();
                        Viaje viaje = red.getViaje(tripId);
                        if (viaje != null) {
                            viaje.actualizarPosicion(
                                e.getVehicle().getPosition().getLatitude(), 
                                e.getVehicle().getPosition().getLongitude()
                            );
                        }
                    }
                }
            }

            posicionesEnVivo.clear();
            posicionesEnVivo.addAll(nuevasPosiciones);
            horaDatosPosiciones = horaDeLosDatos(datos, nuevasPosiciones);
            return true;
        } catch (Exception e) {
            posicionesEnVivo.clear();
            horaDatosPosiciones = null;
            System.err.println("Motivo del fallo: " + e.getMessage());
            return false;
        }
    }

    /**
     * TT-003.6: hora de los datos según Renfe. Se usa la posición más reciente de los trenes y, si
     * ninguna trae hora, la de la cabecera del feed. Null si Renfe no manda ninguna de las dos.
     */
    static Instant horaDeLosDatos(GtfsRtJsonDto datos, List<GtfsRtJsonDto.VehiclePosition> posiciones) {
        Long maximo = null;
        for (GtfsRtJsonDto.VehiclePosition p : posiciones) {
            Long t = p.getTimestamp();
            if (t != null && t > 0 && (maximo == null || t > maximo)) maximo = t;
        }
        if (maximo == null && datos.getHeader() != null) {
            Long t = datos.getHeader().getTimestamp();
            if (t != null && t > 0) maximo = t;
        }
        return maximo == null ? null : Instant.ofEpochSecond(maximo);
    }

    /** Hora a la que Renfe tomó las últimas posiciones (TT-003.6); null si no se sabe. */
    public Instant getHoraDatosPosiciones() {
        return horaDatosPosiciones;
    }

    private static boolean posicionValida(GtfsRtJsonDto.VehiclePosition vehiculo) {
        if (vehiculo == null || vehiculo.getPosition() == null) return false;
        Double latitud = vehiculo.getPosition().getLatitude();
        Double longitud = vehiculo.getPosition().getLongitude();
        if (latitud == null || longitud == null) return false;
        return Double.isFinite(latitud) && Double.isFinite(longitud)
                && latitud >= -90 && latitud <= 90
                && longitud >= -180 && longitud <= 180;
    }

    /**
     * Devuelve la lista con las últimas posiciones de los trenes obtenidas del feed GTFS-RT.
     */
    public List<GtfsRtJsonDto.VehiclePosition> getPosicionesEnVivo() {
        return new ArrayList<>(posicionesEnVivo);
    }

    boolean actualizarHorarios(RedTransporte red) {
        try {
            GtfsRtJsonDto datos = restTemplate.getForObject(urlHorarios, GtfsRtJsonDto.class);
            if (datos == null || datos.getEntity() == null) return false;

            // --- AÑADE ESTAS LÍNEAS DE CONTROL ---
            System.out.println("=== GTFS-RT RENFE ===");
            System.out.println("Entidades recibidas de Renfe: " + datos.getEntity().size());
            // ------------------------------------

            Map<LocalDate, Map<String, List<RetrasoParada>>> retrasos = new HashMap<>();
            LocalDate fechaActual = LocalDate.now(ZoneId.of("Europe/Madrid"));
            retrasos.put(fechaActual, new HashMap<>());
            for (GtfsRtJsonDto.Entity e : datos.getEntity()) {
                GtfsRtJsonDto.TripUpdate tu = e.getTripUpdate();
                if (tu == null || tu.getTrip() == null || tu.getTrip().getTripId() == null) continue;

                LocalDate fechaServicio = fechaServicio(tu.getTrip().getStartDate(), fechaActual);
                Map<String, List<RetrasoParada>> retrasosDelDia = retrasos.computeIfAbsent(fechaServicio,
                        fecha -> new HashMap<>());

                List<RetrasoParada> paradas = new ArrayList<>();
                if (tu.getStopTimeUpdate() != null) {
                    for (GtfsRtJsonDto.StopTimeUpdate stu : tu.getStopTimeUpdate()) {
                        RetrasoParada r = retrasoDeParada(stu);
                        if (r != null) paradas.add(r);
                    }
                }
                if (paradas.isEmpty() && tu.getDelay() != null) {
                    paradas.add(RetrasoParada.deTodoElViaje(tu.getDelay()));
                }
                if (!paradas.isEmpty()) retrasosDelDia.put(tu.getTrip().getTripId(), paradas);
            }

            // --- AÑADE ESTA LÍNEA DE CONTROL ---
            System.out.println("Retrasos mapeados en memoria: " + retrasos.values().stream()
                    .mapToInt(Map::size).sum());
            // ------------------------------------

            red.reemplazarRetrasosPorFecha(retrasos);
            red.setUltimaDescargaHorarios(java.time.Instant.now());
            return true;
        } catch (Exception e) {
            System.err.println("Motivo del fallo: " + e.getMessage());
            return false;
        }
    }

    private static RetrasoParada retrasoDeParada(GtfsRtJsonDto.StopTimeUpdate stu) {
        if (stu.getStopId() == null && stu.getStopSequence() == null) return null;
        String tipo = stu.getScheduleRelationship();
        if ("SKIPPED".equals(tipo) || "1".equals(tipo)) return null;
        if ("NO_DATA".equals(tipo) || "2".equals(tipo)) {
            return new RetrasoParada(stu.getStopId(), stu.getStopSequence(), null, null, null);
        }
        Integer llegada = stu.getArrival() == null ? null : stu.getArrival().getDelay();
        Integer salida = stu.getDeparture() == null ? null : stu.getDeparture().getDelay();
        if (llegada == null && salida == null) return null;
        return new RetrasoParada(stu.getStopId(), stu.getStopSequence(), null, llegada, salida);
    }

    private static LocalDate fechaServicio(String startDate, LocalDate fallback) {
        if (startDate == null || startDate.isBlank()) return fallback;
        try {
            return LocalDate.parse(startDate, DateTimeFormatter.BASIC_ISO_DATE);
        } catch (RuntimeException ignorado) {
            return fallback;
        }
    }

    /**
     * Descarga el feed de alertas de Renfe. Guarda en la red los textos de las incidencias (como antes)
     * y, para US-017, los avisos completos con sus rutas y su hora de inicio. Acotado al paquete para
     * poder probarlo con respuestas HTTP simuladas.
     */
    boolean actualizarIncidencias(RedTransporte red) {
        try {
            GtfsRtJsonDto datos = restTemplate.getForObject(urlIncidencias, GtfsRtJsonDto.class);
            if (datos == null || datos.getEntity() == null) return false;

            // US-017: avisos completos. El feed de Renfe a veces repite el mismo id; se guarda una sola vez.
            Map<String, AvisoOficial> avisos = new LinkedHashMap<>();
            for (GtfsRtJsonDto.Entity e : datos.getEntity()) {
                if (e.getAlert() != null && e.getId() != null && !e.getId().isBlank()) {
                    avisos.putIfAbsent(e.getId(), avisoDe(e.getId(), e.getAlert()));
                }
            }
            red.reemplazarAvisosOficiales(new ArrayList<>(avisos.values()));

            List<String> incidencias = new ArrayList<>();
            for (GtfsRtJsonDto.Entity e : datos.getEntity()) {
                if (e.getAlert() != null) {
                    String titulo = "Incidencia";
                    if (e.getAlert().getHeaderText() != null && e.getAlert().getHeaderText().getTranslation() != null && !e.getAlert().getHeaderText().getTranslation().isEmpty()) {
                        titulo = e.getAlert().getHeaderText().getTranslation().get(0).getText();
                    }
                    String descripcion = "";
                    if (e.getAlert().getDescriptionText() != null && e.getAlert().getDescriptionText().getTranslation() != null && !e.getAlert().getDescriptionText().getTranslation().isEmpty()) {
                        descripcion = e.getAlert().getDescriptionText().getTranslation().get(0).getText();
                    }
                    incidencias.add(titulo + ": " + descripcion);
                }
            }
            red.reemplazarIncidencias(incidencias);
            // US-031 (criterio 5): la web avisa si los avisos llevan tiempo sin actualizarse
            red.setUltimaDescargaIncidencias(java.time.Instant.now());
            return true;
        } catch (Exception e) {
            System.err.println("Motivo del fallo: " + e.getMessage());
            return false;
        }
    }

    /**
     * Convierte un aviso del JSON de Renfe en un AvisoOficial: título, descripción, rutas y estaciones
     * afectadas y hora de inicio. Lo necesitamos para que ServicioIncidencias no dependa del formato del JSON.
     */
    private static AvisoOficial avisoDe(String id, GtfsRtJsonDto.Alert alerta) {
        Set<String> rutas = new LinkedHashSet<>();
        Set<String> estaciones = new LinkedHashSet<>();
        if (alerta.getInformedEntity() != null) {
            for (GtfsRtJsonDto.EntitySelector afectado : alerta.getInformedEntity()) {
                if (afectado == null) continue;
                if (afectado.getRouteId() != null && !afectado.getRouteId().isBlank()) rutas.add(afectado.getRouteId().trim());
                if (afectado.getStopId() != null && !afectado.getStopId().isBlank()) estaciones.add(afectado.getStopId().trim());
            }
        }
        Long inicio = null;
        if (alerta.getActivePeriod() != null) {
            for (GtfsRtJsonDto.TimeRange periodo : alerta.getActivePeriod()) {
                if (periodo != null && periodo.getStart() != null) { inicio = periodo.getStart(); break; }
            }
        }
        return new AvisoOficial(id, primerTexto(alerta.getHeaderText()), primerTexto(alerta.getDescriptionText()),
                rutas, estaciones, inicio);
    }

    /** Devuelve el primer texto traducido de un campo del aviso, o null si no hay; lo necesitamos para leer título y descripción. */
    private static String primerTexto(GtfsRtJsonDto.TranslatedString texto) {
        if (texto == null || texto.getTranslation() == null) return null;
        for (GtfsRtJsonDto.Translation t : texto.getTranslation()) {
            if (t != null && t.getText() != null && !t.getText().isBlank()) return t.getText().trim();
        }
        return null;
    }
}
