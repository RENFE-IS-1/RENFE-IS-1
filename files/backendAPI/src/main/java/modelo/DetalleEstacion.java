package modelo;

import java.time.LocalDateTime;
import java.util.List;

/**
 * US-025: todo lo que enseña el detalle de una estación en una sola respuesta.
 *
 * @param id                           código de la estación (stop_id)
 * @param nombre                       nombre de la estación
 * @param latitud                      ubicación (criterio 1)
 * @param longitud                     ubicación (criterio 1)
 * @param lineas                       líneas que paran en ella, ordenadas (criterio 1)
 * @param llegadas                     próximas llegadas, por hora (criterios 2 y 3)
 * @param consultadoEn                 hora del servidor a la que se calcularon las llegadas (criterio 4)
 * @param tiempoRealActivo             si la última descarga del tiempo real de Renfe salió bien
 * @param ultimaActualizacionTiempoReal hora de la última descarga correcta del tiempo real, o null (criterio 4)
 * @param motivoSinLlegadas            por qué no hay llegadas, o null si las hay (criterio 7)
 * @param causaSinLlegadas             SIN_SERVICIO o SIN_DATOS, o null si hay llegadas
 * @param mensajeSinLlegadas           explicación para el viajero, o null si hay llegadas
 */
public record DetalleEstacion(
        String id,
        String nombre,
        double latitud,
        double longitud,
        List<String> lineas,
        List<LlegadaDTO> llegadas,
        LocalDateTime consultadoEn,
        boolean tiempoRealActivo,
        LocalDateTime ultimaActualizacionTiempoReal,
        MotivoSinLlegadas motivoSinLlegadas,
        MotivoSinLlegadas.Causa causaSinLlegadas,
        String mensajeSinLlegadas) {
}
