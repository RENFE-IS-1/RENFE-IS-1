package com.backendapi.controlador;

import com.backendapi.ActualizadorTiempoReal;
import consultas.BuscadorEstaciones;
import consultas.ConsultaLlegadas;
import modelo.DetalleEstacion;
import modelo.Estacion;
import modelo.GtfsRtJsonDto;
import modelo.Llegada;
import modelo.LlegadaDTO;
import modelo.MotivoSinLlegadas;
import modelo.MotivoSinRuta;
import modelo.ParadaHorario;
import modelo.Ruta;
import modelo.TipoTituloTransporte;
import repositorio.RedTransporte;
import servicio.ComparadoresRuta;
import servicio.ComprobadorTituloTransporte;
import servicio.ServicioBuscadorRutas;
import servicio.ServicioComparadorRutas;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.List;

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
    private final ComprobadorTituloTransporte comprobadorTitulo;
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
        this.comprobadorTitulo = new ComprobadorTituloTransporte();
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

    /**
     * US-024 / US-012: si la última descarga correcta de posiciones tiene más de estos milisegundos,
     * los datos se consideran antiguos (umbral acordado en «Mejoras y decisiones»: 2 minutos).
     */
    static final long MS_DATOS_ANTIGUOS = 2 * 60 * 1000L;

    /**
     * US-024: sitúa cada tren de Madrid sobre el tramo de vía entre las dos estaciones más próximas a
     * su GPS y añade lo que necesita su ficha: línea y color, destino, próxima parada y retraso de ese
     * tren concreto. «actualizado» es la hora de la última descarga correcta de posiciones de Renfe (no
     * la de la petición) y «obsoleto» dice si tiene más de 2 minutos (criterios 2 a 5).
     */
    @GetMapping("/trenes/mapa")
    public java.util.Map<String, Object> obtenerTrenesParaMapa() {
        List<GtfsRtJsonDto.VehiclePosition> posiciones = (actualizadorTiempoReal != null)
                ? actualizadorTiempoReal.getPosicionesEnVivo()
                : java.util.Collections.emptyList();

        List<Estacion> todasEstaciones = red.getAllEstaciones();
        java.util.List<java.util.Map<String, Object>> trenes = new java.util.ArrayList<>();

        for (GtfsRtJsonDto.VehiclePosition vp : posiciones) {
            if (vp == null || vp.getPosition() == null) continue;
            Double latitud = vp.getPosition().getLatitude();
            Double longitud = vp.getPosition().getLongitude();
            if (!coordenadasValidas(latitud, longitud)) continue;
            double lat = latitud, lon = longitud;

            String tripId = (vp.getTrip() != null && vp.getTrip().getTripId() != null) ? vp.getTrip().getTripId() : "";
            // Revisión: el feed de posiciones de Renfe es de toda España. Sin este filtro, los trenes de
            // Sevilla, Valencia o Santander se pintaban en Madrid (sobre la estación de Madrid más cercana
            // a su GPS). Solo se muestran los del núcleo de Madrid, cuyo trip_id empieza por "10".
            if (!tripId.startsWith(com.backendapi.servicio.ServicioIncidencias.PREFIJO_VIAJES_MADRID)) continue;

            // Línea: la del viaje en los horarios si se conoce; si no, la que se deduce del identificador.
            modelo.Viaje viaje = red.getViaje(tripId);
            modelo.Linea lineaGtfs = viaje != null ? red.getLinea(viaje.getRouteId()) : null;
            String linea = lineaGtfs != null && lineaGtfs.getShortName() != null
                    ? lineaGtfs.getShortName() : extraerLineaDeRouteId(tripId);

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

            // Destino y próxima parada, según el recorrido de ESTE viaje en los horarios.
            List<ParadaHorario> recorrido = new java.util.ArrayList<>(red.getRutaDeViaje(tripId));
            recorrido.sort(java.util.Comparator.comparingInt(ParadaHorario::getStopSequence));
            Estacion destino = recorrido.isEmpty() ? null : red.getEstacion(recorrido.get(recorrido.size() - 1).getStopId());
            Estacion proxima = proximaParada(recorrido, lat, lon);

            // Retraso de este tren (no de otro de la misma línea): en su próxima parada o, si no hay
            // dato ahí, el primero que trae el viaje.
            int retrasoSegundos = proxima != null ? red.getRetrasoEnParada(tripId, proxima.getId()) : 0;
            if (retrasoSegundos <= 0) retrasoSegundos = red.getRetrasoViajeSegundos(tripId);

            java.util.Map<String, Object> item = new java.util.LinkedHashMap<>();
            item.put("tripId", tripId);
            item.put("linea", linea);
            item.put("color", lineaGtfs != null && lineaGtfs.getColor() != null && !lineaGtfs.getColor().isBlank()
                    ? "#" + lineaGtfs.getColor() : null);
            item.put("destino", destino != null ? destino.getNombre() : "");
            item.put("proximaParada", proxima != null ? proxima.getNombre() : "");
            item.put("retrasoSegundos", Math.max(0, retrasoSegundos));
            item.put("desde", estA.getId());
            item.put("hasta", hastaId);
            item.put("progreso", Math.round(progreso * 100.0) / 100.0);
            trenes.add(item);
        }

        long ultimaDescargaMs = actualizadorTiempoReal != null ? actualizadorTiempoReal.getUltimaDescargaPosicionesMs() : -1;
        boolean conDatos = ultimaDescargaMs >= 0;
        // TT-003.6: la hora que se enseña es la de los datos según Renfe; solo si Renfe no la manda,
        // la de la descarga. Así un feed que Renfe no renueva se marca como antiguo aunque se descargue.
        java.time.Instant horaDatos = conDatos ? actualizadorTiempoReal.getHoraDatosPosiciones() : null;
        long horaMs = horaDatos != null ? horaDatos.toEpochMilli() : ultimaDescargaMs;

        java.util.Map<String, Object> respuesta = new java.util.LinkedHashMap<>();
        respuesta.put("disponible", actualizadorTiempoReal != null);
        respuesta.put("actualizado", conDatos ? java.time.Instant.ofEpochMilli(horaMs).toString() : null);
        respuesta.put("descargado", conDatos ? java.time.Instant.ofEpochMilli(ultimaDescargaMs).toString() : null);
        respuesta.put("obsoleto", conDatos && System.currentTimeMillis() - horaMs > MS_DATOS_ANTIGUOS);
        respuesta.put("trenes", trenes);
        return respuesta;
    }

    private static boolean coordenadasValidas(Double lat, Double lon) {
        if (lat == null || lon == null || lat.isNaN() || lon.isNaN()) return false;
        if (lat < -90 || lat > 90 || lon < -180 || lon > 180) return false;
        return !(lat == 0.0 && lon == 0.0);
    }

    /**
     * Próxima parada de un tren: de su recorrido, la parada más cercana a su GPS; si el tren ya la ha
     * dejado atrás (está más cerca de la siguiente que la propia parada de ella), la siguiente.
     */
    private Estacion proximaParada(List<ParadaHorario> recorrido, double lat, double lon) {
        List<Estacion> paradas = new java.util.ArrayList<>();
        for (ParadaHorario ph : recorrido) {
            Estacion e = red.getEstacion(ph.getStopId());
            if (e != null) paradas.add(e);
        }
        if (paradas.isEmpty()) return null;
        int k = 0;
        double mejor = Double.MAX_VALUE;
        for (int i = 0; i < paradas.size(); i++) {
            double d = distancia2(paradas.get(i), lat, lon);
            if (d < mejor) { mejor = d; k = i; }
        }
        if (k + 1 < paradas.size()) {
            Estacion actual = paradas.get(k), siguiente = paradas.get(k + 1);
            // Si el tren está entre la parada k y la k+1 (más cerca de la k+1 que la propia k), ya va hacia la k+1.
            if (distancia2(siguiente, lat, lon) < distancia2(siguiente, actual.getLatitud(), actual.getLongitud())) {
                return siguiente;
            }
        }
        return paradas.get(k);
    }

    private static double distancia2(Estacion e, double lat, double lon) {
        double dLat = e.getLatitud() - lat, dLon = e.getLongitud() - lon;
        return dLat * dLat + dLon * dLon;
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

    public record EstacionSugerencia(String id, String nombre, double latitud, double longitud, List<String> lineas) {}

    /** US-020: Sugerencias de estaciones con sus líneas para distinguir nombres parecidos. */
    @GetMapping("/estaciones/sugerencias")
    public List<EstacionSugerencia> sugerenciasEstaciones(@RequestParam(name = "nombre") String nombre) {
        if (nombre == null || nombre.trim().length() < 2) return List.of();
        return buscadorEstaciones.buscar(nombre).stream()
                .map(e -> new EstacionSugerencia(
                        e.getId(),
                        e.getNombre(),
                        e.getLatitud(),
                        e.getLongitud(),
                        consultaLlegadas.lineasDeEstacion(e)))
                .toList();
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

    /** US-002 / US-010 / US-011 / US-027: rutas con trenes reales, precio y ámbito del título de transporte. */
    @GetMapping("/rutas")
    public List<Ruta> rutas(
            @RequestParam(name = "origen") String origen,
            @RequestParam(name = "destino") String destino,
            @RequestParam(name = "salida", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime salida,
            @RequestParam(name = "modo", required = false, defaultValue = "salida") String modo,
            @RequestParam(name = "criterio", required = false, defaultValue = "tiempo") String criterio,
            @RequestParam(name = "titulo", required = false, defaultValue = "BILLETE_SENCILLO") String titulo,
            @RequestParam(name = "zonaAbono", required = false) String zonaAbono,
            @RequestParam(name = "tituloOrigen", required = false) String tituloOrigen,
            @RequestParam(name = "tituloDestino", required = false) String tituloDestino,
            @RequestParam(name = "caducidadTitulo", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate caducidadTitulo) {

        LocalDateTime hora = salida != null ? salida : ahora();
        if (!"salida".equalsIgnoreCase(modo) && !"llegada".equalsIgnoreCase(modo)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "El modo de búsqueda debe ser salida o llegada.");
        }
        TipoTituloTransporte tipoTitulo = TipoTituloTransporte.desdeTexto(titulo);
        Estacion estacionOrigen = estacion(origen);
        Estacion estacionDestino = estacion(destino);
        List<Ruta> encontradas;
        // Las rutas se calculan con el precio del billete sencillo; después se comprueba si el título
        // del viajero las cubre y solo entonces se aplica su precio (US-027, criterios 4 a 6 y 8).
        if ("salida".equalsIgnoreCase(modo)) {
            encontradas = buscadorRutas.buscarRutas(estacionOrigen, estacionDestino, hora);
        } else {
            encontradas = buscadorRutas.buscarRutasLlegadaAntes(estacionOrigen, estacionDestino, hora);
        }

        if (encontradas.isEmpty()) {
            return encontradas;
        }
        comprobadorTitulo.aplicar(encontradas, new ComprobadorTituloTransporte.TituloViajero(
                tipoTitulo, zonaAbono, tituloOrigen, tituloDestino, caducidadTitulo));
        // US-022: cada ruta con tiempo real dice de cuándo es ese dato
        LocalDateTime ultimaDescarga = consultaLlegadas.horaUltimaDescargaTiempoReal();
        encontradas.forEach(r -> r.setUltimaActualizacionTiempoReal(ultimaDescarga));

        // US-011, criterios 3 y 4: con «tiempo», por hora de llegada (salir) o de salida más tardía (llegar)
        Comparator<Ruta> comp = ComparadoresRuta.para(criterio, "llegada".equalsIgnoreCase(modo));

        comparadorRutas.marcarVentajas(encontradas);
        return comparadorRutas.ordenarRutas(encontradas, comp);
    }

    /** US-022/US-011: motivo del fallo y, si existe, la primera salida planificada disponible. */
    /**
     * US-022: respuesta cuando no hay ruta: el motivo (para que la web elija qué proponer), el texto y,
     * si la hay, la primera salida con trenes (US-011, criterio 6).
     */
    public record SinRuta(MotivoSinRuta motivo, String mensaje, LocalDateTime primeraSalidaDisponible) {}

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
        Estacion estacionOrigen = estacion(origen);
        Estacion estacionDestino = estacion(destino);
        LocalDateTime hora = salida != null ? salida : ahora();
        MotivoSinRuta motivo = buscadorRutas.motivoSinRuta(estacionOrigen, estacionDestino, hora);
        LocalDateTime primeraSalida = motivo == MotivoSinRuta.SIN_CONEXION
                || motivo == MotivoSinRuta.MISMA_ESTACION
                ? null
                : buscadorRutas.buscarPrimeraSalidaDisponible(estacionOrigen, estacionDestino, hora);
        return new SinRuta(motivo, motivo.getMensaje(), primeraSalida);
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
