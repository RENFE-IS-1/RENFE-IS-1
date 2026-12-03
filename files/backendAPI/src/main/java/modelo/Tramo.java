package modelo;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;

public class Tramo {
    private Estacion origen;
    private Estacion destino;
    private Linea linea;
    private LocalTime horaSalida;
    private LocalTime horaLlegada;
    private double precio;
    // Fecha y hora completas, cuando se conocen (tramos con trenes reales). Pueden ser null.
    private LocalDateTime fechaHoraSalida;
    private LocalDateTime fechaHoraLlegada;
    // US-022: datos del tren del tramo. En los tramos a pie quedan vacíos.
    private String sentido;
    private boolean tiempoReal;
    private List<ParadaIntermedia> paradasIntermedias = List.of();

    public Tramo(Estacion origen, Estacion destino, Linea linea, LocalTime horaSalida, LocalTime horaLlegada, double precio) {
        this.origen = origen;
        this.destino = destino;
        this.linea = linea;
        this.horaSalida = horaSalida;
        this.horaLlegada = horaLlegada;
        this.precio = precio;
    }

    /** Tramo con fecha: necesario cuando el tren sale otro día distinto al de la consulta. */
    public Tramo(Estacion origen, Estacion destino, Linea linea, LocalDateTime salida, LocalDateTime llegada, double precio) {
        this(origen, destino, linea, salida.toLocalTime(), llegada.toLocalTime(), precio);
        this.fechaHoraSalida = salida;
        this.fechaHoraLlegada = llegada;
    }

    public Estacion getOrigen() { return origen; }
    public Estacion getDestino() { return destino; }
    public Linea getLinea() { return linea; }
    public LocalTime getHoraSalida() { return horaSalida; }
    public LocalTime getHoraLlegada() { return horaLlegada; }
    public double getPrecio() { return precio; }
    public LocalDateTime getFechaHoraSalida() { return fechaHoraSalida; }
    public LocalDateTime getFechaHoraLlegada() { return fechaHoraLlegada; }

    /** US-022: estación final del tren (hacia dónde va), o null si es un tramo a pie. */
    public String getSentido() { return sentido; }

    /** US-022: true si las horas del tramo vienen del tiempo real de Renfe y no solo del horario previsto. */
    public boolean isTiempoReal() { return tiempoReal; }

    /** US-022: estaciones en las que para el tren entre la subida y la bajada, en orden. */
    public List<ParadaIntermedia> getParadasIntermedias() { return paradasIntermedias; }

    /** US-022: true si el tramo se hace andando (transbordo a pie entre estaciones). */
    public boolean isTramoAPie() { return linea != null && "TRANS".equals(linea.getId()); }

    /**
     * US-022: guarda los datos del tren que hace el tramo. Lo usa el buscador de rutas al construir
     * cada tramo en tren, para que la web enseñe el sentido, si es tiempo real y las paradas.
     */
    public void setDatosTren(String sentido, boolean tiempoReal, List<ParadaIntermedia> paradasIntermedias) {
        this.sentido = sentido;
        this.tiempoReal = tiempoReal;
        this.paradasIntermedias = paradasIntermedias == null ? List.of() : List.copyOf(paradasIntermedias);
    }

    public long getDuracionMinutos() {
        if (horaLlegada.isBefore(horaSalida)) {
            return Duration.between(horaSalida, horaLlegada).plusDays(1).toMinutes();
        }
        return Duration.between(horaSalida, horaLlegada).toMinutes();
    }
}