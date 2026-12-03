package modelo;

import java.time.LocalTime;
import java.time.LocalDateTime;

public class LlegadaDTO {
    private String linea;
    private String destino;
    private LocalTime horaPlanificada;
    private LocalTime horaEstimada;
    private int retrasoMinutos;
    private EstadoTren estado;
    private boolean esTiempoReal;
    private LocalDateTime ultimaActualizacion;

    public LlegadaDTO() {}

    public LlegadaDTO(String linea, String destino, LocalTime horaPlanificada, LocalTime horaEstimada,
                      int retrasoMinutos, EstadoTren estado, boolean esTiempoReal, LocalDateTime ultimaActualizacion) {
        this.linea = linea;
        this.destino = destino;
        this.horaPlanificada = horaPlanificada;
        this.horaEstimada = horaEstimada;
        this.retrasoMinutos = retrasoMinutos;
        this.estado = estado;
        this.esTiempoReal = esTiempoReal;
        this.ultimaActualizacion = ultimaActualizacion;
    }

    /**
     * Convierte una llegada calculada por ConsultaLlegadas al formato de la API. La usan los
     * endpoints de llegadas y de detalle de estación (US-004 y US-025), para no repetir la conversión.
     * La hora de la llegada ya incluye el retraso, así que la planificada se obtiene restándolo.
     */
    public static LlegadaDTO desde(Llegada llegada) {
        int retraso = Math.max(0, llegada.retrasoMinutos());
        LocalTime horaEstimada = llegada.hora().toLocalTime();
        LocalTime horaPlanificada = horaEstimada.minusMinutes(retraso);
        EstadoTren estado = retraso > 0 ? EstadoTren.CON_RETRASO : EstadoTren.EN_HORA;
        String nombreLinea = llegada.linea() != null ? llegada.linea().getShortName() : "";
        String nombreDestino = llegada.destino() != null ? llegada.destino().getNombre() : "";
        return new LlegadaDTO(nombreLinea, nombreDestino, horaPlanificada, horaEstimada, retraso, estado,
                llegada.tiempoReal(), llegada.tiempoReal() ? llegada.ultimaActualizacion() : null);
    }

    public String getLinea() { return linea; }
    public void setLinea(String linea) { this.linea = linea; }

    public String getDestino() { return destino; }
    public void setDestino(String destino) { this.destino = destino; }

    public LocalTime getHoraPlanificada() { return horaPlanificada; }
    public void setHoraPlanificada(LocalTime horaPlanificada) { this.horaPlanificada = horaPlanificada; }

    public LocalTime getHoraEstimada() { return horaEstimada; }
    public void setHoraEstimada(LocalTime horaEstimada) { this.horaEstimada = horaEstimada; }

    public int getRetrasoMinutos() { return retrasoMinutos; }
    public void setRetrasoMinutos(int retrasoMinutos) { this.retrasoMinutos = retrasoMinutos; }

    public EstadoTren getEstado() { return estado; }
    public void setEstado(EstadoTren estado) { this.estado = estado; }

    public boolean isEsTiempoReal() { return esTiempoReal; }
    public void setEsTiempoReal(boolean esTiempoReal) { this.esTiempoReal = esTiempoReal; }

    public LocalDateTime getUltimaActualizacion() { return ultimaActualizacion; }
    public void setUltimaActualizacion(LocalDateTime ultimaActualizacion) { this.ultimaActualizacion = ultimaActualizacion; }
}
