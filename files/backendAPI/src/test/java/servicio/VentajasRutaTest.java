package servicio;

import static org.junit.jupiter.api.Assertions.*;

import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.Test;

import modelo.Estacion;
import modelo.Linea;
import modelo.Ruta;
import modelo.Tramo;

/** US-002, criterio 1: etiquetas «Más rápida», «Más barata», «Menos cambios» y «Sin tramos a pie». */
class VentajasRutaTest {

    private static final Estacion A = new Estacion("A", "A", 0, 0);
    private static final Estacion B = new Estacion("B", "B", 0, 0);
    private static final Estacion C = new Estacion("C", "C", 0, 0);
    private static final Linea C1 = new Linea("R1", "C1", "C1", "000000");
    private static final Linea C2 = new Linea("R2", "C2", "C2", "000000");
    private static final Linea A_PIE = new Linea("TRANS", "A pie", "A pie", "999999");
    private static final LocalDateTime T0 = LocalDateTime.of(2026, 12, 10, 8, 0);

    private final ServicioComparadorRutas comparador = new ServicioComparadorRutas();

    @Test
    void cadaVentajaVaALaRutaQueEsMejorEnElla() {
        Ruta rapidaConCambio = ruta(1.85, tren(A, B, C1, 0, 10), tren(B, C, C2, 12, 20));   // 20 min, 1 cambio
        Ruta directaLenta = ruta(1.85, tren(A, C, C1, 0, 35));                             // 35 min, 0 cambios
        Ruta barataAPie = ruta(1.70, tren(A, B, C1, 0, 10), aPie(B, C, 10, 25));            // 25 min, 0 cambios, a pie

        comparador.marcarVentajas(List.of(rapidaConCambio, directaLenta, barataAPie));

        assertEquals(List.of("Más rápida", "Sin tramos a pie"), rapidaConCambio.getVentajas());
        assertEquals(List.of("Menos cambios", "Sin tramos a pie"), directaLenta.getVentajas());
        assertEquals(List.of("Más barata", "Menos cambios"), barataAPie.getVentajas());
    }

    @Test
    void unEmpateDaLaEtiquetaATodasLasEmpatadas() {
        Ruta r1 = ruta(1.70, tren(A, C, C1, 0, 20));
        Ruta r2 = ruta(1.70, tren(A, C, C2, 0, 20));
        Ruta r3 = ruta(2.60, tren(A, C, C1, 0, 30));
        comparador.marcarVentajas(List.of(r1, r2, r3));
        assertTrue(r1.getVentajas().containsAll(List.of("Más rápida", "Más barata")));
        assertTrue(r2.getVentajas().containsAll(List.of("Más rápida", "Más barata")));
        assertTrue(r3.getVentajas().isEmpty());
    }

    /** Si todas valen lo mismo en algo, no es una ventaja de ninguna. */
    @Test
    void sinDiferenciasNoHayEtiqueta() {
        Ruta r1 = ruta(1.70, tren(A, C, C1, 0, 20));
        Ruta r2 = ruta(1.70, tren(A, C, C2, 5, 30));
        comparador.marcarVentajas(List.of(r1, r2));
        assertEquals(List.of("Más rápida"), r1.getVentajas());
        assertTrue(r2.getVentajas().isEmpty());
    }

    @Test
    void unaSolaRutaNoLlevaEtiquetas() {
        Ruta sola = ruta(1.70, tren(A, C, C1, 0, 20));
        comparador.marcarVentajas(List.of(sola));
        assertTrue(sola.getVentajas().isEmpty());
    }

    /** Una ruta sin precio conocido no puede ser «Más barata» (no vale 0 €). */
    @Test
    void rutaSinPrecioNoEsLaMasBarata() {
        Ruta sinPrecio = ruta(null, tren(A, C, C1, 0, 30));
        Ruta conPrecio = ruta(2.60, tren(A, C, C2, 0, 20));
        comparador.marcarVentajas(List.of(sinPrecio, conPrecio));
        assertFalse(sinPrecio.getVentajas().contains("Más barata"));
        assertTrue(conPrecio.getVentajas().contains("Más barata"));
    }

    /** US-011, criterio 3: al salir a partir de una hora va primero la que llega antes, aunque dure más. */
    @Test
    void porLlegadaVaPrimeroLaQueLlegaAntes() {
        Ruta largaQueLlegaAntes = ruta(1.70, tren(A, C, C1, 0, 40));
        Ruta cortaQueLlegaDespues = ruta(1.70, tren(A, C, C2, 30, 50));
        assertEquals(List.of(largaQueLlegaAntes, cortaQueLlegaDespues), comparador.ordenarRutas(
                List.of(cortaQueLlegaDespues, largaQueLlegaAntes), ComparadoresRuta.POR_LLEGADA));
    }

    /** US-011, criterio 4: al llegar antes de una hora va primero la que sale más tarde, aunque dure más. */
    @Test
    void porSalidaMasTardiaVaPrimeroLaQueSaleDespues() {
        Ruta cortaTemprana = ruta(1.70, tren(A, C, C1, 0, 20));
        Ruta largaTardia = ruta(1.70, tren(A, C, C2, 10, 50));
        assertEquals(List.of(largaTardia, cortaTemprana), comparador.ordenarRutas(
                List.of(cortaTemprana, largaTardia), ComparadoresRuta.POR_SALIDA_MAS_TARDIA));
    }

    /** US-002: con el mismo precio o los mismos cambios va primero la que llega antes. */
    @Test
    void enCasoDeEmpateVaPrimeroLaQueLlegaAntes() {
        Ruta tarde = ruta(1.70, tren(A, C, C1, 20, 40));
        Ruta pronto = ruta(1.70, tren(A, C, C2, 0, 30));
        assertEquals(List.of(pronto, tarde), comparador.ordenarRutas(List.of(tarde, pronto), ComparadoresRuta.para("precio", false)));
        assertEquals(List.of(pronto, tarde), comparador.ordenarRutas(List.of(tarde, pronto), ComparadoresRuta.para("transbordos", false)));
    }

    private static Tramo tren(Estacion de, Estacion a, Linea linea, int salidaMin, int llegadaMin) {
        return new Tramo(de, a, linea, T0.plusMinutes(salidaMin), T0.plusMinutes(llegadaMin), 0);
    }

    private static Tramo aPie(Estacion de, Estacion a, int salidaMin, int llegadaMin) {
        return tren(de, a, A_PIE, salidaMin, llegadaMin);
    }

    private static Ruta ruta(Double precio, Tramo... tramos) {
        Ruta r = new Ruta();
        for (Tramo t : tramos) r.agregarTramo(t);
        if (precio != null) r.setTarifa(precio, 1, false);
        return r;
    }
}
