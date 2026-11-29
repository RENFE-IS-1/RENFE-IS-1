package com.backendapi.servicio;

import com.backendapi.modelo.Incidencia;
import com.backendapi.modelo.InformeImpactoIncidencias;
import com.backendapi.modelo.InformeImpactoIncidencias.AccesibilidadEstimada;
import com.backendapi.modelo.InformeImpactoIncidencias.Cobertura;
import com.backendapi.modelo.InformeImpactoIncidencias.Diferencia;
import com.backendapi.modelo.InformeImpactoIncidencias.ImpactoLinea;
import com.backendapi.modelo.InformeImpactoIncidencias.IncidenciaAnalizada;
import com.backendapi.modelo.InformeImpactoIncidencias.IndicadoresIncidencias;
import com.backendapi.modelo.InformeImpactoIncidencias.Periodo;
import com.backendapi.modelo.InformeImpactoIncidencias.RetrasoActual;
import com.backendapi.modelo.OrigenIncidencia;
import com.backendapi.modelo.RolUsuario;
import com.backendapi.modelo.Usuario;
import com.backendapi.repositorio.IncidenciaRepository;
import modelo.Estacion;
import modelo.Linea;
import modelo.Viaje;
import repositorio.RedTransporte;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Análisis del impacto de las incidencias en el servicio y la accesibilidad (US-030, EP-05).
 *
 * Un ANALISTA elige un periodo y, si quiere, una línea o unas incidencias concretas (criterio 1).
 * Para cada línea afectada se calculan indicadores observados a partir de las incidencias guardadas
 * en la base de datos (número de incidencias, minutos con incidencia, % del tiempo afectado y
 * viajeros que declararon) y se comparan con un periodo de referencia, solo si el histórico lo cubre
 * (criterio 2). Se muestran las líneas y las estaciones afectadas y la cobertura de los datos
 * (criterio 3). Los resultados observados y los estimados van marcados por separado y se explican
 * las limitaciones (criterio 4).
 *
 * Periodo de referencia: si el periodo dura una semana o menos, es el mismo periodo una semana antes
 * (mismo día de la semana y mismas horas, porque el servicio de Cercanías cambia mucho entre un
 * lunes por la mañana y un domingo). Si dura más de una semana, es el periodo de la misma duración
 * justo anterior.
 */
@Service
public class ServicioAnalisisIncidencias {

    /** Duración máxima del periodo analizado: un año, para no recorrer todo el histórico sin querer. */
    static final int MAX_DIAS_PERIODO = 366;

    /** Duración del periodo analizado por defecto cuando el analista no indica fechas ni incidencias. */
    static final int DIAS_PERIODO_POR_DEFECTO = 7;

    /** Retraso desde el que un tren cuenta como retrasado, en segundos: el mismo que usa US-017 (10 min). */
    static final int RETRASO_SIGNIFICATIVO_SEGUNDOS = ServicioIncidencias.MIN_RETRASO_SEGUNDOS;

    /**
     * Prefijo de los trip_id del núcleo de Cercanías Madrid en el feed de Renfe. El feed en tiempo real
     * es nacional: sin este filtro, un tren de la C3 de Valencia contaría como de la C3 de Madrid.
     */
    static final String PREFIJO_VIAJES_MADRID = "10";

    /** Nombre comercial de una línea dentro de un trip_id, p. ej. "C3" o "C4a" (igual que ServicioIncidencias). */
    private static final Pattern PATRON_LINEA = Pattern.compile("(C\\d+[a-z]?)", Pattern.CASE_INSENSITIVE);

    private static final DateTimeFormatter FORMATO_FECHA = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");

    private final IncidenciaRepository repositorio;
    private final RedTransporte red;

    /** Recibe el repositorio de incidencias y la red de horarios y tiempo real (Spring los inyecta). */
    public ServicioAnalisisIncidencias(IncidenciaRepository repositorio, RedTransporte red) {
        this.repositorio = repositorio;
        this.red = red;
    }

