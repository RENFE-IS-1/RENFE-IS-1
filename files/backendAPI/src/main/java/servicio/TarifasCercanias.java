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
import modelo.TipoTituloTransporte;

public class TarifasCercanias {

    /** Archivo con los precios (T-034.6): se leen de ahí para poder cambiarlos sin tocar el código. */
    private static final String RECURSO_PRECIOS = "/tarifas/precios_cercanias.csv";

    /** Precio del billete sencillo según el número de zonas: índice 1 = 1 zona, ..., 7 = 7 zonas. */
    static final double[] PRECIO_POR_ZONAS = new double[8];

    /** Precio por viaje del Bonotren (10 viajes) según el número de zonas. */
    static final double[] PRECIO_BONOTREN_POR_ZONAS = new double[8];

    /** Billete de la Zona Verde (C9), que se suma si el viaje usa esa línea. */
    static final double PRECIO_ZONA_VERDE;

    static {
        PRECIO_ZONA_VERDE = leerPrecios(PRECIO_POR_ZONAS, PRECIO_BONOTREN_POR_ZONAS);
    }

    /** Línea que tiene tarifa propia de Zona Verde. */
    static final String LINEA_ZONA_VERDE = "C9";

    /** Orden de las zonas, de dentro hacia fuera. */
    private static final List<String> ZONAS = List.of("0", "A", "B1", "B2", "B3", "C1", "C2");

    private static final String RECURSO = "/tarifas/zonas_cercanias.csv";

    private static TarifasCercanias porDefecto;

    /** Zona de cada estación por su stop_id del GTFS ("V" = Zona Verde). */
    private final Map<String, String> zonaPorEstacion;

    /** Precio calculado (US-034 + US-027). */
    public record Tarifa(
            int zonas,
            boolean zonaVerde,
            double precio,
            String tituloTransporte,
            String soporteTarjeta,
            String ambitoZonal,
            String coronaAbonoRequerida
    ) {
        /** Constructor de compatibilidad con US-034. */
        public Tarifa(int zonas, boolean zonaVerde, double precio) {
            this(zonas, zonaVerde, precio,
                    TipoTituloTransporte.BILLETE_SENCILLO.getNombre(),
                    TipoTituloTransporte.BILLETE_SENCILLO.getTarjetaSoporte(),
                    zonaVerde ? "Zona Verde (C-9)" : zonas + (zonas == 1 ? " zona" : " zonas"),
                    zonaVerde ? "Zona C2 / Zona Verde" : "Consultar CRTM");
        }
    }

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

    /** Método original US-034 (Billete Sencillo por defecto). */
    public Tarifa calcular(Collection<String> estacionesEnZonas, boolean usaZonaVerde) {
        return calcular(estacionesEnZonas, usaZonaVerde, TipoTituloTransporte.BILLETE_SENCILLO);
    }

    /**
     * Calcula precio, ámbito zonal y corona de abono requerida según el título (US-027).
     */
    public Tarifa calcular(Collection<String> estacionesEnZonas, boolean usaZonaVerde, TipoTituloTransporte titulo) {
        TipoTituloTransporte tituloEfectivo = (titulo != null) ? titulo : TipoTituloTransporte.BILLETE_SENCILLO;

        int interior = Integer.MAX_VALUE;
        int exterior = -1;
        for (String estacion : estacionesEnZonas) {
            String zona = zonaDe(estacion);
            // US-034, criterio 5: si una estación del viaje no tiene zona conocida no se inventa
            // un precio (antes se saltaba y salía un precio más barato del real).
            if (zona == null) return null;
            int anillo = ZONAS.indexOf(zona);
            if (anillo < 0) continue; // "V": estación de la Zona Verde, la cubre usaZonaVerde
            interior = Math.min(interior, anillo);
            exterior = Math.max(exterior, anillo);
        }

        int numeroZonas = exterior < 0 ? 0 : exterior - interior + 1;
        if (numeroZonas == 0 && !usaZonaVerde) return null;

        // 1. Ámbito zonal del trayecto (ej: "Zona A", "Zona 0 - B2", "Zona Verde (C-9)")
        String ambitoZonal;
        if (numeroZonas == 0 && usaZonaVerde) {
            ambitoZonal = "Zona Verde (C-9)";
        } else {
            String zInt = ZONAS.get(interior);
            String zExt = ZONAS.get(exterior);
            String base = zInt.equals(zExt) ? "Zona " + zInt : "Zona " + zInt + " - " + zExt;
            ambitoZonal = usaZonaVerde ? base + " + Zona Verde (C-9)" : base;
        }

        // 2. Corona mínima requerida para Abono Transportes CRTM (en CRTM el anillo 0 forma parte de Zona A)
        String coronaAbono;
        if (usaZonaVerde) {
            coronaAbono = "Zona C2 / Zona Verde";
        } else {
            String zExt = ZONAS.get(exterior);
            coronaAbono = "0".equals(zExt) ? "Zona A" : "Zona " + zExt;
        }

        // 3. Precio según el título de transporte elegido
        double precio = precio(numeroZonas, usaZonaVerde, tituloEfectivo);

        return new Tarifa(
                numeroZonas,
                usaZonaVerde,
                precio,
                tituloEfectivo.getNombre(),
                tituloEfectivo.getTarjetaSoporte(),
                ambitoZonal,
                coronaAbono
        );
    }

