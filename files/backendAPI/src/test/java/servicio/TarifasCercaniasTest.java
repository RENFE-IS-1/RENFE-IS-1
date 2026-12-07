package servicio;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * US-034: precio del billete sencillo por zonas, con la tabla real de zonas del proyecto
 * (tarifas/zonas_cercanias.csv) y la tabla de precios de Renfe.
 */
class TarifasCercaniasTest {

    private final TarifasCercanias tarifas = TarifasCercanias.porDefecto();

    /** Vallecas cambió de código en los horarios de diciembre (70001 → 70005): las dos tienen zona A. */
    @Test
    void vallecasConSusDosCodigos_zonaA() {
        assertEquals("A", tarifas.zonaDe("70001"));
        assertEquals("A", tarifas.zonaDe("70005"));
    }

    /** T-034.6: los precios se leen de tarifas/precios_cercanias.csv y son los que había en el código. */
    @Test
    void preciosLeidosDelArchivo() {
        assertArrayEquals(new double[] {0, 1.70, 1.70, 1.85, 2.60, 3.40, 4.05, 5.50}, TarifasCercanias.PRECIO_POR_ZONAS);
        assertArrayEquals(new double[] {0, 1.00, 1.00, 1.15, 1.65, 2.15, 2.60, 3.45}, TarifasCercanias.PRECIO_BONOTREN_POR_ZONAS);
        assertEquals(8.70, TarifasCercanias.PRECIO_ZONA_VERDE);
    }

    // stop_id de las estaciones usadas (los mismos del GTFS de Renfe)
    private static final String SOL = "18101";              // zona 0
    private static final String ATOCHA = "18000";           // zona 0
    private static final String CHAMARTIN = "17000";        // zona 0
    private static final String VALDEBEBAS = "98304";       // zona A
    private static final String T4 = "98305";               // zona B2 (excepción de Renfe)
    private static final String GETAFE_CENTRO = "37002";    // zona B1
    private static final String PARLA = "37012";            // zona B2
    private static final String ALCOBENDAS = "19003";       // zona B1
    private static final String ARANJUEZ = "60200";         // zona C1
    private static final String GUADALAJARA = "70200";      // zona C2
    private static final String CERCEDILLA = "12006";       // zona C2
    private static final String COTOS = "12023";            // Zona Verde

    @Test
    void tablaDeZonas_seCarga() {
        assertEquals("0", tarifas.zonaDe(SOL));
        assertEquals("B2", tarifas.zonaDe(T4));
        assertEquals("C1", tarifas.zonaDe(ARANJUEZ));
        assertEquals("V", tarifas.zonaDe(COTOS));
        assertNull(tarifas.zonaDe("99999"));
    }

    @Test
    void dentroDeLaMismaZona_unaZona_1_70() {
        TarifasCercanias.Tarifa t = tarifas.calcular(List.of(SOL, ATOCHA), false);
        assertEquals(1, t.zonas());
        assertEquals(1.70, t.precio(), 1e-9);
    }

    @Test
    void solAGetafe_tresZonas_1_85() {
        TarifasCercanias.Tarifa t = tarifas.calcular(List.of(SOL, GETAFE_CENTRO), false);
        assertEquals(3, t.zonas()); // 0, A y B1
        assertEquals(1.85, t.precio(), 1e-9);
    }

    /** Se cuentan los anillos atravesados aunque no haya parada en ellos: T4 (B2) a Atocha (0) son 4. */
    @Test
    void aeropuertoT4AAtocha_cuentaElAnilloSinParada_2_60() {
        TarifasCercanias.Tarifa t = tarifas.calcular(List.of(T4, VALDEBEBAS, CHAMARTIN, ATOCHA), false);
        assertEquals(4, t.zonas()); // 0, A, B1 y B2
        assertEquals(2.60, t.precio(), 1e-9);
    }

    /** Las estaciones intermedias cuentan: de Parla a Alcobendas el tren pasa por Sol (zona 0). */
    @Test
    void parlaAAlcobendasPasandoPorSol_cuatroZonas() {
        TarifasCercanias.Tarifa conSol = tarifas.calcular(List.of(PARLA, SOL, ALCOBENDAS), false);
        TarifasCercanias.Tarifa sinSol = tarifas.calcular(List.of(PARLA, ALCOBENDAS), false);
        assertEquals(4, conSol.zonas());
        assertEquals(2.60, conSol.precio(), 1e-9);
        assertEquals(2, sinSol.zonas()); // por eso el buscador pasa las intermedias
    }

    @Test
    void aranjuezAAtocha_seisZonas_4_05() {
        assertEquals(4.05, tarifas.calcular(List.of(ARANJUEZ, ATOCHA), false).precio(), 1e-9);
    }

    @Test
    void guadalajaraAChamartin_sieteZonas_maximo_5_50() {
        TarifasCercanias.Tarifa t = tarifas.calcular(List.of(GUADALAJARA, CHAMARTIN), false);
        assertEquals(7, t.zonas());
        assertEquals(5.50, t.precio(), 1e-9);
    }

    @Test
    void soloC9_billeteDeZonaVerde() {
        TarifasCercanias.Tarifa t = tarifas.calcular(List.of(), true);
        assertEquals(0, t.zonas());
        assertTrue(t.zonaVerde());
        assertEquals(8.70, t.precio(), 1e-9);
    }

    @Test
    void madridACotos_zonasHastaCercedillaMasZonaVerde() {
        TarifasCercanias.Tarifa t = tarifas.calcular(List.of(CHAMARTIN, CERCEDILLA), true);
        assertEquals(7, t.zonas());
        assertEquals(5.50 + 8.70, t.precio(), 1e-9);
    }

    /** Si una estación no tiene zona conocida no se inventa un precio. */
    @Test
    void estacionSinZona_sinPrecio() {
        assertNull(tarifas.calcular(List.of(SOL, "99999"), false));
        assertNull(tarifas.calcular(List.of(), false));
    }
}
