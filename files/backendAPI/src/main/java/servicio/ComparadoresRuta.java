package servicio;

import java.time.LocalDateTime;
import java.util.Comparator;
import modelo.Ruta;

/**
 * Formas de ordenar las rutas encontradas (US-002, criterio 5, y US-011, criterios 3 y 4).
 * Con varias rutas iguales en el criterio elegido va primero la que llega antes (US-002, «Empate»).
 */
public class ComparadoresRuta {

    public static final Comparator<Ruta> POR_TIEMPO = 
        Comparator.comparingLong(Ruta::getTiempoTotalMinutos);

    // Las rutas sin precio conocido van al final, no al principio como si costaran 0 € (US-034)
    public static final Comparator<Ruta> POR_PRECIO =
        Comparator.comparing((Ruta r) -> !r.isPrecioDisponible()).thenComparingDouble(Ruta::getPrecioTotal);

    public static final Comparator<Ruta> POR_TRANSBORDOS = 
        Comparator.comparingInt(Ruta::getNumeroTransbordos);

    /** De la que llega antes a la que llega más tarde; las rutas sin hora van al final. */
    public static final Comparator<Ruta> POR_LLEGADA =
        Comparator.comparing(Ruta::getFechaHoraLlegada, Comparator.nullsLast(Comparator.<LocalDateTime>naturalOrder()));

    /** De la que sale más tarde a la que sale más temprano; las rutas sin hora van al final. */
    public static final Comparator<Ruta> POR_SALIDA_MAS_TARDIA =
        Comparator.comparing(Ruta::getFechaHoraSalida, Comparator.nullsLast(Comparator.<LocalDateTime>reverseOrder()));

    private ComparadoresRuta() {}

    /**
     * Orden que se aplica según el criterio que elige el viajero y el modo de búsqueda.
     * Con el criterio «tiempo» (el de por defecto) se sigue US-011: al «salir a partir de» van por
     * hora de llegada y al «llegar antes de», de la que sale más tarde a la que sale más temprano;
     * a igual hora, primero la más corta. Con «precio» o «transbordos» manda ese criterio y, si
     * empatan, va primero la que llega antes.
     */
    public static Comparator<Ruta> para(String criterio, boolean modoLlegada) {
        String c = criterio == null ? "tiempo" : criterio.toLowerCase();
        return switch (c) {
            case "precio" -> POR_PRECIO.thenComparing(POR_LLEGADA);
            case "transbordos" -> POR_TRANSBORDOS.thenComparing(POR_LLEGADA);
            default -> modoLlegada
                    ? POR_SALIDA_MAS_TARDIA.thenComparing(POR_TIEMPO)
                    : POR_LLEGADA.thenComparing(POR_TIEMPO);
        };
    }
}
