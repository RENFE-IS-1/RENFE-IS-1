package modelo;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;

public class Ruta {
    private List<Tramo> tramos;

    // US-034: precio del billete sencillo por zonas para todo el viaje. null si no se conoce la
    // zona de alguna estación (entonces no se muestra precio en vez de inventarlo).
    private Double precio;
    private int zonas;
    private boolean zonaVerde;

    public Ruta() {
        this.tramos = new ArrayList<>();
    }

    public void agregarTramo(Tramo tramo) {
        this.tramos.add(tramo);
    }

    public List<Tramo> getTramos() { return tramos; }

    /**
     * Precio del billete para toda la ruta. Es uno solo aunque haya transbordos, porque Renfe cobra
     * por zonas y no por tramos. Devuelve 0 si no se conoce (ver {@link #isPrecioDisponible()}).
     */
    public double getPrecioTotal() {
        return precio == null ? 0 : precio;
    }

    /** Si se ha podido calcular el precio (todas las estaciones tienen zona conocida). */
    public boolean isPrecioDisponible() { return precio != null; }

    /** Número de zonas tarifarias distintas por las que pasa el viaje (sin contar la Zona Verde). */
    public int getZonas() { return zonas; }

    /** Si el viaje usa la C9, que tiene billete propio de Zona Verde. */
    public boolean isZonaVerde() { return zonaVerde; }

    /** Guarda el precio calculado por zonas; lo usa el buscador de rutas. */
    public void setTarifa(double precio, int zonas, boolean zonaVerde) {
        this.precio = precio;
        this.zonas = zonas;
        this.zonaVerde = zonaVerde;
    }

    /** Fecha y hora de salida del primer tramo (null si los tramos no llevan fecha). */
    public LocalDateTime getFechaHoraSalida() {
        return tramos.isEmpty() ? null : tramos.get(0).getFechaHoraSalida();
    }

    /** Fecha y hora de llegada del último tramo (null si los tramos no llevan fecha). */
    public LocalDateTime getFechaHoraLlegada() {
        return tramos.isEmpty() ? null : tramos.get(tramos.size() - 1).getFechaHoraLlegada();
    }

    public long getTiempoTotalMinutos() {
        if (tramos.isEmpty()) return 0;
        if (getFechaHoraSalida() != null && getFechaHoraLlegada() != null) {
            return Duration.between(getFechaHoraSalida(), getFechaHoraLlegada()).toMinutes();
        }
        LocalTime salidaRuta = tramos.get(0).getHoraSalida();
        LocalTime llegadaRuta = tramos.get(tramos.size() - 1).getHoraLlegada();

        if (llegadaRuta.isBefore(salidaRuta)) {
            return Duration.between(salidaRuta, llegadaRuta).plusDays(1).toMinutes();
        }
        return Duration.between(salidaRuta, llegadaRuta).toMinutes();
    }

    /** Cambios de tren: los tramos a pie (línea "TRANS") no cuentan como tren. */
    public int getNumeroTransbordos() {
        long trenes = tramos.stream().filter(t -> !"TRANS".equals(t.getLinea().getId())).count();
        return (int) Math.max(0, trenes - 1);
    }

    @Override
    public String toString() {
        return String.format("Ruta [Duración: %d min | Precio: %.2f€ | Transbordos: %d]",
                getTiempoTotalMinutos(), getPrecioTotal(), getNumeroTransbordos());
    }
}