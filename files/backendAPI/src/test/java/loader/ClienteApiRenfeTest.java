package loader;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;

import modelo.AvisoOficial;
import modelo.GtfsRtJsonDto;
import modelo.Estacion;
import modelo.Linea;
import modelo.ParadaHorario;
import modelo.Viaje;
import repositorio.RedTransporte;

class ClienteApiRenfeTest {

    private static final String URL_POSICIONES = "https://renfe-pruebas.test/posiciones";
    private static final String URL_HORARIOS = "https://renfe-pruebas.test/horarios";
    private static final String FEED_VALIDO = """
            {"entity":[
              {"id":"valido","vehicle":{"trip":{"trip_id":"T1"},"position":{"latitude":40.4,"longitude":-3.7}}},
              {"id":"latitud_fuera","vehicle":{"position":{"latitude":95,"longitude":-3.7}}},
              {"id":"sin_longitud","vehicle":{"position":{"latitude":40.4}}},
              {"id":"sin_posicion","vehicle":{"trip":{"trip_id":"T2"}}}
            ]}
            """;

    @Test
    void publicaSoloPosicionesCompletasConCoordenadasValidas() {
        ClienteConServidor fixture = crearCliente();
        fixture.servidor.expect(requestTo(URL_POSICIONES))
                .andRespond(withSuccess(FEED_VALIDO, MediaType.APPLICATION_JSON));

        boolean actualizado = fixture.cliente.actualizarPosiciones(new RedTransporte());

        assertTrue(actualizado);
        List<GtfsRtJsonDto.VehiclePosition> posiciones = fixture.cliente.getPosicionesEnVivo();
        assertEquals(1, posiciones.size());
        assertEquals(40.4, posiciones.get(0).getPosition().getLatitude());
        assertEquals(-3.7, posiciones.get(0).getPosition().getLongitude());
        fixture.servidor.verify();
    }

    /** TT-003.6: la hora de los datos es la que manda Renfe (como texto, igual que su feed real). */
    @Test
    void guardaLaHoraDeLosDatosQueMandaRenfe() {
        ClienteConServidor fixture = crearCliente();
        String feed = """
                {"header":{"gtfsRealtimeVersion":"2.0","timestamp":"1796661104"},
                 "entity":[
                  {"id":"a","vehicle":{"trip":{"tripId":"T1"},"position":{"latitude":40.4,"longitude":-3.7},"timestamp":"1796661101"}},
                  {"id":"b","vehicle":{"trip":{"tripId":"T2"},"position":{"latitude":40.5,"longitude":-3.6},"timestamp":"1796661050"}}
                ]}
                """;
        fixture.servidor.expect(requestTo(URL_POSICIONES)).andRespond(withSuccess(feed, MediaType.APPLICATION_JSON));
        fixture.servidor.expect(requestTo(URL_POSICIONES))
                .andRespond(withSuccess("{\"header\":{\"timestamp\":\"1796661200\"},\"entity\":[]}", MediaType.APPLICATION_JSON));
        fixture.servidor.expect(requestTo(URL_POSICIONES)).andRespond(withServerError());

        assertTrue(fixture.cliente.actualizarPosiciones(new RedTransporte()));
        assertEquals(java.time.Instant.ofEpochSecond(1796661101L), fixture.cliente.getHoraDatosPosiciones(),
                "La posición más reciente de los trenes");
        assertTrue(fixture.cliente.actualizarPosiciones(new RedTransporte()));
        assertEquals(java.time.Instant.ofEpochSecond(1796661200L), fixture.cliente.getHoraDatosPosiciones(),
                "Sin trenes, la de la cabecera");
        assertFalse(fixture.cliente.actualizarPosiciones(new RedTransporte()));
        assertNull(fixture.cliente.getHoraDatosPosiciones());
        fixture.servidor.verify();
    }

    @Test
    void feedVacioEsValidoYEliminaLaListaAnterior() {
        ClienteConServidor fixture = crearCliente();
        fixture.servidor.expect(requestTo(URL_POSICIONES))
                .andRespond(withSuccess(FEED_VALIDO, MediaType.APPLICATION_JSON));
        fixture.servidor.expect(requestTo(URL_POSICIONES))
                .andRespond(withSuccess("{\"entity\":[]}", MediaType.APPLICATION_JSON));

        assertTrue(fixture.cliente.actualizarPosiciones(new RedTransporte()));
        assertTrue(fixture.cliente.actualizarPosiciones(new RedTransporte()));

        assertTrue(fixture.cliente.getPosicionesEnVivo().isEmpty());
        fixture.servidor.verify();
    }

