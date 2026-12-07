package servicio;

import static org.junit.jupiter.api.Assertions.*;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import modelo.Estacion;
import modelo.Linea;
import modelo.Ruta;
import modelo.Tramo;

/**
 * Orden de las rutas: US-011, criterios 3 («salir a partir de», por hora de llegada) y 4 («llegar
 * antes de», de la salida más tardía a la más temprana), y US-002, criterio 5 y regla de empate.
 */
class ComparadoresRutaTest {

    private static final Estacion A = new Estacion("A", "A", 0, 0);
    private static final Estacion B = new Estacion("B", "B", 0, 0);
    private static final Estacion C = new Estacion("C", "C", 0, 0);
    private static final Linea C1 = new Linea("R1", "C1", "C1", "000000");
    private static final Linea C2 = new Linea("R2", "C2", "C2", "000000");
    private static final LocalDateTime T0 = LocalDateTime.of(2026, 12, 10, 8, 0);

    // Sale 08:00 y llega 09:00 (60 min); sale 08:30 y llega 08:55 (25 min); sale 08:10 y llega 09:10 con un cambio
    private final Ruta lentaTemprana = ruta(2.0, tren(A, C, C1, 0, 60));
    private final Ruta rapidaLlegaAntes = ruta(3.0, tren(A, C, C1, 30, 55));
    private final Ruta conCambio = ruta(1.5, tren(A, B, C1, 10, 40), tren(B, C, C2, 45, 70));

    @Test
    void salirAPartirDe_conTiempo_ordenaPorHoraDeLlegada() {
        List<Ruta> ordenadas = ordenar(ComparadoresRuta.para("tiempo", false));
        assertEquals(List.of(rapidaLlegaAntes, lentaTemprana, conCambio), ordenadas);
    }

    @Test
    void llegarAntesDe_conTiempo_ordenaDeLaSalidaMasTardiaALaMasTemprana() {
        List<Ruta> ordenadas = ordenar(ComparadoresRuta.para("tiempo", true));
        assertEquals(List.of(rapidaLlegaAntes, conCambio, lentaTemprana), ordenadas);
    }

    @Test
    void mismaHoraDeLlegada_vaPrimeroLaMasCorta() {
        Ruta larga = ruta(2.0, tren(A, C, C1, 0, 60));
        Ruta corta = ruta(2.0, tren(A, C, C2, 20, 60));
        List<Ruta> lista = new ArrayList<>(List.of(larga, corta));
        lista.sort(ComparadoresRuta.para("tiempo", false));
        assertEquals(List.of(corta, larga), lista);
    }

    @Test
    void porPrecioOPorCambios_mandaEseCriterio() {
        assertEquals(List.of(conCambio, lentaTemprana, rapidaLlegaAntes), ordenar(ComparadoresRuta.para("precio", false)));
        assertEquals(conCambio, ordenar(ComparadoresRuta.para("transbordos", true)).get(2));
    }

    @Test
    void empateEnElCriterio_vaPrimeroLaQueLlegaAntes() {
        // lentaTemprana y rapidaLlegaAntes no tienen cambios: empatan y va primero la que llega antes
        List<Ruta> ordenadas = ordenar(ComparadoresRuta.para("transbordos", false));
        assertEquals(List.of(rapidaLlegaAntes, lentaTemprana, conCambio), ordenadas);
    }

    @Test
    void criterioDesconocidoONulo_usaElDeTiempo() {
        assertEquals(ordenar(ComparadoresRuta.para("tiempo", false)), ordenar(ComparadoresRuta.para(null, false)));
        assertEquals(ordenar(ComparadoresRuta.para("tiempo", true)), ordenar(ComparadoresRuta.para("otro", true)));
    }

    private List<Ruta> ordenar(java.util.Comparator<Ruta> comparador) {
        List<Ruta> lista = new ArrayList<>(List.of(conCambio, lentaTemprana, rapidaLlegaAntes));
        lista.sort(comparador);
        return lista;
    }

    private static Tramo tren(Estacion de, Estacion a, Linea linea, int salidaMin, int llegadaMin) {
        return new Tramo(de, a, linea, T0.plusMinutes(salidaMin), T0.plusMinutes(llegadaMin), 0);
    }

    private static Ruta ruta(double precio, Tramo... tramos) {
        Ruta r = new Ruta();
        for (Tramo t : tramos) r.agregarTramo(t);
        r.setTarifa(precio, 1, false);
        return r;
    }
}
