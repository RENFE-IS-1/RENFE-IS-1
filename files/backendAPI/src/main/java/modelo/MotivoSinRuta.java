package modelo;

/**
 * US-022, criterio 7: por qué no se ha encontrado ninguna ruta entre dos estaciones, para que la web
 * se lo explique al viajero y le proponga qué hacer (cambiar la hora, la fecha o las estaciones).
 */
public enum MotivoSinRuta {

    /** Origen y destino son la misma estación. */
    MISMA_ESTACION("El origen y el destino son la misma estación."),

    /** Ninguna combinación de líneas y transbordos une las dos estaciones, sea el día que sea. */
    SIN_CONEXION("No hay ninguna combinación de trenes de Cercanías que una estas dos estaciones."),

    /** Los horarios cargados no tienen ningún tren en la fecha pedida. */
    HORARIOS_NO_VIGENTES("Los horarios cargados no cubren esa fecha, así que no se pueden calcular rutas."),

    /** Las estaciones están conectadas, pero las líneas necesarias no circulan ese día. */
    SIN_SERVICIO_ESE_DIA("Las líneas que unen estas estaciones no circulan ese día."),

    /** Hay servicio ese día, pero no a la hora pedida (por ejemplo, de madrugada). */
    SIN_TRENES_A_ESA_HORA("No hay trenes que hagan este trayecto a la hora indicada.");

    private final String mensaje;

    /** Guarda el texto que se enseña al viajero. */
    MotivoSinRuta(String mensaje) {
        this.mensaje = mensaje;
    }

    /** Texto para el viajero. */
    public String getMensaje() { return mensaje; }
}
