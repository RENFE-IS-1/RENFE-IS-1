package servicio;

import static org.junit.jupiter.api.Assertions.*;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import modelo.CoberturaTitulo;
import modelo.Estacion;
import modelo.Linea;
import modelo.ParadaIntermedia;
import modelo.Ruta;
import modelo.TipoTituloTransporte;
import modelo.Tramo;
import servicio.ComprobadorTituloTransporte.TituloViajero;

/**
 * US-027: comparación de una ruta con el título guardado del viajero (criterios 4, 5, 6 y 8),
 * con la tabla real de zonas del proyecto (tarifas/zonas_cercanias.csv).
 */
class ComprobadorTituloTransporteTest {

    // stop_id reales del GTFS de Renfe (los mismos que usa TarifasCercaniasTest)
    private static final Estacion SOL = new Estacion("18101", "Sol", 0, 0);              // zona 0
    private static final Estacion ATOCHA = new Estacion("18000", "Madrid-Atocha Cercanías", 0, 0); // zona 0
    private static final Estacion GETAFE = new Estacion("37002", "Getafe Centro", 0, 0); // zona B1
    private static final Estacion PARLA = new Estacion("37012", "Parla", 0, 0);          // zona B2
    private static final Estacion CHAMARTIN = new Estacion("17000", "Chamartín", 0, 0); // zona 0
    private static final Estacion CERCEDILLA = new Estacion("12006", "Cercedilla", 0, 0); // zona C2
    private static final Estacion COTOS = new Estacion("12023", "Cotos", 0, 0);          // Zona Verde
    private static final Estacion SIN_ZONA = new Estacion("99999", "Estación sin zona", 0, 0);

    private static final Linea C3 = new Linea("R3", "C3", "Línea 3", "000000");
    private static final Linea C4 = new Linea("R4", "C4a", "Línea 4", "000000");
    private static final Linea C8 = new Linea("R8", "C8", "Línea 8", "000000");
    private static final Linea C9 = new Linea("R9", "C9", "Línea 9", "000000");

    private static final LocalDateTime DIA = LocalDateTime.of(2026, 12, 10, 8, 0);

    private final ComprobadorTituloTransporte comprobador = new ComprobadorTituloTransporte();

    // ---------- Abono Transportes ----------

    @Test
    void abonoQueCubreElViaje_precioCeroYCubierta() {
        Ruta ruta = ruta(tramo(SOL, GETAFE, C3));           // zonas 0, A, B1
        aplicar(ruta, abono("B1"));
        assertEquals(CoberturaTitulo.CUBIERTA, ruta.getCoberturaTitulo());
        assertEquals(0.0, ruta.getPrecioTotal(), 1e-9);
        assertEquals("Abono Transportes", ruta.getTituloTransporte());
        assertNull(ruta.getTramoFueraDeCobertura());
    }

    /** Criterio 6: con un abono que no cubre la ruta el precio no es 0 €, sino el del billete sencillo. */
    @Test
    void abonoQueNoCubre_mantieneElPrecioDelBilleteSencillo() {
        Ruta ruta = ruta(tramo(SOL, PARLA, C4));            // 0..B2: 4 zonas, 2,60 €
        aplicar(ruta, abono("A"));
        assertEquals(CoberturaTitulo.NO_CUBIERTA, ruta.getCoberturaTitulo());
        assertEquals(2.60, ruta.getPrecioTotal(), 1e-9);
        assertTrue(ruta.getMotivoCobertura().contains("zona B2"), ruta.getMotivoCobertura());
    }

    /**
     * Criterio 5: el tramo señalado es el primero que sale de la zona del abono, no el último tramo de tren.
     * Getafe (B1) → Atocha → Chamartín: con abono B1 sí cubre; con abono A el primer tramo ya sale de la zona.
     */
    @Test
    void abonoQueNoCubre_senalaElPrimerTramoQueSaleDeLaZona() {
        Ruta ruta = ruta(tramo(GETAFE, ATOCHA, C3), tramo(ATOCHA, CHAMARTIN, C4));
        aplicar(ruta, abono("A"));
        assertEquals(CoberturaTitulo.NO_CUBIERTA, ruta.getCoberturaTitulo());
        assertEquals(0, ruta.getTramoFueraDeCobertura());
    }

