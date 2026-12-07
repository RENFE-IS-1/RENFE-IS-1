package servicio;

import java.time.LocalDateTime;
import java.util.Comparator;
import modelo.Ruta;

public class ComparadoresRuta {

    /** Orden de las fechas cuando alguna ruta no la lleva: esas van al final. */
    private static final Comparator<LocalDateTime> TEMPRANO_PRIMERO = Comparator.nullsLast(Comparator.naturalOrder());
    private static final Comparator<LocalDateTime> TARDE_PRIMERO = Comparator.nullsLast(Comparator.reverseOrder());

    /** US-011, criterio 3 («Salir a partir de»): primero la ruta que llega antes; si empatan, la más corta. */
    public static final Comparator<Ruta> POR_LLEGADA =
        Comparator.comparing(Ruta::getFechaHoraLlegada, TEMPRANO_PRIMERO).thenComparingLong(Ruta::getTiempoTotalMinutos);

    /** US-011, criterio 4 («Llegar antes de»): primero la ruta que sale más tarde; si empatan, la más corta. */
    public static final Comparator<Ruta> POR_SALIDA_MAS_TARDIA =
        Comparator.comparing(Ruta::getFechaHoraSalida, TARDE_PRIMERO).thenComparingLong(Ruta::getTiempoTotalMinutos);

    // Las rutas sin precio conocido van al final, no al principio como si costaran 0 € (US-034).
    // Con el mismo precio va primero la que llega antes (US-002).
    public static final Comparator<Ruta> POR_PRECIO =
        Comparator.comparing((Ruta r) -> !r.isPrecioDisponible()).thenComparingDouble(Ruta::getPrecioTotal)
            .thenComparing(POR_LLEGADA);

    /** Menos cambios primero; con los mismos cambios, la que llega antes (US-002). */
    public static final Comparator<Ruta> POR_TRANSBORDOS =
        Comparator.comparingInt(Ruta::getNumeroTransbordos).thenComparing(POR_LLEGADA);
}