    /**
     * Analiza el impacto de las incidencias en un periodo. Lo necesitamos para GET /api/analisis/incidencias.
     *
     * Las incidencias elegidas (o la línea elegida) deciden qué líneas se analizan. Los indicadores de
     * cada línea cuentan todas sus incidencias del periodo, para compararlos con la referencia con el
     * mismo criterio. Sin línea ni incidencias se analizan todas las líneas con incidencias en el periodo.
     *
     * @param usuario      usuario con la sesión iniciada; tiene que ser ANALISTA
     * @param desde        inicio del periodo; si es null, se usa el de las incidencias elegidas o hace 7 días
     * @param hasta        fin del periodo; si es null, se usa el fin de las incidencias elegidas o ahora
     * @param linea        línea a analizar (opcional)
     * @param idsIncidencias incidencias a analizar (opcional)
     * @param ahora        momento actual; lo que pasa después no se puede observar
     * @throws ResponseStatusException 403 si no es ANALISTA; 404 si alguna incidencia no existe; 400 si
     *         el periodo no es válido, la línea no existe o una incidencia no está en el periodo o la línea
     */
    @Transactional(readOnly = true)
    public InformeImpactoIncidencias analizarImpacto(Usuario usuario, LocalDateTime desde, LocalDateTime hasta,
                                                     String linea, List<Long> idsIncidencias, LocalDateTime ahora) {
        if (usuario.getRol() != RolUsuario.ANALISTA) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Solo un analista puede consultar el análisis de incidencias.");
        }
        List<Long> ids = idsIncidencias == null ? List.of() : idsIncidencias.stream().distinct().toList();
        List<Incidencia> elegidas = buscarElegidas(ids);
        String lineaElegida = linea == null || linea.isBlank() ? null : normalizarLineaExistente(linea);

        // 1. Periodo analizado y periodo de referencia.
        if (desde == null && !elegidas.isEmpty()) {
            desde = elegidas.stream().map(Incidencia::getInicio).min(Comparator.naturalOrder()).get();
        }
        if (hasta == null && !elegidas.isEmpty()) {
            hasta = elegidas.stream().map(i -> i.getFin() == null ? ahora : i.getFin()).max(Comparator.naturalOrder()).get();
        }
        if (hasta == null) hasta = ahora;
        if (desde == null) desde = hasta.minusDays(DIAS_PERIODO_POR_DEFECTO);
        validarPeriodo(desde, hasta, ahora);

        LocalDateTime finObservable = hasta.isAfter(ahora) ? ahora : hasta;
        Duration duracion = Duration.between(desde, finObservable);
        Duration desplazamiento = duracion.compareTo(Duration.ofDays(7)) <= 0 ? Duration.ofDays(7) : duracion;
        LocalDateTime refDesde = desde.minus(desplazamiento);
        LocalDateTime refHasta = finObservable.minus(desplazamiento);

        // 2. Incidencias de los dos periodos.
        List<Incidencia> delPeriodo = repositorio.buscarSolapadasConPeriodo(desde, finObservable);
        List<Incidencia> deReferencia = repositorio.buscarSolapadasConPeriodo(refDesde, refHasta);
        validarElegidas(elegidas, lineaElegida, desde, finObservable);

        // 3. Líneas a analizar.
        Set<String> lineas = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        if (lineaElegida != null) lineas.add(lineaElegida);
        else if (!elegidas.isEmpty()) elegidas.forEach(i -> lineas.add(i.getLinea()));
        else delPeriodo.forEach(i -> lineas.add(i.getLinea()));

        List<Incidencia> periodoLineas = filtrarPorLineas(delPeriodo, lineas);
        List<Incidencia> referenciaLineas = filtrarPorLineas(deReferencia, lineas);