    @Test
    void errorHttpDescartaPosicionesAnterioresParaNoMostrarlasComoActuales() {
        ClienteConServidor fixture = crearCliente();
        fixture.servidor.expect(requestTo(URL_POSICIONES))
                .andRespond(withSuccess(FEED_VALIDO, MediaType.APPLICATION_JSON));
        fixture.servidor.expect(requestTo(URL_POSICIONES)).andRespond(withServerError());

        assertTrue(fixture.cliente.actualizarPosiciones(new RedTransporte()));
        assertFalse(fixture.cliente.getPosicionesEnVivo().isEmpty());

        assertFalse(fixture.cliente.actualizarPosiciones(new RedTransporte()));
        assertTrue(fixture.cliente.getPosicionesEnVivo().isEmpty());
        fixture.servidor.verify();
    }

    @Test
    void jsonMalFormadoSeTrataComoFalloYNoConservaPosicionesAntiguas() {
        ClienteConServidor fixture = crearCliente();
        fixture.servidor.expect(requestTo(URL_POSICIONES))
                .andRespond(withSuccess(FEED_VALIDO, MediaType.APPLICATION_JSON));
        fixture.servidor.expect(requestTo(URL_POSICIONES))
                .andRespond(withSuccess("{json incorrecto", MediaType.APPLICATION_JSON));

        assertTrue(fixture.cliente.actualizarPosiciones(new RedTransporte()));
        assertFalse(fixture.cliente.actualizarPosiciones(new RedTransporte()));

        assertTrue(fixture.cliente.getPosicionesEnVivo().isEmpty());
        fixture.servidor.verify();
    }

    @Test
    void horariosGuardaRetrasosDeLlegadaYSalidaEnLaFechaStartDate() {
        ClienteConServidor fixture = crearCliente();
        ReflectionTestUtils.setField(fixture.cliente, "urlHorarios", URL_HORARIOS);
        fixture.servidor.expect(requestTo(URL_HORARIOS)).andRespond(withSuccess("""
                {"entity":[{"trip_update":{"trip":{"trip_id":"T1","start_date":"20261026"},
                  "stop_time_update":[
                    {"stop_id":"A","stop_sequence":1,"departure":{"delay":300}},
                    {"stop_id":"B","stop_sequence":2,"arrival":{"delay":420}}
                  ]}}]}
                """, MediaType.APPLICATION_JSON));
        RedTransporte red = new RedTransporte();
        red.addEstacion(new Estacion("A", "Origen", 40, -3));
        red.addEstacion(new Estacion("B", "Intercambio", 40, -3));
        red.addEstacion(new Estacion("C", "Destino", 40, -3));
        red.addLinea(new Linea("L1", "C1", "Prueba", "000000"));
        red.addViaje(new Viaje("T1", "L1", "SVC"));
        red.addParadaHorario(new ParadaHorario("T1", 8 * 3600, 8 * 3600, "A", 1));
        red.addParadaHorario(new ParadaHorario("T1", 8 * 3600 + 600, 8 * 3600 + 600, "B", 2));
        red.addParadaHorario(new ParadaHorario("T1", 8 * 3600 + 1200, 8 * 3600 + 1200, "C", 3));

        assertTrue(fixture.cliente.actualizarHorarios(red));
        red.setHorariosTiempoRealActivos(true);

        LocalDate fecha = LocalDate.of(2026, 10, 26);
        assertEquals(300, red.getRetrasoSalidaEnParada("T1", "A", fecha));
        assertEquals(420, red.getRetrasoLlegadaEnParada("T1", "B", fecha));
        assertEquals(420, red.getRetrasoLlegadaEnParada("T1", "C", fecha));
        assertEquals(0, red.getRetrasoSalidaEnParada("T1", "A", fecha.plusDays(1)));
        fixture.servidor.verify();
    }

    // --- Alertas (US-017): avisos oficiales con sus rutas y su hora de inicio ---

    private static final String URL_INCIDENCIAS = "https://renfe-pruebas.test/alertas";

