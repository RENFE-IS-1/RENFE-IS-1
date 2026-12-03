package com.backendapi.controlador;

import com.backendapi.ActualizadorTiempoReal;
import consultas.BuscadorEstaciones;
import consultas.ConsultaLlegadas;
import modelo.DetalleEstacion;
import modelo.Estacion;
import modelo.Llegada;
import modelo.LlegadaDTO;
import modelo.MotivoSinLlegadas;
import modelo.MotivoSinRuta;
import modelo.Ruta;
import repositorio.RedTransporte;
import servicio.ComparadoresRuta;
import servicio.ServicioBuscadorRutas;
import servicio.ServicioComparadorRutas;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.List;
import modelo.GtfsRtJsonDto;

/**
 * API REST del proyecto. Se puede probar desde el navegador en /swagger-ui.html.
 */
@RestController
@RequestMapping("/api")
@CrossOrigin(origins = "*")
public class RutasController {

    private static final ZoneId MADRID = ZoneId.of("Europe/Madrid");

    private final RedTransporte red;
    private final BuscadorEstaciones buscadorEstaciones;
    private final ConsultaLlegadas consultaLlegadas;
    private final ServicioBuscadorRutas buscadorRutas;
    private final ServicioComparadorRutas comparadorRutas;
    private final ActualizadorTiempoReal actualizadorTiempoReal;

    // 1. Constructor de 4 parámetros (para que los tests de integración sigan funcionando)
    public RutasController(RedTransporte red, BuscadorEstaciones buscadorEstaciones,
                           ConsultaLlegadas consultaLlegadas, ServicioBuscadorRutas buscadorRutas) {
        this(red, buscadorEstaciones, consultaLlegadas, buscadorRutas, null);
    }

    // 2. Constructor principal de 5 parámetros (usado por Spring Boot)
    @Autowired
    public RutasController(RedTransporte red, BuscadorEstaciones buscadorEstaciones,
                           ConsultaLlegadas consultaLlegadas, ServicioBuscadorRutas buscadorRutas,
                           ActualizadorTiempoReal actualizadorTiempoReal) {
        this.red = red;
        this.buscadorEstaciones = buscadorEstaciones;
        this.consultaLlegadas = consultaLlegadas;
        this.buscadorRutas = buscadorRutas;
        this.comparadorRutas = new ServicioComparadorRutas();
        this.actualizadorTiempoReal = actualizadorTiempoReal;
    }

    /** US-024: Devuelve las posiciones en tiempo real de los trenes para el mapa. */
    @GetMapping("/trenes/posiciones")
    public List<GtfsRtJsonDto.VehiclePosition> obtenerPosicionesTrenes() {
        if (actualizadorTiempoReal == null) {
            return java.util.Collections.emptyList();
        }
        return actualizadorTiempoReal.getPosicionesEnVivo();
    }
    
