package modelo;

/**
 * US-027: resultado de comparar una ruta con el título de transporte guardado por el viajero.
 * Solo {@link #CUBIERTA} significa que la ruta está cubierta; el resto nunca se muestra como cubierta
 * (criterio 8).
 */
public enum CoberturaTitulo {
    /** El título cubre todo el viaje. */
    CUBIERTA,
    /** El viaje sale de la zona del abono o no coincide con el trayecto del título (criterio 5). */
    NO_CUBIERTA,
    /** El título ha caducado en la fecha del viaje. */
    CADUCADO,
    /** No se puede comprobar: abono sin zona, Bonotren o ida y vuelta sin trayecto, o ruta sin precio. */
    NO_COMPROBABLE
}