    /**
     * Copia recortada del feed real de alertas de Renfe (gtfsrt.renfe.com/alerts.json, 27/11/2026):
     * claves en camelCase, rutas en informedEntity, inicio en activePeriod como texto y sin headerText.
     * Incluye un id repetido (el feed real lo hace) y un aviso que solo indica una estación.
     */
    private static final String FEED_ALERTAS = """
            {"header":{"gtfsRealtimeVersion":"2.0","timestamp":"1795790432"},"entity":[
              {"id":"AVISO_528848","alert":{
                "activePeriod":[{"start":"1795778460"}],
                "informedEntity":[{"routeId":"10T0007C3"},{"routeId":"10T0011C4"}],
                "descriptionText":{"translation":[{"text":"#MadC3 #MadC4 Debido a una acumulación de trenes en Atocha.","language":"es"}]}}},
              {"id":"AVISO_528848","alert":{
                "informedEntity":[{"routeId":"10T0007C3"}],
                "descriptionText":{"translation":[{"text":"Repetido","language":"es"}]}}},
              {"id":"AVISO_528900","alert":{
                "informedEntity":[{"stopId":"18000"}],
                "descriptionText":{"translation":[{"text":"Ascensor fuera de servicio","language":"es"}]}}}
            ]}
            """;

    /** Comprueba que se leen las rutas, estaciones, inicio y descripción de cada aviso, sin repetir ids. */
    @Test
    void alertas_leeRutasInicioYDescripcionSinRepetirAvisos() {
        ClienteConServidor fixture = crearCliente();
        fixture.servidor.expect(requestTo(URL_INCIDENCIAS))
                .andRespond(withSuccess(FEED_ALERTAS, MediaType.APPLICATION_JSON));
        RedTransporte red = new RedTransporte();

        assertTrue(fixture.cliente.actualizarIncidencias(red));

        List<AvisoOficial> avisos = red.getAvisosOficiales();
        assertEquals(2, avisos.size());
        AvisoOficial atocha = avisos.get(0);
        assertEquals("AVISO_528848", atocha.id());
        assertEquals(Set.of("10T0007C3", "10T0011C4"), atocha.routeIds());
        assertEquals(1795778460L, atocha.inicioEpoch());
        assertNull(atocha.titulo());
        assertEquals("#MadC3 #MadC4 Debido a una acumulación de trenes en Atocha.", atocha.descripcion());

        AvisoOficial ascensor = avisos.get(1);
        assertTrue(ascensor.routeIds().isEmpty());
        assertEquals(Set.of("18000"), ascensor.stopIds());
        assertNull(ascensor.inicioEpoch());
        fixture.servidor.verify();
    }

    /** Comprueba que si la descarga de alertas falla se devuelve false y no se tocan los avisos anteriores. */
    @Test
    void alertas_errorHttp_devuelveFalseYConservaLosAvisosAnteriores() {
        ClienteConServidor fixture = crearCliente();
        fixture.servidor.expect(requestTo(URL_INCIDENCIAS))
                .andRespond(withSuccess(FEED_ALERTAS, MediaType.APPLICATION_JSON));
        fixture.servidor.expect(requestTo(URL_INCIDENCIAS)).andRespond(withServerError());
        RedTransporte red = new RedTransporte();

        assertTrue(fixture.cliente.actualizarIncidencias(red));
        java.time.Instant primeraDescarga = red.getUltimaDescargaIncidencias();
        assertNotNull(primeraDescarga);
        assertFalse(fixture.cliente.actualizarIncidencias(red));

        assertEquals(2, red.getAvisosOficiales().size());
        // Una descarga fallida no cambia la hora de la última descarga correcta (US-031, criterio 5)
        assertEquals(primeraDescarga, red.getUltimaDescargaIncidencias());
        fixture.servidor.verify();
    }

    /** Crea un cliente de Renfe conectado a un servidor HTTP simulado; lo usan todos los tests de esta clase. */
    private static ClienteConServidor crearCliente() {
        RestTemplate restTemplate = new RestTemplate();
        MockRestServiceServer servidor = MockRestServiceServer.bindTo(restTemplate).build();
        ClienteApiRenfe cliente = new ClienteApiRenfe(restTemplate);
        ReflectionTestUtils.setField(cliente, "urlPosiciones", URL_POSICIONES);
        ReflectionTestUtils.setField(cliente, "urlIncidencias", URL_INCIDENCIAS);
        return new ClienteConServidor(cliente, servidor);
    }

    private record ClienteConServidor(ClienteApiRenfe cliente, MockRestServiceServer servidor) {}
}