        // 4. Cobertura de los datos.
        LocalDateTime primerRegistro = repositorio.findFirstByOrderByInicioAsc().map(Incidencia::getInicio).orElse(null);
        boolean periodoCubierto = primerRegistro != null && !primerRegistro.isAfter(desde);
        boolean referenciaCubierta = primerRegistro != null && !primerRegistro.isAfter(refDesde);
        LocalDate validoDesde = red.getInicioValidez();
        LocalDate validoHasta = red.getFinValidez();
        boolean horariosVigentes = validoDesde != null && validoHasta != null
                && !validoDesde.isAfter(desde.toLocalDate()) && !validoHasta.isBefore(finObservable.toLocalDate());
        boolean tiempoReal = red.isHorariosTiempoRealActivos();
        Cobertura cobertura = new Cobertura(primerRegistro, periodoCubierto, referenciaCubierta,
                periodoLineas.size(), referenciaLineas.size(), validoDesde, validoHasta, horariosVigentes, tiempoReal);

        // 5. Impacto de cada línea.
        Set<String> lineasConIncidencias = periodoLineas.stream().map(Incidencia::getLinea)
                .collect(Collectors.toCollection(() -> new TreeSet<>(String.CASE_INSENSITIVE_ORDER)));
        boolean periodoLlegaAAhora = !hasta.isBefore(ahora);
        String motivoSinComparacion = referenciaCubierta ? null : motivoSinReferencia(primerRegistro, refDesde);

        List<ImpactoLinea> impactos = new ArrayList<>();
        for (String l : lineas) {
            List<Incidencia> propias = filtrarPorLineas(periodoLineas, Set.of(l));
            IndicadoresIncidencias observado = indicadores(propias, desde, finObservable);
            IndicadoresIncidencias referencia = null;
            Diferencia diferencia = null;
            if (referenciaCubierta) {
                referencia = indicadores(filtrarPorLineas(referenciaLineas, Set.of(l)), refDesde, refHasta);
                diferencia = new Diferencia(
                        observado.numeroIncidencias() - referencia.numeroIncidencias(),
                        observado.minutosConIncidencia() - referencia.minutosConIncidencia(),
                        redondear(observado.porcentajeTiempoAfectado() - referencia.porcentajeTiempoAfectado()));
            }
            boolean activaAhora = propias.stream().anyMatch(Incidencia::isActiva);
            RetrasoActual retraso = periodoLlegaAAhora && activaAhora && tiempoReal ? retrasoActual(l) : null;
            impactos.add(new ImpactoLinea(l, observado, referencia, referenciaCubierta, motivoSinComparacion,
                    diferencia, retraso, accesibilidad(l, lineasConIncidencias)));
        }
        // Primero las líneas más perjudicadas (más tiempo con incidencia).
        impactos.sort(Comparator.comparingLong((ImpactoLinea i) -> i.observado().minutosConIncidencia()).reversed()
                .thenComparing(ImpactoLinea::linea));

        List<Incidencia> mostradas = elegidas.isEmpty() ? periodoLineas : elegidas;
        List<IncidenciaAnalizada> analizadas = new ArrayList<>();
        for (Incidencia i : mostradas.stream().sorted(Comparator.comparing(Incidencia::getInicio)).toList()) {
            analizadas.add(new IncidenciaAnalizada(i.getId(), i.getLinea(), i.getTipo(), i.getOrigen(), i.getInicio(),
                    i.getFin(), i.isActiva(), minutosEnPeriodo(i, desde, finObservable), i.getNumeroDeclarantes()));
        }

