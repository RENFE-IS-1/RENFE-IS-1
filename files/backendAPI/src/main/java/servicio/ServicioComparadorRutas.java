package servicio;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import modelo.Ruta;

public class ServicioComparadorRutas {

    public List<Ruta> ordenarRutas(List<Ruta> rutas, Comparator<Ruta> criterio) {
        List<Ruta> ordenadas = new ArrayList<>(rutas);
        ordenadas.sort(criterio);
        return ordenadas;
    }

    public Ruta obtenerMejorRuta(List<Ruta> rutas, Comparator<Ruta> criterio) {
        if (rutas == null || rutas.isEmpty()) {
            return null;
        }
        return rutas.stream().min(criterio).orElse(null);
    }

    /** Etiquetas de ventaja de US-002 (criterio 1), en este orden. */
    public static final String MAS_RAPIDA = "Más rápida";
    public static final String MAS_BARATA = "Más barata";
    public static final String MENOS_CAMBIOS = "Menos cambios";
    public static final String SIN_TRAMOS_A_PIE = "Sin tramos a pie";

    /**
     * US-002, criterio 1: pone a cada ruta las etiquetas de las ventajas en las que es la mejor de la
     * lista (empatadas incluidas). Una ventaja solo se reparte si las rutas se diferencian en ella: si
     * todas tardan lo mismo, ninguna es «Más rápida». Con una sola ruta no hay nada que comparar.
     * Las rutas sin precio conocido no compiten por «Más barata».
     */
    public void marcarVentajas(List<Ruta> rutas) {
        if (rutas == null) return;
        rutas.forEach(r -> r.setVentajas(new ArrayList<>()));
        if (rutas.size() < 2) return;

        marcarMinimo(rutas, rutas, r -> (double) r.getTiempoTotalMinutos(), MAS_RAPIDA);
        List<Ruta> conPrecio = rutas.stream().filter(Ruta::isPrecioDisponible).toList();
        marcarMinimo(rutas, conPrecio, Ruta::getPrecioTotal, MAS_BARATA);
        marcarMinimo(rutas, rutas, r -> (double) r.getNumeroTransbordos(), MENOS_CAMBIOS);

        boolean algunaAPie = rutas.stream().anyMatch(r -> r.getMinutosAPie() > 0);
        if (algunaAPie) {
            rutas.stream().filter(r -> r.getMinutosAPie() == 0).forEach(r -> r.getVentajas().add(SIN_TRAMOS_A_PIE));
        }
    }

    /**
     * Marca con la etiqueta las rutas de {@code candidatas} que tienen el valor mínimo, solo si alguna
     * ruta de {@code todas} es peor en ese valor (o no compite, como una ruta sin precio).
     */
    private static void marcarMinimo(List<Ruta> todas, List<Ruta> candidatas,
                                     java.util.function.ToDoubleFunction<Ruta> valor, String etiqueta) {
        if (candidatas.isEmpty()) return;
        double minimo = candidatas.stream().mapToDouble(valor).min().getAsDouble();
        List<Ruta> mejores = candidatas.stream().filter(r -> Math.abs(valor.applyAsDouble(r) - minimo) < 1e-9).toList();
        if (mejores.size() == todas.size()) return; // todas iguales: no es una ventaja
        mejores.forEach(r -> r.getVentajas().add(etiqueta));
    }
}