package com.backendapi.servicio;

import com.backendapi.modelo.Incidencia;
import com.backendapi.modelo.RolUsuario;
import com.backendapi.modelo.Usuario;
import com.backendapi.repositorio.IncidenciaRepository;
import modelo.Estacion;
import modelo.Linea;
import modelo.ParadaHorario;
import modelo.Viaje;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import repositorio.RedTransporte;
import servicio.TarifasCercanias;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * US-029: Comparar indicadores entre dos periodos (EP-05).
 * Solo accesible para cuentas con rol ANALISTA.
 */
@Service
public class ServicioComparacionPeriodos {

    public enum IndicadorComparacion {
        MINUTOS_INCIDENCIA_POR_LINEA,
        TRENES_POR_HORA_POR_ZONA
    }

    public static final String AVISO_CAMBIO_HORARIOS = "Los horarios de Renfe cambiaron entre los dos periodos";
    public static final String NOTA_CAUSALIDAD = "La diferencia no indica por sí sola la causa";
    static final int MIN_DIAS_CON_DATOS_POR_DEFECTO = 1;
    private static final ZoneId MADRID = ZoneId.of("Europe/Madrid");
    private static final int SEGUNDOS_DIA = 24 * 3600;
    private static final List<String> ORDEN_ZONAS = List.of("0", "A", "B1", "B2", "B3", "C1", "C2", "V");

    public record ResumenPeriodo(
            LocalDate desde,
            LocalDate hasta,
            long diasTotales,
            long diasConDatos,
            boolean coberturaCompleta,
            String avisoCobertura
    ) {}

    public record FilaComparacion(
            String clave,
            String etiqueta,
            double valorPeriodo1,
            double valorPeriodo2,
            double diferenciaAbsoluta,
            Double diferenciaPorcentual
    ) {}

    public record InformeComparacionPeriodos(
            String indicador,
            String unidad,
            ResumenPeriodo periodo1,
            ResumenPeriodo periodo2,
            List<FilaComparacion> filas,
            boolean horariosCambiaron,
            String avisoHorarios,
            String notaCausalidad,
            List<String> avisosCobertura
    ) {}

    private final IncidenciaRepository incidenciaRepository;
    private final RedTransporte red;

    public ServicioComparacionPeriodos(IncidenciaRepository incidenciaRepository, RedTransporte red) {
        this.incidenciaRepository = incidenciaRepository;
        this.red = red;
    }

    @Transactional(readOnly = true)
    public InformeComparacionPeriodos comparar(Usuario usuario,
                                               IndicadorComparacion indicador,
                                               LocalDate p1Desde,
                                               LocalDate p1Hasta,
                                               LocalDate p2Desde,
                                               LocalDate p2Hasta,
                                               String filtroLinea,
                                               String filtroZona,
                                               Integer minDiasConDatos,
                                               LocalDateTime ahora) {
        if (usuario == null || usuario.getRol() != RolUsuario.ANALISTA) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Acceso denegado: solo las cuentas de analista pueden comparar periodos.");
        }
        if (indicador == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Debes elegir un indicador válido.");
        }
        validarRango(p1Desde, p1Hasta, "periodo 1");
        validarRango(p2Desde, p2Hasta, "periodo 2");

        int minimoDias = (minDiasConDatos == null || minDiasConDatos < 1)
                ? MIN_DIAS_CON_DATOS_POR_DEFECTO : minDiasConDatos;

