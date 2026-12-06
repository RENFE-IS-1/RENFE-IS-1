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
    private LocalDateTime ultimaActualizacionTiempoReal;
    private String tituloTransporte;
    private String soporteTarjeta;
    private String ambitoZonal;
    private String coronaAbonoRequerida;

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
    public void setTarifa(double precio, int zonas, boolean zonaVerde,
            String tituloTransporte, String soporteTarjeta,
            String ambitoZonal, String coronaAbonoRequerida) {
    		setTarifa(precio, zonas, zonaVerde);
    		this.tituloTransporte = tituloTransporte;
    		this.soporteTarjeta = soporteTarjeta;
    		this.ambitoZonal = ambitoZonal;
    		this.coronaAbonoRequerida = coronaAbonoRequerida;
    }
    
    // US-027: resultado de comparar la ruta con el título guardado del viajero. null si no hay título
    // que comprobar (Billete Sencillo o sin sesión).
    private CoberturaTitulo coberturaTitulo;
    private String motivoCobertura;
    private Integer tramoFueraDeCobertura;

    /**
     * US-027: guarda si el título del viajero cubre la ruta, el precio que pagaría con él (el del
     * billete sencillo si no la cubre) y, si lo hay, el índice del primer tramo que queda fuera.
     */
    public void aplicarTitulo(TipoTituloTransporte titulo, CoberturaTitulo cobertura, Double precio,
                              String motivo, Integer tramoFuera) {
        this.tituloTransporte = titulo.getNombre();
        this.soporteTarjeta = titulo.getTarjetaSoporte();
        this.coberturaTitulo = cobertura;
        this.precio = precio;
        this.motivoCobertura = motivo;
        this.tramoFueraDeCobertura = tramoFuera;
    }

    // US-002, criterio 1: ventajas de la ruta frente a las demás alternativas («Más rápida»...).
    private List<String> ventajas = new ArrayList<>();

    public List<String> getVentajas() { return ventajas; }
    public void setVentajas(List<String> ventajas) { this.ventajas = ventajas; }

    public CoberturaTitulo getCoberturaTitulo() { return coberturaTitulo; }
    /** Explicación para el viajero de por qué la ruta está o no cubierta. */
    public String getMotivoCobertura() { return motivoCobertura; }
    /** Índice (en {@link #getTramos()}) del primer tramo que sale de lo que cubre el título, o null. */
    public Integer getTramoFueraDeCobertura() { return tramoFueraDeCobertura; }

    public String getTituloTransporte() { return tituloTransporte; }
    public String getSoporteTarjeta() { return soporteTarjeta; }
    public String getAmbitoZonal() { return ambitoZonal; }
    public String getCoronaAbonoRequerida() { return coronaAbonoRequerida; }
    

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

    /** US-022: minutos que se andan en toda la ruta (suma de los tramos a pie), para compararla con otras. */
    public long getMinutosAPie() {
        return tramos.stream().filter(Tramo::isTramoAPie).mapToLong(Tramo::getDuracionMinutos).sum();
    }

    /** US-022: true si alguna hora de la ruta viene del tiempo real de Renfe. */
    public boolean isTiempoReal() {
        return tramos.stream().anyMatch(Tramo::isTiempoReal);
    }

    /** US-022: hora (de Madrid) del último dato de tiempo real usado, o null si la ruta es solo horario previsto. */
    public LocalDateTime getUltimaActualizacionTiempoReal() { return ultimaActualizacionTiempoReal; }

    /**
     * US-022: guarda de cuándo es el dato de tiempo real. Lo pone el controlador, que sabe la hora
     * de la última descarga de Renfe; solo se guarda si la ruta usa tiempo real.
     */
    public void setUltimaActualizacionTiempoReal(LocalDateTime hora) {
        this.ultimaActualizacionTiempoReal = isTiempoReal() ? hora : null;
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