    /** US-024: Sitúa cada tren sobre el tramo de vía entre las dos estaciones más próximas a su GPS. */
    @GetMapping("/trenes/mapa")
    public java.util.Map<String, Object> obtenerTrenesParaMapa() {
        List<GtfsRtJsonDto.VehiclePosition> posiciones = (actualizadorTiempoReal != null)
                ? actualizadorTiempoReal.getPosicionesEnVivo()
                : java.util.Collections.emptyList();

        List<Estacion> todasEstaciones = red.getAllEstaciones();
        java.util.List<java.util.Map<String, Object>> trenes = new java.util.ArrayList<>();

        for (GtfsRtJsonDto.VehiclePosition vp : posiciones) {
            if (vp == null || vp.getPosition() == null) continue;

            double lat = vp.getPosition().getLatitude();
            double lon = vp.getPosition().getLongitude();
            if (lat == 0.0 && lon == 0.0) continue;

            String tripId = (vp.getTrip() != null && vp.getTrip().getTripId() != null) ? vp.getTrip().getTripId() : "";
            // Revisión: el feed de posiciones de Renfe es de toda España. Sin este filtro, los trenes de
            // Sevilla, Valencia o Santander se pintaban en Madrid (sobre la estación de Madrid más cercana
            // a su GPS). Solo se muestran los del núcleo de Madrid, cuyo trip_id empieza por "10".
            if (!tripId.startsWith(com.backendapi.servicio.ServicioIncidencias.PREFIJO_VIAJES_MADRID)) continue;
            String linea = extraerLineaDeRouteId(tripId);

            // Filtramos estaciones de esa línea si la conocemos; si no, usamos todas
            List<Estacion> candidatas = !linea.isBlank() ? red.getEstacionesDeLinea(linea) : java.util.Collections.emptyList();
            if (candidatas.size() < 2) candidatas = todasEstaciones;

            Estacion[] dosCercanas = buscarDosEstacionesMasCercanas(candidatas, lat, lon);
            Estacion estA = dosCercanas[0];
            Estacion estB = dosCercanas[1];
            if (estA == null) continue;

            double progreso = 0.0;
            String hastaId = estA.getId();

            if (estB != null) {
                double dAx = estB.getLatitud() - estA.getLatitud();
                double dAy = estB.getLongitud() - estA.getLongitud();
                double len2 = dAx * dAx + dAy * dAy;
                if (len2 > 1e-10) {
                    double t = ((lat - estA.getLatitud()) * dAx + (lon - estA.getLongitud()) * dAy) / len2;
                    progreso = Math.max(0.0, Math.min(1.0, t));
                    hastaId = estB.getId();
                }
            }

            int retrasoSegundos = 0;
            if (!linea.isBlank()) {
                try {
                    List<Llegada> prox = consultaLlegadas.proximasLlegadas(estA, ahora(), 3, linea);
                    for (Llegada l : prox) {
                        if (l.retrasoMinutos() > 0) {
                            retrasoSegundos = l.retrasoMinutos() * 60;
                            break;
                        }
                    }
                } catch (Exception ignored) {}
            }

            java.util.Map<String, Object> item = new java.util.LinkedHashMap<>();
            item.put("tripId", tripId);
            item.put("linea", linea);
            item.put("destino", "");
            item.put("retrasoSegundos", retrasoSegundos);
            item.put("desde", estA.getId());
            item.put("hasta", hastaId);
            item.put("progreso", Math.round(progreso * 100.0) / 100.0);
            trenes.add(item);
            
        }

        java.time.Instant actualizado = !trenes.isEmpty() ? java.time.Instant.now() : null;

        java.util.Map<String, Object> respuesta = new java.util.LinkedHashMap<>();
        respuesta.put("disponible", actualizadorTiempoReal != null);
        respuesta.put("actualizado", actualizado != null ? actualizado.toString() : null);
        respuesta.put("obsoleto", false);
        respuesta.put("trenes", trenes);
        return respuesta;
    }

    private Estacion[] buscarDosEstacionesMasCercanas(List<Estacion> estaciones, double lat, double lon) {
        Estacion primera = null, segunda = null;
        double dist1 = Double.MAX_VALUE, dist2 = Double.MAX_VALUE;
        for (Estacion e : estaciones) {
            double dLat = e.getLatitud() - lat;
            double dLon = e.getLongitud() - lon;
            double d2 = dLat * dLat + dLon * dLon;
            if (d2 < dist1) {
                dist2 = dist1; segunda = primera;
                dist1 = d2; primera = e;
            } else if (d2 < dist2) {
                dist2 = d2; segunda = e;
            }
        }
        return new Estacion[]{ primera, segunda };
    }

    private String extraerLineaDeRouteId(String routeId) {
        if (routeId == null || routeId.isBlank()) return "";
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(C\\d+[a-z]?)", java.util.regex.Pattern.CASE_INSENSITIVE).matcher(routeId);
        return m.find() ? m.group(1).toUpperCase() : routeId;
    }

    /** Todas las estaciones o, con ?nombre=, las que coinciden (sin distinguir tildes ni mayúsculas). */
    @GetMapping("/estaciones")
    public List<Estacion> estaciones(@RequestParam(name = "nombre", required = false) String nombre) {
        if (nombre == null || nombre.isBlank()) return red.getAllEstaciones();
        return buscadorEstaciones.buscar(nombre);
    }

