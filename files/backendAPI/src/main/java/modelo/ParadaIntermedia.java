package modelo;

import java.time.LocalDateTime;

/**
 * US-022: estación en la que para el tren entre la subida y la bajada de un tramo, con la hora a la
 * que pasa (con retraso de Renfe si lo hay). Se enseña al desplegar el detalle del tramo.
 *
 * @param id     código de la estación (stop_id)
 * @param nombre nombre de la estación
 * @param hora   hora de paso por la estación
 */
public record ParadaIntermedia(String id, String nombre, LocalDateTime hora) {
}