    /**
     * Precio de un viaje de {@code numeroZonas} zonas (más la Zona Verde si la usa) pagado con el
     * título indicado. Con Abono Transportes es 0 €: solo se debe usar cuando ya se sabe que el
     * abono cubre el viaje (lo comprueba {@link ComprobadorTituloTransporte}).
     */
    public static double precio(int numeroZonas, boolean usaZonaVerde, TipoTituloTransporte titulo) {
        double precio;
        switch (titulo == null ? TipoTituloTransporte.BILLETE_SENCILLO : titulo) {
            case ABONO_TRANSPORTES -> precio = 0.0;
            case BONOTREN -> {
                precio = numeroZonas == 0 ? 0 : PRECIO_BONOTREN_POR_ZONAS[numeroZonas];
                if (usaZonaVerde) precio += PRECIO_ZONA_VERDE;
            }
            default -> {
                precio = numeroZonas == 0 ? 0 : PRECIO_POR_ZONAS[numeroZonas];
                if (usaZonaVerde) precio += PRECIO_ZONA_VERDE;
            }
        }
        return Math.round(precio * 100) / 100.0;
    }

    /** Posición de una zona de dentro hacia fuera (0 = zona 0, 6 = C2), o -1 si no es una zona por anillos. */
    public static int indiceZona(String zona) {
        return zona == null ? -1 : ZONAS.indexOf(zona.trim().toUpperCase());
    }

    /** Nombre de la zona en la posición indicada (inversa de {@link #indiceZona}). */
    public static String zonaEn(int indice) {
        return ZONAS.get(indice);
    }

    /**
     * Lee el CSV de precios del classpath y rellena las dos tablas; devuelve el precio de la Zona Verde.
     * Si falta el archivo o algún precio, la app no arranca: es mejor eso que enseñar precios a 0 €.
     */
    private static double leerPrecios(double[] sencillo, double[] bonotren) {
        Double zonaVerde = null;
        boolean[] leido = new boolean[sencillo.length];
        try (InputStream in = TarifasCercanias.class.getResourceAsStream(RECURSO_PRECIOS)) {
            if (in == null) throw new IllegalStateException("No se encuentra " + RECURSO_PRECIOS);
            BufferedReader br = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            String linea;
            while ((linea = br.readLine()) != null) {
                if (linea.isBlank() || linea.startsWith("#") || linea.startsWith("zonas,")) continue;
                String[] p = linea.split(",");
                if ("zona_verde".equals(p[0].trim())) {
                    zonaVerde = Double.parseDouble(p[1].trim());
                    continue;
                }
                int zonas = Integer.parseInt(p[0].trim());
                sencillo[zonas] = Double.parseDouble(p[1].trim());
                bonotren[zonas] = Double.parseDouble(p[2].trim());
                leido[zonas] = true;
            }
        } catch (IOException | RuntimeException e) {
            throw new IllegalStateException("Error leyendo " + RECURSO_PRECIOS + ": " + e.getMessage(), e);
        }
        for (int z = 1; z < leido.length; z++) {
            if (!leido[z]) throw new IllegalStateException("Falta el precio de " + z + " zonas en " + RECURSO_PRECIOS);
        }
        if (zonaVerde == null) throw new IllegalStateException("Falta el precio de la Zona Verde en " + RECURSO_PRECIOS);
        return zonaVerde;
    }

    /** Lee el CSV de zonas del classpath. */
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