    @Test
    void abonoQueNoCubre_saltaLosTramosAPieYCuentaLasParadasIntermedias() {
        Tramo aPie = new Tramo(SOL, ATOCHA, new Linea("TRANS", "A pie", "A pie", "999999"), DIA, DIA.plusMinutes(5), 0);
        Tramo centro = tramo(ATOCHA, CHAMARTIN, C4);
        // Tren de Atocha a Sol que pasa por Getafe (B1) como parada intermedia
        Tramo conIntermedia = tramo(ATOCHA, SOL, C3);
        conIntermedia.setDatosTren("Sol", false, List.of(new ParadaIntermedia(GETAFE.getId(), GETAFE.getNombre(), DIA)));
        Ruta ruta = ruta(aPie, centro, conIntermedia);
        aplicar(ruta, abono("A"));
        assertEquals(CoberturaTitulo.NO_CUBIERTA, ruta.getCoberturaTitulo());
        assertEquals(2, ruta.getTramoFueraDeCobertura());
    }

    @Test
    void abonoDeZonaCeroCubreComoElAbonoA() {
        Ruta ruta = ruta(tramo(SOL, ATOCHA, C3));
        aplicar(ruta, abono("0"));
        assertEquals(CoberturaTitulo.CUBIERTA, ruta.getCoberturaTitulo());
    }

    @Test
    void abonoNoCubreLaZonaVerde() {
        Ruta ruta = ruta(tramo(CHAMARTIN, CERCEDILLA, C8), tramo(CERCEDILLA, COTOS, C9));
        aplicar(ruta, abono("C2"));
        assertEquals(CoberturaTitulo.NO_CUBIERTA, ruta.getCoberturaTitulo());
        assertEquals(1, ruta.getTramoFueraDeCobertura());
        assertEquals(5.50 + 8.70, ruta.getPrecioTotal(), 1e-9);
    }

    // ---------- Criterio 8: nunca aparece como cubierta ----------

    @Test
    void abonoSinZona_noComprobable() {
        Ruta ruta = ruta(tramo(SOL, ATOCHA, C3));
        aplicar(ruta, abono(null));
        assertEquals(CoberturaTitulo.NO_COMPROBABLE, ruta.getCoberturaTitulo());
        assertEquals(1.70, ruta.getPrecioTotal(), 1e-9);
    }

    @Test
    void tituloCaducado_noCubreYCobraBilleteSencillo() {
        Ruta ruta = ruta(tramo(SOL, ATOCHA, C3));
        aplicar(ruta, new TituloViajero(TipoTituloTransporte.ABONO_TRANSPORTES, "C2", null, null, DIA.toLocalDate().minusDays(1)));
        assertEquals(CoberturaTitulo.CADUCADO, ruta.getCoberturaTitulo());
        assertEquals(1.70, ruta.getPrecioTotal(), 1e-9);
    }

    @Test
    void tituloQueCaducaElMismoDiaDelViaje_sigueValiendo() {
        Ruta ruta = ruta(tramo(SOL, ATOCHA, C3));
        aplicar(ruta, new TituloViajero(TipoTituloTransporte.ABONO_TRANSPORTES, "A", null, null, DIA.toLocalDate()));
        assertEquals(CoberturaTitulo.CUBIERTA, ruta.getCoberturaTitulo());
    }

    @Test
    void rutaSinPrecio_noComprobableYSinPrecio() {
        Ruta ruta = ruta(tramo(SOL, SIN_ZONA, C3));
        assertFalse(ruta.isPrecioDisponible());
        aplicar(ruta, abono("C2"));
        assertEquals(CoberturaTitulo.NO_COMPROBABLE, ruta.getCoberturaTitulo());
        assertFalse(ruta.isPrecioDisponible());
    }

