package servicio;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Precio del billete sencillo de Cercanías Madrid (US-034).
 *
 * Renfe no cobra por kilómetros sino por zonas: el precio depende del número de zonas atravesadas
 * en el viaje. Pasar dos veces por la misma zona no la cuenta dos veces, y los transbordos entre
 * líneas de Cercanías no se pagan aparte: es un único billete para todo el viaje.
 *
 * Las zonas son anillos concéntricos: 0 (almendra central), A, B1, B2, B3, C1 y C2. Como el tren no
 * puede saltar un anillo, las zonas atravesadas son todas las que hay entre la más interior y la más
 * exterior de las estaciones por las que pasa (origen, intermedias y destino). Por ejemplo, de
 * Aeropuerto T4 (B2) a Atocha (0) se atraviesan 0, A, B1 y B2: 4 zonas, aunque no haya parada en B1.
 * Por eso se miran también las estaciones intermedias: de Parla (B2) a Alcobendas (B1) el tren pasa
 * por Sol (0), así que son 4 zonas y no 2. La Zona Verde
 * (tramo de la C9 hasta Cotos) tiene su propio billete. La zona de cada estación está en
 * {@code tarifas/zonas_cercanias.csv}.
 */
public class TarifasCercanias {

    /** Precio del billete sencillo según el número de zonas: índice 1 = 1 zona, ..., 7 = 7 zonas. */
    static final double[] PRECIO_POR_ZONAS = {0, 1.70, 1.70, 1.85, 2.60, 3.40, 4.05, 5.50};

    /** Billete de la Zona Verde (C9), que se suma si el viaje usa esa línea. */
    static final double PRECIO_ZONA_VERDE = 8.70;

    /** Línea que tiene tarifa propia de Zona Verde. */
    static final String LINEA_ZONA_VERDE = "C9";

    /** Orden de las zonas, de dentro hacia fuera. */
    private static final List<String> ZONAS = List.of("0", "A", "B1", "B2", "B3", "C1", "C2");

    private static final String RECURSO = "/tarifas/zonas_cercanias.csv";

    private static TarifasCercanias porDefecto;

    /** Zona de cada estación por su stop_id del GTFS ("V" = Zona Verde). */
    private final Map<String, String> zonaPorEstacion;

    /** Precio calculado: número de zonas y euros. */
    public record Tarifa(int zonas, boolean zonaVerde, double precio) {}

    TarifasCercanias(Map<String, String> zonaPorEstacion) {
        this.zonaPorEstacion = zonaPorEstacion;
    }

    /** Tarifas con la tabla de zonas del proyecto (se lee una sola vez). */
    public static synchronized TarifasCercanias porDefecto() {
        if (porDefecto == null) porDefecto = new TarifasCercanias(leerZonas());
        return porDefecto;
    }

    /** Zona de una estación, o null si no está en la tabla. */
    public String zonaDe(String stopId) {
        return stopId == null ? null : zonaPorEstacion.get(stopId.trim());
    }

    /**
     * Precio de un viaje.
     *
     * @param estacionesEnZonas estaciones por las que pasa el viaje fuera de la Zona Verde (origen,
     *                          intermedias y destino de cada tramo en tren)
     * @param usaZonaVerde      si algún tramo va en la C9
     * @return la tarifa, o null si alguna estación no tiene zona conocida (mejor no dar un precio
     *         que dar uno inventado)
     */
    public Tarifa calcular(Collection<String> estacionesEnZonas, boolean usaZonaVerde) {
        int interior = Integer.MAX_VALUE;
        int exterior = -1;
        for (String estacion : estacionesEnZonas) {
            String zona = zonaDe(estacion);
            if (zona == null) return null;
            int anillo = ZONAS.indexOf(zona); // -1 para la Zona Verde, que se cobra aparte
            if (anillo < 0) continue;
            interior = Math.min(interior, anillo);
            exterior = Math.max(exterior, anillo);
        }
        int numeroZonas = exterior < 0 ? 0 : exterior - interior + 1;
        if (numeroZonas == 0 && !usaZonaVerde) return null;
        double precio = numeroZonas == 0 ? 0 : PRECIO_POR_ZONAS[numeroZonas];
        if (usaZonaVerde) precio += PRECIO_ZONA_VERDE;
        return new Tarifa(numeroZonas, usaZonaVerde, Math.round(precio * 100) / 100.0);
    }

    /** Lee el CSV de zonas del classpath. Lo necesitamos al arrancar; sin él no se muestran precios. */
    private static Map<String, String> leerZonas() {
        Map<String, String> zonas = new HashMap<>();
        try (InputStream in = TarifasCercanias.class.getResourceAsStream(RECURSO)) {
            if (in == null) {
                System.err.println("No se encuentra " + RECURSO + ": las rutas se mostrarán sin precio.");
                return zonas;
            }
            BufferedReader br = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            String linea;
            while ((linea = br.readLine()) != null) {
                if (linea.isBlank() || linea.startsWith("#") || linea.startsWith("stop_id")) continue;
                String[] p = linea.split(",", 3);
                if (p.length < 2) continue;
                String zona = p[1].trim();
                if (!ZONAS.contains(zona) && !"V".equals(zona)) {
                    System.err.println("Zona desconocida en " + RECURSO + ": " + linea);
                    continue;
                }
                zonas.put(p[0].trim(), zona);
            }
        } catch (IOException e) {
            System.err.println("Error leyendo " + RECURSO + ": " + e.getMessage());
        }
        return zonas;
    }
}
