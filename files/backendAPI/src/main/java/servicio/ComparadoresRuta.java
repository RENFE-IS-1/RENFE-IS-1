package servicio;

import java.util.Comparator;
import modelo.Ruta;

public class ComparadoresRuta {

    public static final Comparator<Ruta> POR_TIEMPO = 
        Comparator.comparingLong(Ruta::getTiempoTotalMinutos);

    // Las rutas sin precio conocido van al final, no al principio como si costaran 0 € (US-034)
    public static final Comparator<Ruta> POR_PRECIO =
        Comparator.comparing((Ruta r) -> !r.isPrecioDisponible()).thenComparingDouble(Ruta::getPrecioTotal);

    public static final Comparator<Ruta> POR_TRANSBORDOS = 
        Comparator.comparingInt(Ruta::getNumeroTransbordos);
}