        return new InformeImpactoIncidencias(
                new Periodo(desde, hasta, duracion.toMinutes()),
                new Periodo(refDesde, refHasta, Duration.between(refDesde, refHasta).toMinutes()),
                lineaElegida, ids, analizadas, impactos, cobertura,
                limitaciones(cobertura, refDesde));
    }

    /**
     * Busca las incidencias elegidas por el analista. Lo necesitamos para el criterio 1 (elegir incidencias).
     *
     * @throws ResponseStatusException 404 si alguna no existe
     */
    private List<Incidencia> buscarElegidas(List<Long> ids) {
        if (ids.isEmpty()) return List.of();
        List<Incidencia> encontradas = repositorio.findAllById(ids);
        if (encontradas.size() != ids.size()) {
            Set<Long> existentes = encontradas.stream().map(Incidencia::getId).collect(Collectors.toSet());
            Long falta = ids.stream().filter(id -> !existentes.contains(id)).findFirst().orElse(null);
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No existe la incidencia " + falta + ".");
        }
        return encontradas;
    }

    /**
     * Comprueba que el periodo tiene sentido. Lo necesitamos para responder 400 con un mensaje claro
     * en vez de devolver un análisis vacío o recorrer años de histórico.
     */
    private static void validarPeriodo(LocalDateTime desde, LocalDateTime hasta, LocalDateTime ahora) {
        if (!desde.isBefore(hasta)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "La fecha de inicio debe ser anterior a la de fin.");
        }
        if (!desde.isBefore(ahora)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El periodo no puede empezar en el futuro: aún no hay datos.");
        }
        if (Duration.between(desde, hasta).toDays() > MAX_DIAS_PERIODO) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "El periodo no puede durar más de " + MAX_DIAS_PERIODO + " días.");
        }
    }

    /**
     * Comprueba que cada incidencia elegida está dentro del periodo y, si se eligió línea, es de esa línea.
     * Lo necesitamos para no devolver un análisis que no incluye lo que el analista pidió.
     */
    private static void validarElegidas(List<Incidencia> elegidas, String linea, LocalDateTime desde, LocalDateTime fin) {
        for (Incidencia i : elegidas) {
            boolean solapa = i.getInicio().isBefore(fin) && (i.getFin() == null || i.getFin().isAfter(desde));
            if (!solapa) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "La incidencia " + i.getId() + " no estuvo activa en el periodo indicado.");
            }
            if (linea != null && !linea.equalsIgnoreCase(i.getLinea())) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "La incidencia " + i.getId() + " es de la línea " + i.getLinea() + ", no de la " + linea + ".");
            }
        }
    }

    /** Se queda con las incidencias de las líneas indicadas (sin distinguir mayúsculas). */
    private static List<Incidencia> filtrarPorLineas(List<Incidencia> incidencias, Set<String> lineas) {
        Set<String> buscadas = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        buscadas.addAll(lineas);
        return incidencias.stream().filter(i -> buscadas.contains(i.getLinea())).toList();
    }

    /**
     * Calcula los indicadores observados de unas incidencias (de una misma línea) en un periodo.
     * Lo necesitamos para que el periodo analizado y el de referencia se midan igual (criterio 2).
     * Los minutos en que coinciden varias incidencias se cuentan una sola vez.
     */
    static IndicadoresIncidencias indicadores(List<Incidencia> incidencias, LocalDateTime desde, LocalDateTime hasta) {
        Map<OrigenIncidencia, Integer> porOrigen = new EnumMap<>(OrigenIncidencia.class);
        for (OrigenIncidencia o : OrigenIncidencia.values()) porOrigen.put(o, 0);
        int declaraciones = 0;
        List<LocalDateTime[]> tramos = new ArrayList<>();
        for (Incidencia i : incidencias) {
            porOrigen.merge(i.getOrigen(), 1, Integer::sum);
            declaraciones += i.getNumeroDeclarantes();
            LocalDateTime ini = i.getInicio().isBefore(desde) ? desde : i.getInicio();
            LocalDateTime fin = i.getFin() == null || i.getFin().isAfter(hasta) ? hasta : i.getFin();
            if (ini.isBefore(fin)) tramos.add(new LocalDateTime[]{ini, fin});
        }
        long minutos = minutosUnion(tramos);
        long total = Duration.between(desde, hasta).toMinutes();
        double porcentaje = total <= 0 ? 0 : redondear(100.0 * minutos / total);
        return new IndicadoresIncidencias(InformeImpactoIncidencias.OBSERVADO, incidencias.size(), minutos,
                porcentaje, declaraciones, porOrigen);
    }

    /** Minutos cubiertos por al menos un tramo; los solapes cuentan una vez. */
    private static long minutosUnion(List<LocalDateTime[]> tramos) {
        tramos.sort(Comparator.comparing(t -> t[0]));
        long minutos = 0;
        LocalDateTime ini = null, fin = null;
        for (LocalDateTime[] t : tramos) {
            if (fin == null || t[0].isAfter(fin)) {
                if (fin != null) minutos += Duration.between(ini, fin).toMinutes();
                ini = t[0];
                fin = t[1];
            } else if (t[1].isAfter(fin)) {
                fin = t[1];
            }
        }
        if (fin != null) minutos += Duration.between(ini, fin).toMinutes();
        return minutos;
    }

    /** Minutos que una incidencia estuvo activa dentro del periodo. */
    static long minutosEnPeriodo(Incidencia i, LocalDateTime desde, LocalDateTime hasta) {
        LocalDateTime ini = i.getInicio().isBefore(desde) ? desde : i.getInicio();
        LocalDateTime fin = i.getFin() == null || i.getFin().isAfter(hasta) ? hasta : i.getFin();
        return ini.isBefore(fin) ? Duration.between(ini, fin).toMinutes() : 0;
    }

    /**
     * Retrasos actuales de los trenes de una línea (dato observado de la última descarga de Renfe).
     * Lo necesitamos para dar un indicador de tiempo de viaje mientras la incidencia sigue activa:
     * es el único momento en que la aplicación tiene retrasos, porque no guarda su histórico.
     */
    private RetrasoActual retrasoActual(String linea) {
        int trenes = 0;
        int retrasados = 0;
        long sumaSegundos = 0;
        for (String tripId : red.getViajesConRetraso()) {
            String lineaTren = lineaDeViajeMadrid(tripId);
            if (lineaTren == null || !lineaTren.equalsIgnoreCase(linea)) continue;
            int retraso = Math.max(0, red.getRetrasoViajeSegundos(tripId));
            trenes++;
            sumaSegundos += retraso;
            if (retraso >= RETRASO_SIGNIFICATIVO_SEGUNDOS) retrasados++;
        }
        double medio = trenes == 0 ? 0 : redondear(sumaSegundos / 60.0 / trenes);
        return new RetrasoActual(InformeImpactoIncidencias.OBSERVADO, trenes, retrasados, medio);
    }

    /**
     * Línea de Madrid de un tren a partir de su trip_id, o null si no es de Madrid o no se sabe.
     * Si el viaje está en los horarios GTFS (que solo cargan Madrid) se usa su línea. Si no, solo se
     * saca la línea del propio trip_id cuando empieza por el prefijo del núcleo de Madrid, para no
     * mezclar trenes de otros núcleos que el feed nacional llama igual (C3 de Valencia, etc.).
     */
    String lineaDeViajeMadrid(String tripId) {
        Viaje viaje = red.getViaje(tripId);
        if (viaje != null) {
            Linea l = red.getLinea(viaje.getRouteId());
            if (l != null && l.getShortName() != null && !l.getShortName().isBlank()) return l.getShortName().trim();
        }
        if (tripId == null || !tripId.startsWith(PREFIJO_VIAJES_MADRID)) return null;
        Matcher m = PATRON_LINEA.matcher(tripId);
        return m.find() ? ServicioIncidencias.nombreComercial(m.group(1)) : null;
    }

    /**
     * Estima qué estaciones de una línea se quedan sin alternativa: las que no tienen ninguna otra
     * línea sin incidencias en el periodo. Lo necesitamos para mostrar las zonas más perjudicadas
     * (criterio 3). Es una estimación sobre la red de horarios, no un dato observado.
     */
    private AccesibilidadEstimada accesibilidad(String linea, Set<String> lineasConIncidencias) {
        Set<String> sinAlternativa = new TreeSet<>();
        int conAlternativa = 0;
        for (Estacion e : red.getAllEstaciones()) {
            Set<Linea> lineasEstacion = red.getLineasEnEstacion(e.getId());
            boolean esDeLinea = lineasEstacion.stream().anyMatch(l -> linea.equalsIgnoreCase(nombre(l)));
            if (!esDeLinea) continue;
            boolean alternativa = lineasEstacion.stream()
                    .map(ServicioAnalisisIncidencias::nombre)
                    .anyMatch(n -> n != null && !lineasConIncidencias.contains(n));
            if (alternativa) conAlternativa++;
            else sinAlternativa.add(e.getNombre());
        }
        int total = conAlternativa + sinAlternativa.size();
        double porcentaje = total == 0 ? 0 : redondear(100.0 * sinAlternativa.size() / total);
        return new AccesibilidadEstimada(InformeImpactoIncidencias.ESTIMADO, total, conAlternativa,
                new ArrayList<>(sinAlternativa), porcentaje,
                "Una estación pierde su conexión si ninguna línea sin incidencias en el periodo pasa por ella.");
    }

    /** Nombre comercial de una línea sin espacios, o null si no tiene. */
    private static String nombre(Linea l) {
        return l.getShortName() == null || l.getShortName().isBlank() ? null : l.getShortName().trim();
    }

    /**
     * Comprueba que la línea existe y la devuelve como la llama la red ("c3" -> "C3").
     *
     * @throws ResponseStatusException 400 si no existe
     */
    private String normalizarLineaExistente(String linea) {
        String buscada = linea.trim();
        Optional<String> nombre = red.getAllLineas().stream().map(ServicioAnalisisIncidencias::nombre)
                .filter(n -> n != null && n.equalsIgnoreCase(buscada)).findFirst();
        return nombre.orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "La línea indicada no existe."));
    }

    /** Explica por qué no se compara con la referencia. */
    private static String motivoSinReferencia(LocalDateTime primerRegistro, LocalDateTime refDesde) {
        if (primerRegistro == null) return "No hay incidencias guardadas, así que no hay histórico con el que comparar.";
        return "El histórico de incidencias empieza el " + primerRegistro.format(FORMATO_FECHA)
                + ", después del inicio del periodo de referencia (" + refDesde.format(FORMATO_FECHA) + ").";
    }

    /** Limitaciones del análisis en texto (criterio 4); algunas dependen de la cobertura de los datos. */
    private static List<String> limitaciones(Cobertura c, LocalDateTime refDesde) {
        Set<String> textos = new LinkedHashSet<>();
        textos.add("Los indicadores observados salen de las incidencias que ha registrado la aplicación (avisos "
                + "de Renfe, detección propia por retrasos y declaraciones de viajeros). Mientras la aplicación "
                + "está apagada no se registra nada, así que un periodo sin incidencias puede ser un periodo sin datos.");
        textos.add("La aplicación no guarda el histórico de retrasos ni de tiempos de viaje: el retraso solo se "
                + "observa en el momento actual, así que no se comparan tiempos de viaje entre periodos.");
        textos.add("No hay datos de viajeros (orígenes y destinos, US-007), así que no se sabe cuántas personas "
                + "se vieron afectadas.");
        textos.add("La accesibilidad es una estimación: supone que una estación sin otra línea sin incidencias "
                + "pierde su conexión. No tiene en cuenta la gravedad, si la incidencia afecta solo a un tramo, "
                + "ni otros transportes (Metro, autobús).");
        textos.add("Las diferencias con el periodo de referencia describen cambios observados; no demuestran "
                + "que una incidencia concreta sea su causa.");
        if (!c.periodoCubierto()) {
            textos.add("El histórico de incidencias no cubre todo el periodo analizado: los indicadores pueden "
                    + "quedarse cortos.");
        }
        if (!c.referenciaCubierta()) {
            textos.add(motivoSinReferencia(c.primerRegistroIncidencias(), refDesde)
                    + " No se compara con la referencia.");
        }
        if (!c.horariosVigentesEnPeriodo()) {
            textos.add("Los horarios GTFS cargados (" + c.horariosValidosDesde() + " a " + c.horariosValidosHasta()
                    + ") no cubren todo el periodo: las estaciones y líneas de la estimación pueden no coincidir "
                    + "con la red de esas fechas.");
        }
        if (!c.tiempoRealDisponible()) {
            textos.add("La última descarga de retrasos de Renfe no está disponible: no se muestran retrasos actuales.");
        }
        return new ArrayList<>(textos);
    }

    /** Redondea a dos decimales para que el JSON sea legible. */
    private static double redondear(double valor) {
        return Math.round(valor * 100.0) / 100.0;
    }
}
