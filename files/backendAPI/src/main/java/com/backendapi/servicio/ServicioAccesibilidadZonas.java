package com.backendapi.servicio;

import com.backendapi.modelo.InformeAccesibilidadZonas;
import com.backendapi.modelo.InformeAccesibilidadZonas.AccesoZona;
import com.backendapi.modelo.InformeAccesibilidadZonas.Franja;
import com.backendapi.modelo.InformeAccesibilidadZonas.IndicadoresFranja;
import com.backendapi.modelo.InformeAccesibilidadZonas.ResultadoZona;
import com.backendapi.modelo.InformeAccesibilidadZonas.Umbrales;
import com.backendapi.modelo.RolUsuario;
import com.backendapi.modelo.Usuario;
import modelo.Estacion;
import modelo.Linea;
import modelo.ParadaHorario;
import modelo.Ruta;
import modelo.Viaje;
import repositorio.RedTransporte;
import servicio.ServicioBuscadorRutas;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Análisis de zonas mal comunicadas (US-008, EP-05).
 *
 * Un ANALISTA indica una o varias zonas (centro y radio) y, si quiere, un día, unas franjas horarias,
 * una estación de destino de interés y sus propios umbrales (criterio 1). Para cada zona se calculan,
 * con los horarios GTFS de la red (criterio 2):
 * - acceso: estaciones dentro del radio, líneas que paran en ellas y tiempo estimado a pie hasta la
 *   estación más cercana;
 * - por franja: trenes por hora en la zona y en su mejor estación, intervalo entre trenes, líneas con
 *   servicio y, si se pidió destino, el tiempo hasta él con el buscador de rutas (criterio 3).
 * Con esos indicadores se marcan las zonas que incumplen algún umbral (criterio 4) y se comparan las
 * zonas en cada franja (criterio 5). El informe documenta indicadores, umbrales y supuestos
 * (criterio 6) y avisa de que no es una clasificación universal (criterio 7).
 */
@Service
public class ServicioAccesibilidadZonas {

    /** Máximo de zonas por análisis: cada zona y franja con destino lanza búsquedas de rutas. */
    static final int MAX_ZONAS = 20;

    /** Máximo de franjas horarias por análisis. */
    static final int MAX_FRANJAS = 6;

    /** Radio por defecto de una zona y radio máximo, en km. */
    static final double RADIO_POR_DEFECTO_KM = 1.0;
    static final double RADIO_MAX_KM = 10.0;

    /** Velocidad a pie supuesta, en km/h. */
    static final double VELOCIDAD_A_PIE_KMH = 4.5;

    /** Factor de rodeo: las calles no van en línea recta, así que se anda un 30 % más que la distancia directa. */
    static final double FACTOR_RODEO = 1.3;

    /** Estaciones de cada zona (las más cercanas al centro) desde las que se busca ruta al destino. */
    static final int ESTACIONES_PARA_DESTINO = 2;

    /** Umbrales por defecto de baja accesibilidad. */
    static final int TIEMPO_ACCESO_MAX_MINUTOS = 15;
    static final double TRENES_POR_HORA_MIN = 4.0;
    static final int TIEMPO_DESTINO_MAX_MINUTOS = 60;

    /** Franjas por defecto: punta de mañana, valle, punta de tarde y noche. */
    static final List<FranjaSolicitada> FRANJAS_POR_DEFECTO = List.of(
            new FranjaSolicitada("07:00", "09:00"),
            new FranjaSolicitada("11:00", "13:00"),
            new FranjaSolicitada("17:00", "19:00"),
            new FranjaSolicitada("21:00", "23:00"));

    private static final int SEGUNDOS_DIA = 24 * 3600;

    /** Zona pedida por el analista: centro (latitud y longitud) y radio en km (opcional). */
    public record ZonaSolicitada(String nombre, Double latitud, Double longitud, Double radioKm) {}

    /** Franja pedida por el analista, con horas "HH:mm". */
    public record FranjaSolicitada(String desde, String hasta) {}

    /**
     * Datos de la petición. Solo "zonas" es obligatorio; el resto tiene valor por defecto.
     *
     * @param fecha    día cuyos horarios se usan (por defecto, hoy)
     * @param destino  estación de destino de interés, por nombre o id (opcional)
     */
    public record SolicitudAccesibilidad(List<ZonaSolicitada> zonas, LocalDate fecha, List<FranjaSolicitada> franjas,
                                         String destino, Integer tiempoAccesoMaxMinutos, Double trenesPorHoraMin,
                                         Integer tiempoDestinoMaxMinutos) {}

    private final RedTransporte red;
    private final ServicioBuscadorRutas buscador;

