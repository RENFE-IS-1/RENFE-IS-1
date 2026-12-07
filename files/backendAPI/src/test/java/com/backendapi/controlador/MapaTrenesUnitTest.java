package com.backendapi.controlador;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.backendapi.ActualizadorTiempoReal;
import consultas.BuscadorEstaciones;
import consultas.ConsultaLlegadas;
import modelo.Estacion;
import modelo.GtfsRtJsonDto;
import modelo.Linea;
import modelo.ParadaHorario;
import modelo.RetrasoParada;
import modelo.Viaje;
import repositorio.RedTransporte;
import servicio.ServicioBuscadorRutas;

class MapaTrenesUnitTest {

    private RedTransporte red;
    private ActualizadorTiempoReal actualizador;
    private RutasController controller;

    @BeforeEach
    void preparar() {
        red = new RedTransporte();
        red.addEstacion(new Estacion("18000", "Atocha", 40.4065, -3.6908));
        red.addEstacion(new Estacion("17000", "Chamartín", 40.4721, -3.6825));
        red.addLinea(new Linea("R_C1", "C1", "Príncipe Pío - Aeropuerto T4", "75B6E5"));
        red.addViaje(new Viaje("1000_C1_TEST", "R_C1", "SVC"));
        red.addParadaHorario(new ParadaHorario("1000_C1_TEST", 28800, 28800, "18000", 1));
        red.addParadaHorario(new ParadaHorario("1000_C1_TEST", 29700, 29700, "17000", 2));

        actualizador = mock(ActualizadorTiempoReal.class);
        controller = new RutasController(
                red,
                new BuscadorEstaciones(red),
                new ConsultaLlegadas(red),
                new ServicioBuscadorRutas(red),
                actualizador);
    }

    @Test
    void getTrenesMapa_sinActualizador_devuelveDisponibleFalse() {
        RutasController sinTiempoReal = new RutasController(
                red,
                new BuscadorEstaciones(red),
                new ConsultaLlegadas(red),
                new ServicioBuscadorRutas(red));

        Map<String, Object> res = sinTiempoReal.obtenerTrenesParaMapa();

        assertEquals(false, res.get("disponible"));
        assertTrue(((List<?>) res.get("trenes")).isEmpty());
    }

    /** Los vehículos sin posición o con coordenadas imposibles no se pintan. */
    @Test
    void getTrenesMapa_ignoraVehiculosSinCoordenadasOConCoordenadasInvalidas() {
        GtfsRtJsonDto.VehiclePosition sinPos = new GtfsRtJsonDto.VehiclePosition();
        GtfsRtJsonDto.VehiclePosition fueraDeRango = vehiculo("1000_C1_TEST", 95.0, -3.7);
        GtfsRtJsonDto.VehiclePosition enCero = vehiculo("1000_C1_TEST", 0.0, 0.0);

        when(actualizador.getPosicionesEnVivo()).thenReturn(List.of(sinPos, fueraDeRango, enCero));

        Map<String, Object> res = controller.obtenerTrenesParaMapa();

        assertEquals(true, res.get("disponible"));
        assertTrue(((List<?>) res.get("trenes")).isEmpty());
    }

    /** US-024, criterios 2 y 5: línea, color, destino, próxima parada y el retraso de ESE tren. */
    @Test
    void getTrenesMapa_trenConRetraso_incluyeSuRetrasoDestinoProximaParadaYColor() {
        red.reemplazarRetrasos(Map.of("1000_C1_TEST", List.of(RetrasoParada.deTodoElViaje(240))));
        when(actualizador.getPosicionesEnVivo()).thenReturn(List.of(vehiculo("1000_C1_TEST", 40.4393, -3.6866)));

        Map<String, Object> tren = unicoTren(controller.obtenerTrenesParaMapa());

        assertEquals("C1", tren.get("linea"));
        assertEquals("#75B6E5", tren.get("color"));
        assertEquals(240, tren.get("retrasoSegundos"));
        assertEquals("Chamartín", tren.get("destino"));
        assertEquals("Chamartín", tren.get("proximaParada"));
    }

    /** Recién salido de Atocha hacia Chamartín, la próxima parada es Chamartín, no Atocha. */
    @Test
    void getTrenesMapa_proximaParadaEsLaSiguienteSiYaHaDejadoAtrasLaMasCercana() {
        when(actualizador.getPosicionesEnVivo()).thenReturn(List.of(vehiculo("1000_C1_TEST", 40.4100, -3.6904)));
        assertEquals("Chamartín", unicoTren(controller.obtenerTrenesParaMapa()).get("proximaParada"));
    }

