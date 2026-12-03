package modelo;

/**
 * US-025, criterio 7: por qué una estación no tiene próximas llegadas, para explicárselo al viajero.
 * Cada motivo dice si la causa es que no hay servicio o que faltan datos; los fallos técnicos no
 * llegan aquí, porque el servidor responde con un error y la web lo explica por su cuenta.
 */
public enum MotivoSinLlegadas {

    /** Los horarios cargados no cubren la fecha consultada: no se puede saber qué trenes hay. */
    HORARIOS_NO_VIGENTES(Causa.SIN_DATOS,
            "Los horarios cargados no cubren la fecha de hoy, así que no se pueden calcular las llegadas."),

    /** La estación existe, pero los horarios cargados no tienen ningún tren que pare en ella. */
    ESTACION_SIN_HORARIOS(Causa.SIN_DATOS,
            "Los horarios cargados no tienen trenes que paren en esta estación."),

    /** Se ha filtrado por una línea que no para en esta estación. */
    LINEA_NO_PASA(Causa.SIN_SERVICIO,
            "La línea indicada no para en esta estación."),

    /** Hay horarios de la estación, pero no quedan trenes en las próximas horas (p. ej. de madrugada). */
    SIN_TRENES_PROXIMOS(Causa.SIN_SERVICIO,
            "No hay más trenes programados en esta estación en las próximas horas.");

    /** Tipo de causa, para que la web elija cómo presentarla. */
    public enum Causa { SIN_SERVICIO, SIN_DATOS }

    private final Causa causa;
    private final String mensaje;

    /** Guarda la causa y el texto que se enseña al viajero. */
    MotivoSinLlegadas(Causa causa, String mensaje) {
        this.causa = causa;
        this.mensaje = mensaje;
    }

    /** Si el motivo es que no hay servicio o que faltan datos. */
    public Causa getCausa() { return causa; }

    /** Texto para el viajero. */
    public String getMensaje() { return mensaje; }
}
