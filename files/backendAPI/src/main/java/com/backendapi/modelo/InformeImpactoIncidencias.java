package com.backendapi.modelo;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * Resultado del análisis de impacto de las incidencias (US-030), tal y como se devuelve en el JSON.
 *
 * Cada bloque de resultados lleva un campo "tipoResultado" que vale OBSERVADO (sale de datos
 * registrados: incidencias guardadas o retrasos descargados de Renfe) o ESTIMADO (sale de un
 * cálculo sobre la red de horarios, con supuestos). Así se cumple el criterio 4 de US-030.
 *
 * @param periodo                  periodo analizado
 * @param periodoReferencia        periodo con el que se compara (ver ServicioAnalisisIncidencias)
 * @param lineaSeleccionada        línea pedida por el analista, o null si no se filtró por línea
 * @param incidenciasSeleccionadas ids pedidos por el analista, vacío si no se eligieron incidencias
 * @param incidencias              incidencias del periodo que entran en el análisis
 * @param lineasAfectadas          impacto por línea, de la más perjudicada a la menos
 * @param cobertura                qué datos se han usado y hasta dónde llegan (criterio 3)
 * @param limitaciones             limitaciones del análisis explicadas en texto (criterio 4)
 */
public record InformeImpactoIncidencias(
        Periodo periodo,
        Periodo periodoReferencia,
        String lineaSeleccionada,
        List<Long> incidenciasSeleccionadas,
        List<IncidenciaAnalizada> incidencias,
        List<ImpactoLinea> lineasAfectadas,
        Cobertura cobertura,
        List<String> limitaciones) {

    /** Valor de "tipoResultado" para resultados que salen de datos registrados. */
    public static final String OBSERVADO = "OBSERVADO";

    /** Valor de "tipoResultado" para resultados calculados con un modelo y sus supuestos. */
    public static final String ESTIMADO = "ESTIMADO";

    /**
     * Un periodo [desde, hasta). "minutosObservables" son los minutos que ya han pasado (si el
     * periodo llega al futuro, solo cuenta hasta ahora); sobre ellos se calculan los porcentajes.
     */
    public record Periodo(LocalDateTime desde, LocalDateTime hasta, long minutosObservables) {}

    /** Una incidencia del periodo y los minutos que estuvo activa dentro de él. */
    public record IncidenciaAnalizada(Long id, String linea, String tipo, OrigenIncidencia origen,
                                      LocalDateTime inicio, LocalDateTime fin, boolean activa,
                                      long minutosEnPeriodo, int numeroDeclarantes) {}

    /**
     * Impacto en una línea.
     *
     * @param observado             indicadores del periodo analizado
     * @param referencia            los mismos indicadores en el periodo de referencia, o null si los
     *                              datos no lo cubren
     * @param comparacionDisponible si se ha podido comparar con la referencia
     * @param motivoSinComparacion  por qué no se ha podido comparar, o null
     * @param diferencia            observado menos referencia, o null si no hay comparación
     * @param retrasoActual         retrasos en tiempo real de la línea, solo si el periodo llega a
     *                              ahora y la línea tiene una incidencia activa; si no, null
     * @param accesibilidad         estaciones que se quedan sin alternativa (estimación)
     */
    public record ImpactoLinea(String linea, IndicadoresIncidencias observado, IndicadoresIncidencias referencia,
                               boolean comparacionDisponible, String motivoSinComparacion,
                               Diferencia diferencia, RetrasoActual retrasoActual,
                               AccesibilidadEstimada accesibilidad) {}

    /**
     * Indicadores observados de una línea en un periodo. Son siempre los mismos y en las mismas
     * unidades para el periodo analizado y el de referencia, para poder compararlos.
     *
     * @param minutosConIncidencia     minutos con al menos una incidencia activa (sin contar dos
     *                                 veces los minutos en que coinciden varias)
     * @param porcentajeTiempoAfectado minutosConIncidencia sobre los minutos observables del periodo
     * @param declaracionesViajeros    viajeros que declararon incidencias en la línea
     */
    public record IndicadoresIncidencias(String tipoResultado, int numeroIncidencias, long minutosConIncidencia,
                                         double porcentajeTiempoAfectado, int declaracionesViajeros,
                                         Map<OrigenIncidencia, Integer> incidenciasPorOrigen) {}

    /** Diferencia entre el periodo analizado y el de referencia (positivo = peor en el analizado). */
    public record Diferencia(int numeroIncidencias, long minutosConIncidencia, double puntosPorcentaje) {}

    /** Retrasos de los trenes de la línea en la última descarga de Renfe (dato observado, solo del momento actual). */
    public record RetrasoActual(String tipoResultado, int trenesConDatos, int trenesConRetrasoDe10MinutosOMas,
                                double retrasoMedioMinutos) {}

    /**
     * Estimación de la accesibilidad perdida: estaciones de la línea y cuáles no tienen otra línea
     * sin incidencias que pase por ellas.
     */
    public record AccesibilidadEstimada(String tipoResultado, int estacionesDeLinea, int estacionesConAlternativa,
                                        List<String> estacionesSinAlternativa, double porcentajeSinAlternativa,
                                        String supuesto) {}

    /**
     * Cobertura de los datos usados (criterio 3).
     *
     * @param primerRegistroIncidencias inicio de la incidencia más antigua detectada por la aplicación o
     *                                  declarada por un viajero (desde cuándo hay histórico), o null
     * @param periodoCubierto           si el histórico empieza antes del periodo analizado
     * @param referenciaCubierta        si el histórico empieza antes del periodo de referencia
     * @param incidenciasEnPeriodo      incidencias usadas del periodo analizado
     * @param incidenciasEnReferencia   incidencias usadas del periodo de referencia
     * @param horariosValidosDesde      primer día de los horarios GTFS cargados
     * @param horariosValidosHasta      último día de los horarios GTFS cargados
     * @param horariosVigentesEnPeriodo si los horarios cubren todo el periodo analizado
     * @param tiempoRealDisponible      si la última descarga de retrasos de Renfe funcionó
     */
    public record Cobertura(LocalDateTime primerRegistroIncidencias, boolean periodoCubierto,
                            boolean referenciaCubierta, int incidenciasEnPeriodo, int incidenciasEnReferencia,
                            LocalDate horariosValidosDesde, LocalDate horariosValidosHasta,
                            boolean horariosVigentesEnPeriodo, boolean tiempoRealDisponible) {}
}