    /** US-004: próximos trenes de una estación adaptados al DTO de tiempo real. */
    @GetMapping("/estaciones/{id}/llegadas")
    public List<LlegadaDTO> llegadas(
            @PathVariable("id") String id,
            @RequestParam(name = "desde", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime desde,
            @RequestParam(name = "linea", required = false) String linea,
            @RequestParam(name = "max", defaultValue = "10") int max) {
        
        LocalDateTime hora = desde != null ? desde : ahora();
        List<Llegada> listaLlegadas = consultaLlegadas.proximasLlegadas(estacion(id), hora, max, linea);

        // US-025: la conversión está en LlegadaDTO.desde. Antes se tomaba como hora planificada la que
        // ya llevaba sumado el retraso, y la estimada lo sumaba otra vez.
        return listaLlegadas.stream().map(LlegadaDTO::desde).toList();
    }

    /**
     * US-025: detalle de una estación en una sola respuesta: nombre, ubicación, líneas, próximas
     * llegadas (cada una dice si es tiempo real o horario previsto), hora de la consulta y del último
     * dato en tiempo real y, si no hay llegadas, el motivo. La web lo necesita para la vista de detalle.
     *
     * @param id    código de la estación (stop_id); 404 si no existe
     * @param desde hora desde la que se buscan llegadas; si no se indica, ahora (lo usan los tests)
     * @param linea filtro opcional por línea (C4 incluye C4a y C4b)
     * @param max   número de llegadas, entre 1 y 50
     */
    @GetMapping("/estaciones/{id}/detalle")
    public DetalleEstacion detalleEstacion(
            @PathVariable("id") String id,
            @RequestParam(name = "desde", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime desde,
            @RequestParam(name = "linea", required = false) String linea,
            @RequestParam(name = "max", defaultValue = "10") int max) {
        Estacion est = red.getEstacion(id);
        if (est == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No existe ninguna estación con código '" + id + "'.");
        }
        String filtro = linea == null || linea.isBlank() ? null : linea.trim();
        int cuantas = Math.max(1, Math.min(50, max));
        LocalDateTime hora = desde != null ? desde : ahora();

        List<LlegadaDTO> llegadas = consultaLlegadas.proximasLlegadas(est, hora, cuantas, filtro).stream()
                .map(LlegadaDTO::desde).toList();
        MotivoSinLlegadas motivo = llegadas.isEmpty() ? consultaLlegadas.motivoSinLlegadas(est, hora, filtro) : null;

        return new DetalleEstacion(
                est.getId(), est.getNombre(), est.getLatitud(), est.getLongitud(),
                consultaLlegadas.lineasDeEstacion(est),
                llegadas,
                LocalDateTime.now(MADRID).withNano(0),
                red.isHorariosTiempoRealActivos(),
                consultaLlegadas.horaUltimaDescargaTiempoReal(),
                motivo,
                motivo == null ? null : motivo.getCausa(),
                motivo == null ? null : motivo.getMensaje());
    }

    /** Estaciones del recorrido más largo disponible para una línea de Cercanías. */
    @GetMapping("/lineas/{linea}/estaciones")
    public List<Estacion> estacionesDeLinea(@PathVariable("linea") String linea) {
        List<Estacion> estaciones = red.getEstacionesDeLinea(linea);
        if (estaciones.isEmpty()) {
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND, "No se encontró la línea '" + linea + "'.");
        }
        return estaciones;
    }

    /** Un ramal de una línea (por ejemplo C4a) con sus estaciones en orden. */
    public record Ramal(String nombre, List<Estacion> estaciones) {}

    /**
     * Recorrido completo de una línea para dibujarlo en la web. Las líneas con bifurcación (C4 y C8)
     * devuelven un ramal por cada rama (C4a y C4b, C8a y C8b); las demás, un solo ramal.
     */
    @GetMapping("/lineas/{linea}/ramales")
    public List<Ramal> ramalesDeLinea(@PathVariable("linea") String linea) {
        List<Ramal> ramales = new java.util.ArrayList<>();
        for (String nombre : red.getRamales(linea)) {
            List<Estacion> estaciones = red.getRecorridoCompleto(nombre);
            if (!estaciones.isEmpty()) ramales.add(new Ramal(nombre, estaciones));
        }
        if (ramales.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No se encontró la línea '" + linea + "'.");
        }
        return ramales;
    }

    /** US-002 / US-010 / US-011: rutas con trenes reales, ordenadas por hora de llegada o criterio de comparación. */
    @GetMapping("/rutas")
    public List<Ruta> rutas(
            @RequestParam(name = "origen") String origen,
            @RequestParam(name = "destino") String destino,
            @RequestParam(name = "salida", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime salida,
            @RequestParam(name = "modo", required = false, defaultValue = "salida") String modo,
            @RequestParam(name = "criterio", required = false, defaultValue = "tiempo") String criterio) {
        
        LocalDateTime hora = salida != null ? salida : ahora();
        if (!"salida".equalsIgnoreCase(modo) && !"llegada".equalsIgnoreCase(modo)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "El modo de búsqueda debe ser salida o llegada.");
        }
        Estacion estacionOrigen = estacion(origen);
        Estacion estacionDestino = estacion(destino);
        List<Ruta> encontradas;
        if ("salida".equalsIgnoreCase(modo)) {
            encontradas = buscadorRutas.buscarRutas(estacionOrigen, estacionDestino, hora);
        } else {
            encontradas = buscadorRutas.buscarRutasLlegadaAntes(estacionOrigen, estacionDestino, hora);
        }

        if (encontradas.isEmpty()) {
            return encontradas;
        }
        // US-022: cada ruta con tiempo real dice de cuándo es ese dato
        LocalDateTime ultimaDescarga = consultaLlegadas.horaUltimaDescargaTiempoReal();
        encontradas.forEach(r -> r.setUltimaActualizacionTiempoReal(ultimaDescarga));

        Comparator<Ruta> comp = switch (criterio.toLowerCase()) {
            case "precio" -> ComparadoresRuta.POR_PRECIO;
            case "transbordos" -> ComparadoresRuta.POR_TRANSBORDOS;
            default -> ComparadoresRuta.POR_TIEMPO;
        };

        return comparadorRutas.ordenarRutas(encontradas, comp);
    }

    /** US-022: respuesta cuando no hay ruta: el motivo (para que la web elija qué proponer) y el texto. */
    public record SinRuta(MotivoSinRuta motivo, String mensaje) {}

    /**
     * US-022, criterio 7: por qué {@code /rutas} no ha devuelto ninguna ruta con esos mismos
     * parámetros. La web lo llama solo cuando la lista llega vacía, así {@code /rutas} sigue
     * devolviendo una lista como antes.
     */
    @GetMapping("/rutas/motivo-sin-ruta")
    public SinRuta motivoSinRuta(
            @RequestParam(name = "origen") String origen,
            @RequestParam(name = "destino") String destino,
            @RequestParam(name = "salida", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime salida) {
        MotivoSinRuta motivo = buscadorRutas.motivoSinRuta(estacion(origen), estacion(destino),
                salida != null ? salida : ahora());
        return new SinRuta(motivo, motivo.getMensaje());
    }

    private Estacion estacion(String texto) {
        List<Estacion> encontradas = buscadorEstaciones.buscar(texto);
        
        // 1. Sin coincidencias
        if (encontradas.isEmpty()) {
            throw new ResponseStatusException(
                HttpStatus.NOT_FOUND, 
                "No se encontró ninguna estación llamada '" + texto + "'. Revisa la ortografía."
            );
        }
        
        String normBuscado = BuscadorEstaciones.normalizar(texto);

        // 2. Coincidencia EXACTA (mayúsculas/tildes ignoradas)
        for (Estacion e : encontradas) {
            if (BuscadorEstaciones.normalizar(e.getNombre()).equals(normBuscado)) {
                return e;
            }
        }

        // 3. Caso especial de alias para Atocha o Chamartín
        for (Estacion e : encontradas) {
            String normNombre = BuscadorEstaciones.normalizar(e.getNombre());
            if (normNombre.contains(normBuscado) && (normBuscado.equals("atocha") || normBuscado.equals("chamartin"))) {
                return e;
            }
        }

        // 4. Si solo hay 1 coincidencia única
        if (encontradas.size() == 1) {
            return encontradas.get(0);
        }

        // 5. Si hay 2 o más coincidencias (ej: "alcala" o "san"), lanzamos el error de ambigüedad
        String listaOpciones = encontradas.stream()
                .map(Estacion::getNombre)
                .reduce((a, b) -> a + " | " + b)
                .orElse("");

        throw new ResponseStatusException(
            HttpStatus.BAD_REQUEST, 
            "AMBIGUEDAD:" + texto + ":" + listaOpciones
        );
    }

    private static LocalDateTime ahora() {
        return LocalDateTime.now(MADRID).withSecond(0).withNano(0);
    }

}
