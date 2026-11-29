package com.backendapi.modelo;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * Resultado del análisis de zonas mal comunicadas (US-008), tal y como se devuelve en el JSON.
 *
 * Todos los indicadores salen de los horarios programados (GTFS) y de supuestos explícitos
 * (velocidad a pie, rodeo), no de viajes reales; por eso se documentan junto a los resultados
 * (criterio 6) y se presentan como un análisis con criterios explícitos, no como una clasificación
 * universal de las zonas (criterio 7).
 *
 * @param fechaSolicitada        día pedido por el analista (o hoy)
 * @param fechaUsada             día cuyos horarios se han usado; distinto si el pedido no está en el GTFS
 * @param destino                estación de destino de interés, o null si no se pidió
 * @param franjas                franjas horarias comparadas
 * @param zonas                  resultado de cada zona, en el orden pedido
 * @param comparacionPorFranja   para cada franja, las zonas de peor a mejor según trenes por hora (criterio 5)
 * @param zonasBajaAccesibilidad zonas que cumplen algún criterio de baja accesibilidad en alguna franja (criterio 4)
 * @param umbrales               umbrales usados para decidir la baja accesibilidad
 * @param indicadores            qué mide cada indicador (criterio 6)
 * @param supuestos              supuestos del cálculo (criterio 6)
 * @param limitaciones           limitaciones de los datos y del método
 */
public record InformeAccesibilidadZonas(
        LocalDate fechaSolicitada,
        LocalDate fechaUsada,
        String destino,
        List<Franja> franjas,
        List<ResultadoZona> zonas,
        Map<String, List<String>> comparacionPorFranja,
        List<String> zonasBajaAccesibilidad,
        Umbrales umbrales,
        Map<String, String> indicadores,
        List<String> supuestos,
        List<String> limitaciones) {

    /** Franja horaria del día, p. ej. 07:00-09:00; "nombre" es el texto que la identifica. */
    public record Franja(String nombre, String desde, String hasta) {}

    /**
     * Umbrales de baja accesibilidad. Una zona tiene baja accesibilidad en una franja si incumple
     * alguno: acceso a pie más largo que el máximo, menos trenes por hora que el mínimo o, si se pidió
     * destino, un tiempo hasta él mayor que el máximo.
     */
    public record Umbrales(int tiempoAccesoMaxMinutos, double trenesPorHoraMin, int tiempoDestinoMaxMinutos) {}

    /**
     * Resultado de una zona.
     *
     * @param acceso                       indicadores que no dependen de la hora (estaciones y acceso a pie)
     * @param porFranja                    indicadores de cada franja
     * @param bajaAccesibilidadEnAlgunaFranja si incumple algún umbral en al menos una franja
     */
    public record ResultadoZona(String nombre, double latitud, double longitud, double radioKm,
                                AccesoZona acceso, List<IndicadoresFranja> porFranja,
                                boolean bajaAccesibilidadEnAlgunaFranja) {}

    /**
     * Acceso a la red desde el centro de la zona.
     *
     * @param estacionesEnZona       estaciones dentro del radio
     * @param lineasEnZona           líneas que paran en esas estaciones según los horarios
     * @param estacionMasCercana     estación más cercana al centro (aunque esté fuera del radio)
     * @param distanciaKm            distancia en línea recta a esa estación
     * @param tiempoAccesoMinutos    tiempo estimado a pie hasta esa estación
     */
    public record AccesoZona(List<String> estacionesEnZona, List<String> lineasEnZona, String estacionMasCercana,
                             Double distanciaKm, Integer tiempoAccesoMinutos) {}

    /**
     * Indicadores de una zona en una franja.
     *
     * @param trenesPorHora              trenes distintos por hora que paran en alguna estación de la zona
     * @param mejorEstacion              estación de la zona con más trenes en la franja
     * @param trenesPorHoraMejorEstacion trenes por hora en esa estación
     * @param intervaloMedioMinutos      minutos entre trenes en la mejor estación (null si no pasa ninguno)
     * @param lineasConServicio          líneas con al menos un tren en la franja
     * @param tiempoHastaDestinoMinutos  minutos desde el centro de la zona hasta el destino saliendo al
     *                                   inicio de la franja (a pie + espera + tren); null si no se pidió
     *                                   destino o no hay ruta
     * @param bajaAccesibilidad          si incumple algún umbral en esta franja
     * @param motivos                    umbrales incumplidos, explicados
     */
    public record IndicadoresFranja(String franja, double trenesPorHora, String mejorEstacion,
                                    double trenesPorHoraMejorEstacion, Double intervaloMedioMinutos,
                                    List<String> lineasConServicio, Integer tiempoHastaDestinoMinutos,
                                    boolean bajaAccesibilidad, List<String> motivos) {}
}