    /** El retraso de otro tren de la misma línea no se atribuye a este (antes se cogía el de la estación). */
    @Test
    void getTrenesMapa_noUsaElRetrasoDeOtroTren() {
        red.addViaje(new Viaje("1000_C1_OTRO", "R_C1", "SVC"));
        red.addParadaHorario(new ParadaHorario("1000_C1_OTRO", 28900, 28900, "18000", 1));
        red.addParadaHorario(new ParadaHorario("1000_C1_OTRO", 29800, 29800, "17000", 2));
        red.reemplazarRetrasos(Map.of("1000_C1_OTRO", List.of(RetrasoParada.deTodoElViaje(600))));
        when(actualizador.getPosicionesEnVivo()).thenReturn(List.of(vehiculo("1000_C1_TEST", 40.4393, -3.6866)));

        assertEquals(0, unicoTren(controller.obtenerTrenesParaMapa()).get("retrasoSegundos"));
    }

    /** US-024 criterios 3 y 4 / US-012 criterio 5: la hora es la de la última descarga, y es antigua a los 2 minutos. */
    @Test
    void getTrenesMapa_horaDeLaUltimaDescargaYAvisoDeDatosAntiguos() {
        when(actualizador.getPosicionesEnVivo()).thenReturn(List.of(vehiculo("1000_C1_TEST", 40.4393, -3.6866)));

        long hace30s = System.currentTimeMillis() - 30_000;
        when(actualizador.getUltimaDescargaPosicionesMs()).thenReturn(hace30s);
        Map<String, Object> reciente = controller.obtenerTrenesParaMapa();
        assertEquals(Instant.ofEpochMilli(hace30s).toString(), reciente.get("actualizado"));
        assertEquals(false, reciente.get("obsoleto"));

        long hace5min = System.currentTimeMillis() - 5 * 60_000;
        when(actualizador.getUltimaDescargaPosicionesMs()).thenReturn(hace5min);
        Map<String, Object> antigua = controller.obtenerTrenesParaMapa();
        assertEquals(Instant.ofEpochMilli(hace5min).toString(), antigua.get("actualizado"));
        assertEquals(true, antigua.get("obsoleto"));
    }

    /** TT-003.6: si Renfe manda la hora de sus datos, se enseña esa y no la de la descarga. */
    @Test
    void getTrenesMapa_usaLaHoraDeLosDatosDeRenfe() {
        when(actualizador.getPosicionesEnVivo()).thenReturn(List.of(vehiculo("1000_C1_TEST", 40.4393, -3.6866)));
        long recienDescargado = System.currentTimeMillis() - 5_000;
        Instant datosDeHace10min = Instant.ofEpochMilli(System.currentTimeMillis() - 10 * 60_000);
        when(actualizador.getUltimaDescargaPosicionesMs()).thenReturn(recienDescargado);
        when(actualizador.getHoraDatosPosiciones()).thenReturn(datosDeHace10min);

        Map<String, Object> res = controller.obtenerTrenesParaMapa();
        assertEquals(datosDeHace10min.toString(), res.get("actualizado"));
        assertEquals(Instant.ofEpochMilli(recienDescargado).toString(), res.get("descargado"));
        assertEquals(true, res.get("obsoleto"), "Renfe no ha renovado sus datos aunque la descarga sea reciente");
    }

    /** Sin ninguna descarga correcta todavía no hay hora: la web dice que no hay posiciones. */
    @Test
    void getTrenesMapa_sinDescargaCorrecta_sinHora() {
        when(actualizador.getPosicionesEnVivo()).thenReturn(List.of());
        when(actualizador.getUltimaDescargaPosicionesMs()).thenReturn(-1L);
        Map<String, Object> res = controller.obtenerTrenesParaMapa();
        assertNull(res.get("actualizado"));
        assertEquals(false, res.get("obsoleto"));
    }

    private static GtfsRtJsonDto.VehiclePosition vehiculo(String tripId, double lat, double lon) {
        GtfsRtJsonDto.Trip trip = new GtfsRtJsonDto.Trip();
        trip.setTripId(tripId);
        GtfsRtJsonDto.Position pos = new GtfsRtJsonDto.Position();
        pos.setLatitude(lat);
        pos.setLongitude(lon);
        GtfsRtJsonDto.VehiclePosition vp = new GtfsRtJsonDto.VehiclePosition();
        vp.setTrip(trip);
        vp.setPosition(pos);
        return vp;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> unicoTren(Map<String, Object> respuesta) {
        List<Map<String, Object>> trenes = (List<Map<String, Object>>) respuesta.get("trenes");
        assertEquals(1, trenes.size());
        return trenes.get(0);
    }
}