    /** Recibe la red de horarios y el buscador de rutas (Spring los inyecta). */
    public ServicioAccesibilidadZonas(RedTransporte red, ServicioBuscadorRutas buscador) {
        this.red = red;
        this.buscador = buscador;
    }

    /**
     * Analiza la accesibilidad de las zonas pedidas. Lo necesitamos para POST /api/analisis/accesibilidad.
     *
     * @param usuario usuario con la sesión iniciada; tiene que ser ANALISTA
     * @param hoy     día de hoy, que se usa si la petición no indica fecha
     * @throws ResponseStatusException 403 si no es ANALISTA; 400 si la petición no es válida
     */
    public InformeAccesibilidadZonas analizar(Usuario usuario, SolicitudAccesibilidad solicitud, LocalDate hoy) {
        // Todo el análisis con los mismos horarios, aunque lleguen unos nuevos a mitad (US-033)
        return red.leerHorarios(() -> analizarConHorarios(usuario, solicitud, hoy));
    }

    private InformeAccesibilidadZonas analizarConHorarios(Usuario usuario, SolicitudAccesibilidad solicitud, LocalDate hoy) {
        if (usuario.getRol() != RolUsuario.ANALISTA) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Solo un analista puede consultar el análisis de accesibilidad.");
        }
        if (solicitud == null || solicitud.zonas() == null || solicitud.zonas().isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Indica al menos una zona.");
        }
        if (solicitud.zonas().size() > MAX_ZONAS) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Como máximo se pueden analizar " + MAX_ZONAS + " zonas.");
        }
        List<Franja> franjas = leerFranjas(solicitud.franjas());
        Umbrales umbrales = new Umbrales(
                positivo(solicitud.tiempoAccesoMaxMinutos(), TIEMPO_ACCESO_MAX_MINUTOS, "tiempoAccesoMaxMinutos"),
                positivo(solicitud.trenesPorHoraMin(), TRENES_POR_HORA_MIN, "trenesPorHoraMin"),
                positivo(solicitud.tiempoDestinoMaxMinutos(), TIEMPO_DESTINO_MAX_MINUTOS, "tiempoDestinoMaxMinutos"));
        Estacion destino = leerDestino(solicitud.destino());
        LocalDate fechaSolicitada = solicitud.fecha() == null ? hoy : solicitud.fecha();
        LocalDate fecha = fechaConHorarios(fechaSolicitada);

        List<ResultadoZona> zonas = new ArrayList<>();
        Set<String> nombres = new HashSet<>();
        for (int i = 0; i < solicitud.zonas().size(); i++) {
            ResultadoZona zona = analizarZona(solicitud.zonas().get(i), i + 1, franjas, fecha, destino, umbrales);
            if (!nombres.add(zona.nombre())) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Hay dos zonas con el nombre \"" + zona.nombre() + "\".");
            }
            zonas.add(zona);
        }

        // Comparación entre zonas en cada franja (criterio 5): de menos a más trenes por hora.
        Map<String, List<String>> comparacion = new LinkedHashMap<>();
        for (int f = 0; f < franjas.size(); f++) {
            final int indice = f;
            comparacion.put(franjas.get(f).nombre(), zonas.stream()
                    .sorted(Comparator.comparingDouble((ResultadoZona z) -> z.porFranja().get(indice).trenesPorHora())
                            .thenComparing(ResultadoZona::nombre))
                    .map(ResultadoZona::nombre).toList());
        }
        List<String> bajas = zonas.stream().filter(ResultadoZona::bajaAccesibilidadEnAlgunaFranja)
                .map(ResultadoZona::nombre).toList();

        return new InformeAccesibilidadZonas(fechaSolicitada, fecha, destino == null ? null : destino.getNombre(),
                franjas, zonas, comparacion, bajas, umbrales, descripcionIndicadores(), supuestos(),
                limitaciones(fechaSolicitada, fecha));
    }

    /** Calcula los indicadores de una zona en todas las franjas. */
    private ResultadoZona analizarZona(ZonaSolicitada z, int posicion, List<Franja> franjas, LocalDate fecha,
                                       Estacion destino, Umbrales umbrales) {
        if (z == null || z.latitud() == null || z.longitud() == null
                || Math.abs(z.latitud()) > 90 || Math.abs(z.longitud()) > 180) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "La zona " + posicion + " necesita una latitud y una longitud válidas.");
        }
        double radio = z.radioKm() == null ? RADIO_POR_DEFECTO_KM : z.radioKm();
        if (radio <= 0 || radio > RADIO_MAX_KM) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "El radio de la zona " + posicion + " debe estar entre 0 y " + RADIO_MAX_KM + " km.");
        }
        String nombre = z.nombre() == null || z.nombre().isBlank() ? "Zona " + posicion : z.nombre().trim();
        double lat = z.latitud();
        double lon = z.longitud();

        // Estaciones de la zona, de la más cercana a la más lejana.
        List<Estacion> enZona = new ArrayList<>(red.getEstacionesEnRadio(lat, lon, radio));
        enZona.sort(Comparator.comparingDouble(e -> e.distanciaEnKm(lat, lon)));
        Estacion cercana = masCercana(lat, lon);
        Double distancia = cercana == null ? null : redondear(cercana.distanciaEnKm(lat, lon));
        Integer acceso = cercana == null ? null : minutosAPie(cercana.distanciaEnKm(lat, lon));
        Set<String> lineasZona = new TreeSet<>();
        for (Estacion e : enZona) {
            for (Linea l : red.getLineasEnEstacion(e.getId())) if (l.getShortName() != null) lineasZona.add(l.getShortName().trim());
        }
        AccesoZona accesoZona = new AccesoZona(enZona.stream().map(Estacion::getNombre).toList(),
                new ArrayList<>(lineasZona), cercana == null ? null : cercana.getNombre(), distancia, acceso);

        // Si no hay estaciones en el radio, la gente de la zona tiene que ir a la más cercana.
        List<Estacion> origenes = enZona.isEmpty() && cercana != null ? List.of(cercana) : enZona;

        List<IndicadoresFranja> porFranja = new ArrayList<>();
        boolean algunaBaja = false;
        for (Franja f : franjas) {
            IndicadoresFranja ind = indicadoresFranja(f, origenes, fecha, lat, lon, destino, acceso, umbrales);
            algunaBaja |= ind.bajaAccesibilidad();
            porFranja.add(ind);
        }
        return new ResultadoZona(nombre, lat, lon, radio, accesoZona, porFranja, algunaBaja);
    }

    /** Indicadores de una zona en una franja y umbrales que incumple. */
    private IndicadoresFranja indicadoresFranja(Franja f, List<Estacion> estaciones, LocalDate fecha, double lat,
                                                double lon, Estacion destino, Integer acceso, Umbrales umbrales) {
        int ini = segundosDelDia(f.desde());
        int fin = segundosDelDia(f.hasta());
        double horas = (fin - ini) / 3600.0;

        Set<String> trenesZona = new HashSet<>();
        Set<String> lineas = new TreeSet<>();
        String mejor = null;
        int trenesMejor = 0;
        for (Estacion e : estaciones) {
            Set<String> trenesEstacion = new HashSet<>();
            for (ParadaHorario p : red.getHorariosEstacion(e.getId())) {
                Viaje v = red.getViaje(p.getTripId());
                if (v == null || !circulaEnFranja(v, p.getDepartureTime(), fecha, ini, fin)) continue;
                trenesEstacion.add(v.getId());
                Linea l = red.getLinea(v.getRouteId());
                if (l != null && l.getShortName() != null) lineas.add(l.getShortName().trim());
            }
            trenesZona.addAll(trenesEstacion);
            if (trenesEstacion.size() > trenesMejor) {
                trenesMejor = trenesEstacion.size();
                mejor = e.getNombre();
            }
        }
        double porHora = redondear(trenesZona.size() / horas);
        double porHoraMejor = redondear(trenesMejor / horas);
        Double intervalo = trenesMejor == 0 ? null : redondear(60.0 * horas / trenesMejor);

        Integer tiempoDestino = destino == null ? null : tiempoHastaDestino(estaciones, lat, lon, destino, fecha.atTime(LocalTime.parse(f.desde())));

        List<String> motivos = new ArrayList<>();
        if (acceso == null) {
            motivos.add("No hay ninguna estación en la red.");
        } else if (acceso > umbrales.tiempoAccesoMaxMinutos()) {
            motivos.add("Acceso a pie de " + acceso + " min a la estación más cercana (máximo " + umbrales.tiempoAccesoMaxMinutos() + ").");
        }
        if (porHora < umbrales.trenesPorHoraMin()) {
            motivos.add(porHora + " trenes por hora (mínimo " + umbrales.trenesPorHoraMin() + ").");
        }
        if (destino != null) {
            if (tiempoDestino == null) {
                motivos.add("No hay ruta en tren hasta " + destino.getNombre() + " saliendo en esta franja.");
            } else if (tiempoDestino > umbrales.tiempoDestinoMaxMinutos()) {
                motivos.add(tiempoDestino + " min hasta " + destino.getNombre() + " (máximo " + umbrales.tiempoDestinoMaxMinutos() + ").");
            }
        }
        return new IndicadoresFranja(f.nombre(), porHora, mejor, porHoraMejor, intervalo, new ArrayList<>(lineas),
                tiempoDestino, !motivos.isEmpty(), motivos);
    }

    /**
     * Indica si un tren pasa por la parada dentro de la franja del día "fecha". Las horas del GTFS
     * pueden pasar de las 24:00 en los trenes que salen la noche anterior, así que también cuenta un
     * tren del día anterior cuya hora menos 24 h cae en la franja.
     */
    private boolean circulaEnFranja(Viaje v, int segundos, LocalDate fecha, int ini, int fin) {
        if (segundos >= ini && segundos < fin && red.isServicioActivo(v.getServiceId(), fecha)) return true;
        int delDiaAnterior = segundos - SEGUNDOS_DIA;
        return delDiaAnterior >= ini && delDiaAnterior < fin && red.isServicioActivo(v.getServiceId(), fecha.minusDays(1));
    }

    /**
     * Minutos desde el centro de la zona hasta el destino saliendo a "salida": a pie hasta una de las
     * estaciones más cercanas, espera y tren (con el buscador de rutas, que tiene en cuenta los
     * transbordos). Devuelve el mejor de las ESTACIONES_PARA_DESTINO estaciones más cercanas, o null
     * si no hay ruta.
     */
    private Integer tiempoHastaDestino(List<Estacion> estaciones, double lat, double lon, Estacion destino,
                                       LocalDateTime salida) {
        Integer mejor = null;
        for (Estacion e : estaciones.subList(0, Math.min(ESTACIONES_PARA_DESTINO, estaciones.size()))) {
            int aPie = minutosAPie(e.distanciaEnKm(lat, lon));
            Integer total;
            if (e.getId().equals(destino.getId())) {
                total = aPie;
            } else {
                List<Ruta> rutas = buscador.buscarRutas(e, destino, salida.plusMinutes(aPie));
                total = rutas.isEmpty() || rutas.get(0).getFechaHoraLlegada() == null ? null
                        : (int) Duration.between(salida, rutas.get(0).getFechaHoraLlegada()).toMinutes();
            }
            if (total != null && (mejor == null || total < mejor)) mejor = total;
        }
        return mejor;
    }

    /** Estación activa más cercana a un punto, o null si la red no tiene estaciones. */
    private Estacion masCercana(double lat, double lon) {
        return red.getAllEstaciones().stream().filter(Estacion::isActiva)
                .min(Comparator.comparingDouble(e -> e.distanciaEnKm(lat, lon))).orElse(null);
    }

    /** Minutos a pie para una distancia en línea recta, con el factor de rodeo (redondeado hacia arriba). */
    static int minutosAPie(double distanciaKm) {
        return (int) Math.ceil(distanciaKm * FACTOR_RODEO / VELOCIDAD_A_PIE_KMH * 60);
    }

    /**
     * Día cuyos horarios se usan. Si el día pedido no está dentro de la validez del GTFS (por ejemplo,
     * porque los horarios cargados ya caducaron), se usa el último día válido que cae en el mismo día
     * de la semana, para comparar un lunes con un lunes.
     */
    LocalDate fechaConHorarios(LocalDate pedida) {
        LocalDate ini = red.getInicioValidez();
        LocalDate fin = red.getFinValidez();
        if (ini == null || fin == null) return pedida;
        if (!pedida.isBefore(ini) && !pedida.isAfter(fin)) return pedida;
        int atras = (fin.getDayOfWeek().getValue() - pedida.getDayOfWeek().getValue() + 7) % 7;
        LocalDate mismoDia = fin.minusDays(atras);
        return mismoDia.isBefore(ini) ? fin : mismoDia;
    }

    /** Convierte y valida las franjas; sin franjas se usan las de por defecto. */
    private static List<Franja> leerFranjas(List<FranjaSolicitada> pedidas) {
        List<FranjaSolicitada> lista = pedidas == null || pedidas.isEmpty() ? FRANJAS_POR_DEFECTO : pedidas;
        if (lista.size() > MAX_FRANJAS) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Como máximo se pueden comparar " + MAX_FRANJAS + " franjas.");
        }
        List<Franja> franjas = new ArrayList<>();
        Set<String> vistas = new HashSet<>();
        for (FranjaSolicitada f : lista) {
            LocalTime desde = leerHora(f == null ? null : f.desde());
            LocalTime hasta = leerHora(f == null ? null : f.hasta());
            if (!desde.isBefore(hasta)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "En cada franja la hora de inicio debe ser anterior a la de fin (" + desde + "-" + hasta + ").");
            }
            String nombre = desde + "-" + hasta;
            if (vistas.add(nombre)) franjas.add(new Franja(nombre, desde.toString(), hasta.toString()));
        }
        return franjas;
    }

    /** Lee una hora "HH:mm"; 400 si no es válida. */
    private static LocalTime leerHora(String texto) {
        try {
            return LocalTime.parse(texto == null ? "" : texto.trim());
        } catch (DateTimeParseException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Hora de franja no válida: \"" + texto + "\" (usa HH:mm).");
        }
    }

    /** Segundos desde medianoche de una hora "HH:mm". */
    private static int segundosDelDia(String hora) {
        return LocalTime.parse(hora).toSecondOfDay();
    }

    /** Busca la estación de destino por id o por nombre; null si no se pidió, 400 si no existe. */
    private Estacion leerDestino(String destino) {
        if (destino == null || destino.isBlank()) return null;
        Estacion e = red.getEstacion(destino.trim());
        if (e == null) e = red.getEstacionPorNombre(destino);
        if (e == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "La estación de destino no existe.");
        return e;
    }

    /** Usa el valor pedido o el de por defecto; 400 si es cero o negativo. */
    private static int positivo(Integer valor, int porDefecto, String campo) {
        if (valor == null) return porDefecto;
        if (valor <= 0) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El umbral " + campo + " debe ser positivo.");
        return valor;
    }

    private static double positivo(Double valor, double porDefecto, String campo) {
        if (valor == null) return porDefecto;
        if (valor <= 0) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El umbral " + campo + " debe ser positivo.");
        return valor;
    }

    /** Qué mide cada indicador (criterio 6). */
    private static Map<String, String> descripcionIndicadores() {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("tiempoAccesoMinutos", "Minutos a pie estimados desde el centro de la zona hasta la estación más cercana.");
        m.put("trenesPorHora", "Trenes distintos por hora que paran en alguna estación de la zona en la franja, según los horarios programados.");
        m.put("trenesPorHoraMejorEstacion", "Trenes por hora en la estación de la zona con más servicio.");
        m.put("intervaloMedioMinutos", "Minutos medios entre trenes en la mejor estación (60 / trenes por hora).");
        m.put("lineasConServicio", "Líneas con al menos un tren en la zona durante la franja.");
        m.put("tiempoHastaDestinoMinutos", "Minutos desde el centro de la zona hasta el destino saliendo al inicio de la franja: a pie, espera y tren, con transbordos.");
        return m;
    }

    /** Supuestos del cálculo (criterio 6). */
    private static List<String> supuestos() {
        return List.of(
                "Se anda a " + VELOCIDAD_A_PIE_KMH + " km/h y se recorre un " + Math.round((FACTOR_RODEO - 1) * 100)
                        + " % más que la distancia en línea recta.",
                "El centro de la zona representa a toda la zona; no se tiene en cuenta dónde vive la gente.",
                "Si no hay estaciones dentro del radio, se usa la estación más cercana aunque esté fuera.",
                "Para el destino se prueba desde las " + ESTACIONES_PARA_DESTINO + " estaciones de la zona más cercanas al centro.",
                "Se cuentan los trenes programados; no se tienen en cuenta retrasos ni supresiones.");
    }

    /** Limitaciones (criterios 6 y 7). */
    private List<String> limitaciones(LocalDate pedida, LocalDate usada) {
        List<String> textos = new ArrayList<>();
        textos.add("Es un análisis basado en los criterios y umbrales indicados, no una clasificación universal "
                + "de las zonas: con otros umbrales o indicadores el resultado puede cambiar.");
        textos.add("Solo se considera Cercanías Madrid; no se tienen en cuenta Metro, autobuses ni otros transportes, "
                + "así que una zona puede estar bien comunicada por otros medios.");
        textos.add("No se tiene en cuenta la población ni los principales destinos de cada zona (faltan datos de "
                + "viajeros, US-007).");
        if (!red.hayCalendario()) {
            textos.add("No hay calendario de servicios cargado: no se puede saber qué trenes circulan ese día.");
        } else if (!pedida.equals(usada)) {
            textos.add("Los horarios cargados son válidos del " + red.getInicioValidez() + " al " + red.getFinValidez()
                    + " y no incluyen el " + pedida + ": se han usado los del " + usada + ", el último día válido que cae "
                    + "en el mismo día de la semana. Los horarios reales pueden haber cambiado.");
        }
        return textos;
    }

    /** Redondea a dos decimales para que el JSON sea legible. */
    private static double redondear(double valor) {
        return Math.round(valor * 100.0) / 100.0;
    }
}