    @Test
    void bonotrenSinTrayecto_dice_NoSePuedeComprobarTuTitulo() {
        Ruta ruta = ruta(tramo(SOL, GETAFE, C3));
        aplicar(ruta, trayecto(TipoTituloTransporte.BONOTREN, null, null));
        assertEquals(CoberturaTitulo.NO_COMPROBABLE, ruta.getCoberturaTitulo());
        assertTrue(ruta.getMotivoCobertura().startsWith("No se puede comprobar tu título"));
        assertEquals(1.85, ruta.getPrecioTotal(), 1e-9);
    }

    // ---------- Bonotren e ida y vuelta ----------

    @Test
    void bonotrenDelMismoTrayecto_precioPorViajeDelBonotren() {
        Ruta ruta = ruta(tramo(SOL, GETAFE, C3));           // 3 zonas
        aplicar(ruta, trayecto(TipoTituloTransporte.BONOTREN, "getafe centro", "Sol"));  // al revés y sin tildes
        assertEquals(CoberturaTitulo.CUBIERTA, ruta.getCoberturaTitulo());
        assertEquals(1.15, ruta.getPrecioTotal(), 1e-9);
    }

    @Test
    void idaYVueltaDeOtroTrayecto_noCubierta() {
        Ruta ruta = ruta(tramo(SOL, PARLA, C4));
        aplicar(ruta, trayecto(TipoTituloTransporte.IDA_REGRESO, "Atocha", "Getafe"));
        assertEquals(CoberturaTitulo.NO_CUBIERTA, ruta.getCoberturaTitulo());
        assertEquals(2.60, ruta.getPrecioTotal(), 1e-9);
    }

    @Test
    void billeteSencillo_noCambiaNada() {
        Ruta ruta = ruta(tramo(SOL, GETAFE, C3));
        comprobador.aplicar(List.of(ruta), new TituloViajero(TipoTituloTransporte.BILLETE_SENCILLO, null, null, null, null));
        assertNull(ruta.getCoberturaTitulo());
        assertEquals(1.85, ruta.getPrecioTotal(), 1e-9);
    }

    // ---------- utilidades ----------

    private void aplicar(Ruta ruta, TituloViajero titulo) {
        comprobador.aplicar(List.of(ruta), titulo);
    }

    private static TituloViajero abono(String zona) {
        return new TituloViajero(TipoTituloTransporte.ABONO_TRANSPORTES, zona, null, null, null);
    }

    private static TituloViajero trayecto(TipoTituloTransporte tipo, String origen, String destino) {
        return new TituloViajero(tipo, null, origen, destino, null);
    }

    private static Tramo tramo(Estacion desde, Estacion hasta, Linea linea) {
        return new Tramo(desde, hasta, linea, DIA, DIA.plusMinutes(20), 0);
    }

    /** Ruta con el precio del billete sencillo calculado como lo hace el buscador de rutas. */
    private static Ruta ruta(Tramo... tramos) {
        Ruta ruta = new Ruta();
        List<String> estaciones = new ArrayList<>();
        boolean zonaVerde = false;
        for (Tramo t : tramos) {
            ruta.agregarTramo(t);
            if (t.isTramoAPie()) continue;
            if ("C9".equals(t.getLinea().getShortName())) { zonaVerde = true; continue; }
            estaciones.add(t.getOrigen().getId());
            t.getParadasIntermedias().forEach(p -> estaciones.add(p.id()));
            estaciones.add(t.getDestino().getId());
        }
        TarifasCercanias.Tarifa tarifa = TarifasCercanias.porDefecto().calcular(estaciones, zonaVerde);
        if (tarifa != null) ruta.setTarifa(tarifa.precio(), tarifa.zonas(), tarifa.zonaVerde());
        return ruta;
    }
}