        return red.leerHorarios(() -> switch (indicador) {
            case MINUTOS_INCIDENCIA_POR_LINEA -> compararMinutosIncidenciaPorLinea(
                    p1Desde, p1Hasta, p2Desde, p2Hasta, filtroLinea, minimoDias, ahora);
            case TRENES_POR_HORA_POR_ZONA -> compararTrenesPorHoraPorZona(
                    p1Desde, p1Hasta, p2Desde, p2Hasta, filtroZona, minimoDias);
        });
    }

    private InformeComparacionPeriodos compararMinutosIncidenciaPorLinea(
            LocalDate p1Desde, LocalDate p1Hasta,
            LocalDate p2Desde, LocalDate p2Hasta,
            String filtroLinea, int minimoDias, LocalDateTime ahora) {

        LocalDate inicioHistorico = incidenciaRepository.findFirstByOrderByInicioAsc()
                .map(i -> i.getInicio().toLocalDate())
                .orElse(null);

        ResumenPeriodo res1 = evaluarCoberturaIncidencias(p1Desde, p1Hasta, inicioHistorico, ahora.toLocalDate());
        ResumenPeriodo res2 = evaluarCoberturaIncidencias(p2Desde, p2Hasta, inicioHistorico, ahora.toLocalDate());
        validarMinimoDias(res1, res2, minimoDias);

        Map<String, Double> m1 = calcularMinutosPorLinea(p1Desde, p1Hasta, filtroLinea, ahora);
        Map<String, Double> m2 = calcularMinutosPorLinea(p2Desde, p2Hasta, filtroLinea, ahora);

        Set<String> lineas = new TreeSet<>();
        if (filtroLinea != null && !filtroLinea.isBlank()) {
            lineas.add(normalizarLinea(filtroLinea));
        } else {
            for (Linea l : red.getAllLineas()) {
                if (l.getShortName() != null && !l.getShortName().isBlank()) {
                    lineas.add(l.getShortName().trim());
                }
            }
            lineas.addAll(m1.keySet());
            lineas.addAll(m2.keySet());
        }

        List<FilaComparacion> filas = new ArrayList<>();
        for (String linea : lineas) {
            double v1 = redondear(m1.getOrDefault(linea, 0.0));
            double v2 = redondear(m2.getOrDefault(linea, 0.0));
            filas.add(crearFila(linea, "Línea " + linea, v1, v2));
        }

        boolean cambioHorarios = detectarCambioHorariosEntrePeriodos(p1Desde, p1Hasta, p2Desde, p2Hasta);
        List<String> avisos = recopilarAvisos(res1, res2);

        return new InformeComparacionPeriodos(
                IndicadorComparacion.MINUTOS_INCIDENCIA_POR_LINEA.name(),
                "minutos",
                res1,
                res2,
                filas,
                cambioHorarios,
                cambioHorarios ? AVISO_CAMBIO_HORARIOS : null,
                NOTA_CAUSALIDAD,
                avisos
        );
    }

    private LocalDate resolverFechaConsulta(LocalDate fecha) {
        LocalDate ini = red.getInicioValidez();
        LocalDate fin = red.getFinValidez();
        if (!red.hayCalendario() || ini == null || fin == null) {
            return fecha;
        }
        if (!fecha.isBefore(ini) && !fecha.isAfter(fin)) {
            return fecha;
        }
        LocalDate equivalente = ini.with(TemporalAdjusters.nextOrSame(fecha.getDayOfWeek()));
        return !equivalente.isAfter(fin) ? equivalente : fecha;
    }

    private InformeComparacionPeriodos compararTrenesPorHoraPorZona(
            LocalDate p1Desde, LocalDate p1Hasta,
            LocalDate p2Desde, LocalDate p2Hasta,
            String filtroZona, int minimoDias) {

        ResumenPeriodo res1 = evaluarCoberturaHorarios(p1Desde, p1Hasta);
        ResumenPeriodo res2 = evaluarCoberturaHorarios(p2Desde, p2Hasta);
        validarMinimoDias(res1, res2, minimoDias);

        Map<String, Double> z1 = calcularTrenesPorHoraPorZona(p1Desde, p1Hasta, filtroZona);
        Map<String, Double> z2 = calcularTrenesPorHoraPorZona(p2Desde, p2Hasta, filtroZona);

        Set<String> zonas = new LinkedHashSet<>();
        if (filtroZona != null && !filtroZona.isBlank()) {
            zonas.add(filtroZona.trim().toUpperCase());
        } else {
            for (String z : ORDEN_ZONAS) {
                if (z1.containsKey(z) || z2.containsKey(z)) zonas.add(z);
            }
        }

        List<FilaComparacion> filas = new ArrayList<>();
        for (String zona : zonas) {
            double v1 = redondear(z1.getOrDefault(zona, 0.0));
            double v2 = redondear(z2.getOrDefault(zona, 0.0));
            String etiqueta = "V".equals(zona) ? "Zona Verde (C-9)" : "Zona " + zona;
            filas.add(crearFila(zona, etiqueta, v1, v2));
        }

        boolean cambioHorarios = detectarCambioHorariosEntrePeriodos(p1Desde, p1Hasta, p2Desde, p2Hasta);
        List<String> avisos = recopilarAvisos(res1, res2);

        return new InformeComparacionPeriodos(
                IndicadorComparacion.TRENES_POR_HORA_POR_ZONA.name(),
                "trenes/hora",
                res1,
                res2,
                filas,
                cambioHorarios,
                cambioHorarios ? AVISO_CAMBIO_HORARIOS : null,
                NOTA_CAUSALIDAD,
                avisos
        );
    }

    private Map<String, Double> calcularMinutosPorLinea(LocalDate desde, LocalDate hasta,
                                                        String filtroLinea, LocalDateTime ahora) {
        LocalDateTime ini = desde.atStartOfDay();
        LocalDateTime fin = hasta.plusDays(1).atStartOfDay();
        LocalDateTime limiteEfectivo = fin.isAfter(ahora) ? ahora : fin;
        if (!limiteEfectivo.isAfter(ini)) return Map.of();

        String lineaBuscada = (filtroLinea != null && !filtroLinea.isBlank()) ? normalizarLinea(filtroLinea) : null;
        List<Incidencia> lista = incidenciaRepository.buscarSolapadasConPeriodo(ini, limiteEfectivo);

        Map<String, Double> minutosPorLinea = new HashMap<>();
        for (Incidencia inc : lista) {
            if (lineaBuscada != null && !lineaBuscada.equalsIgnoreCase(inc.getLinea())) continue;
            LocalDateTime incIni = inc.getInicio().isBefore(ini) ? ini : inc.getInicio();
            LocalDateTime incFinRaw = inc.getFin() != null ? inc.getFin() : ahora;
            LocalDateTime incFin = incFinRaw.isAfter(limiteEfectivo) ? limiteEfectivo : incFinRaw;
            if (incFin.isAfter(incIni)) {
                double minutos = Duration.between(incIni, incFin).toSeconds() / 60.0;
                minutosPorLinea.merge(inc.getLinea(), minutos, Double::sum);
            }
        }
        return minutosPorLinea;
    }

    private Map<String, Double> calcularTrenesPorHoraPorZona(LocalDate desde, LocalDate hasta, String filtroZona) {
        TarifasCercanias tarifas = TarifasCercanias.porDefecto();
        Map<String, List<Estacion>> estacionesPorZona = new HashMap<>();
        for (Estacion est : red.getAllEstaciones()) {
            if (!est.isActiva()) continue;
            String zona = tarifas.zonaDe(est.getId());
            if (zona == null) continue;
            if (filtroZona != null && !filtroZona.isBlank() && !zona.equalsIgnoreCase(filtroZona.trim())) continue;
            estacionesPorZona.computeIfAbsent(zona, k -> new ArrayList<>()).add(est);
        }

        long totalDias = ChronoUnit.DAYS.between(desde, hasta) + 1;
        double totalHoras = totalDias * 24.0;
        Map<String, Double> resultado = new LinkedHashMap<>();

        for (Map.Entry<String, List<Estacion>> entry : estacionesPorZona.entrySet()) {
            String zona = entry.getKey();
            List<Estacion> estaciones = entry.getValue();
            long totalTrenesZona = 0;

            for (LocalDate dia = desde; !dia.isAfter(hasta); dia = dia.plusDays(1)) {
                LocalDate fechaActual = resolverFechaConsulta(dia);
                LocalDate fechaAnterior = resolverFechaConsulta(dia.minusDays(1));

                Set<String> viajesDia = new HashSet<>();
                for (Estacion est : estaciones) {
                    for (ParadaHorario p : red.getHorariosEstacion(est.getId())) {
                        Viaje v = red.getViaje(p.getTripId());
                        if (v == null) continue;
                        int seg = p.getDepartureTime();
                        if ((seg >= 0 && seg < SEGUNDOS_DIA && red.isServicioActivo(v.getServiceId(), fechaActual))
                                || (seg >= SEGUNDOS_DIA && red.isServicioActivo(v.getServiceId(), fechaAnterior))) {
                            viajesDia.add(v.getId());
                        }
                    }
                }
                totalTrenesZona += viajesDia.size();
            }
            resultado.put(zona, totalTrenesZona / totalHoras);
        }
        return resultado;
    }

    private ResumenPeriodo evaluarCoberturaIncidencias(LocalDate desde, LocalDate hasta,
                                                       LocalDate inicioHistorico, LocalDate hoy) {
        long diasTotales = ChronoUnit.DAYS.between(desde, hasta) + 1;
        if (inicioHistorico == null || hasta.isBefore(inicioHistorico) || desde.isAfter(hoy)) {
            return new ResumenPeriodo(desde, hasta, diasTotales, 0, false,
                    "Sin datos de incidencias registrados en el periodo " + desde + " a " + hasta + ".");
        }
        LocalDate inicioCubierto = desde.isBefore(inicioHistorico) ? inicioHistorico : desde;
        LocalDate finCubierto = hasta.isAfter(hoy) ? hoy : hasta;
        long diasConDatos = Math.max(0, ChronoUnit.DAYS.between(inicioCubierto, finCubierto) + 1);
        boolean completa = diasConDatos == diasTotales;
        String aviso = completa ? null
                : "El periodo " + desde + " a " + hasta + " solo dispone de datos en "
                  + diasConDatos + " de " + diasTotales + " días (histórico desde " + inicioHistorico + ").";
        return new ResumenPeriodo(desde, hasta, diasTotales, diasConDatos, completa, aviso);
    }

    private ResumenPeriodo evaluarCoberturaHorarios(LocalDate desde, LocalDate hasta) {
        long diasTotales = ChronoUnit.DAYS.between(desde, hasta) + 1;
        LocalDate ini = red.getInicioValidez();
        LocalDate fin = red.getFinValidez();
        if (!red.hayCalendario() || ini == null || fin == null) {
            return new ResumenPeriodo(desde, hasta, diasTotales, 0, false,
                    "No hay calendario GTFS vigente cargado para el periodo " + desde + " a " + hasta + ".");
        }
        LocalDate inicioCubierto = desde.isBefore(ini) ? ini : desde;
        LocalDate finCubierto = hasta.isAfter(fin) ? fin : hasta;
        long diasReales = finCubierto.isBefore(inicioCubierto)
                ? 0 : ChronoUnit.DAYS.between(inicioCubierto, finCubierto) + 1;

        if (diasReales == diasTotales) {
            return new ResumenPeriodo(desde, hasta, diasTotales, diasTotales, true, null);
        }

        String aviso = "Los horarios oficiales cargados cubren " + diasReales + " de " + diasTotales
                + " días del periodo " + desde + " a " + hasta + " (vigencia GTFS: " + ini + " a " + fin
                + "). Se proyecta la oferta teórica según el día de la semana.";
        return new ResumenPeriodo(desde, hasta, diasTotales, diasTotales, false, aviso);
    }

    /**
     * US-029, criterio 4: indica si los horarios de Renfe cambiaron dentro del tramo que cubren los dos
     * periodos (desde el primer día del más antiguo hasta el último del más reciente). Se toman como
     * fechas de cambio el primer día de validez de los horarios cargados y el día en que se
     * descargaron. Antes se avisaba siempre que la app hubiera instalado horarios nuevos alguna vez,
     * aunque el cambio fuera anterior a los dos periodos.
     * Limitación: la app solo conoce los horarios cargados ahora, no el historial de versiones, así
     * que un cambio anterior a la versión actual no se puede detectar.
     */
    boolean detectarCambioHorariosEntrePeriodos(LocalDate p1Desde, LocalDate p1Hasta,
                                                LocalDate p2Desde, LocalDate p2Hasta) {
        LocalDate inicioGlobal = p1Desde.isBefore(p2Desde) ? p1Desde : p2Desde;
        LocalDate finGlobal = p1Hasta.isAfter(p2Hasta) ? p1Hasta : p2Hasta;
        List<LocalDate> fechasDeCambio = new ArrayList<>();
        if (red.hayCalendario() && red.getInicioValidez() != null) {
            fechasDeCambio.add(red.getInicioValidez());
        }
        Instant fechaDatos = red.getFechaDatos();
        if (fechaDatos != null) {
            fechasDeCambio.add(LocalDateTime.ofInstant(fechaDatos, MADRID).toLocalDate());
        }
        // El cambio cuenta si ocurre después del primer día del tramo y no más tarde que el último:
        // así una parte de los días usa unos horarios y otra parte, otros.
        return fechasDeCambio.stream()
                .anyMatch(f -> f.isAfter(inicioGlobal) && !f.isAfter(finGlobal));
    }

    private static FilaComparacion crearFila(String clave, String etiqueta, double v1, double v2) {
        double diff = redondear(v2 - v1);
        Double pct = (v1 == 0.0) ? null : redondear(((v2 - v1) / v1) * 100.0);
        return new FilaComparacion(clave, etiqueta, v1, v2, diff, pct);
    }

    private static void validarRango(LocalDate desde, LocalDate hasta, String nombre) {
        if (desde == null || hasta == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Faltan las fechas de inicio o fin del " + nombre + ".");
        }
        if (hasta.isBefore(desde)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "La fecha de fin del " + nombre + " no puede ser anterior a la de inicio.");
        }
    }

    private static void validarMinimoDias(ResumenPeriodo r1, ResumenPeriodo r2, int minimoDias) {
        if (r1.diasConDatos() < minimoDias || r2.diasConDatos() < minimoDias) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Datos insuficientes para comparar: se exigen al menos " + minimoDias
                            + " día(s) con datos en cada periodo (periodo 1: " + r1.diasConDatos()
                            + ", periodo 2: " + r2.diasConDatos() + ").");
        }
    }

    private static List<String> recopilarAvisos(ResumenPeriodo r1, ResumenPeriodo r2) {
        List<String> avisos = new ArrayList<>();
        if (r1.avisoCobertura() != null) avisos.add(r1.avisoCobertura());
        if (r2.avisoCobertura() != null) avisos.add(r2.avisoCobertura());
        return avisos;
    }

    private String normalizarLinea(String linea) {
        String buscada = linea.trim();
        for (Linea l : red.getAllLineas()) {
            if (l.getShortName() != null && l.getShortName().trim().equalsIgnoreCase(buscada)) {
                return l.getShortName().trim();
            }
        }
        return buscada.toUpperCase();
    }

    private static double redondear(double v) {
        return Math.round(v * 100.0) / 100.0;
    }
}