package com.backendapi.controlador;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import consultas.BuscadorEstaciones;
import consultas.ConsultaLlegadas;
import modelo.Estacion;
import modelo.Ruta;
import modelo.Linea;
import modelo.ParadaHorario;
import modelo.ServicioCalendario;
import modelo.Viaje;
import repositorio.RedTransporte;
import servicio.ServicioBuscadorRutas;

/**
 * Pruebas de integración de la capa web: mandan peticiones HTTP al controlador real,
 * que trabaja con una red y un buscador reales. Un servicio de prueba captura los datos
 * que el controlador le pasa, sin calcular rutas reales en estos casos.
 */
class RutasControllerIntegrationTest {

    private MockMvc http;
    private RedTransporte red;
    private ServicioRutasDePrueba servicioRutas;
    private Estacion atocha;
    private Estacion chamartin;

    /** Antes de cada prueba crea una aplicación pequeña y reproducible. */
    @BeforeEach
    void prepararAplicacionDePrueba() {
        // PREPARAR: red ficticia en memoria con estaciones para las peticiones.
        red = new RedTransporte();
        atocha = new Estacion("A", "Atocha", 40.0, -3.0);
        chamartin = new Estacion("C", "Chamartín", 40.5, -3.7);
        red.addEstacion(atocha);
        red.addEstacion(chamartin);
        red.addEstacion(new Estacion("S1", "San Blas", 40.4, -3.6));
        red.addEstacion(new Estacion("S2", "San Fernando", 40.3, -3.5));

        // Añadir un viaje pequeño para que el endpoint real de llegadas tenga datos que consultar.
        red.addLinea(new Linea("R1", "C1", "Línea de prueba", "000000"));
        red.addViaje(new Viaje("T1", "R1", "SERVICIO"));
        boolean[] diasActivos = new boolean[7];
        LocalDate fechaPrueba = LocalDate.of(2026, 10, 26); // lunes
        diasActivos[fechaPrueba.getDayOfWeek().getValue() - 1] = true;
        red.addServicioCalendario(new ServicioCalendario(
                "SERVICIO", diasActivos, fechaPrueba, fechaPrueba));
        red.addParadaHorario(new ParadaHorario("T1", 8 * 3600, 8 * 3600, "A", 1));
        red.addParadaHorario(new ParadaHorario("T1", 8 * 3600 + 1800, 8 * 3600 + 1800, "C", 2));

        // Usamos un servicio de prueba para registrar la entrada que recibe el controlador.
        servicioRutas = new ServicioRutasDePrueba(red);

        // Conectar el controlador real con el repositorio, buscador y consulta de llegadas reales.
        RutasController controlador = new RutasController(
                red,
                new BuscadorEstaciones(red),
                new ConsultaLlegadas(red),
                servicioRutas);

        // Crear un servidor HTTP simulado en memoria; no abre ningún puerto de red.
        http = MockMvcBuilders.standaloneSetup(controlador).build();
    }

    /** El endpoint busca estaciones con el buscador real e ignora las mayúsculas. */
    @Test
    void endpointEstacionesBuscaIgnorandoMayusculas() throws Exception {
        http.perform(get("/api/estaciones").param("nombre", "ATOCHA"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].nombre").value("Atocha"));
    }

    /** La API de sugerencias encuentra nombres parciales y corrige una errata de inserción. */
    @Test
    void endpointEstacionesDevuelveSugerenciasParcialesYConErratas() throws Exception {
        http.perform(get("/api/estaciones").param("nombre", "Ato"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].nombre").value("Atocha"));

        http.perform(get("/api/estaciones").param("nombre", "Atoca"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].nombre").value("Atocha"));
    }

    /** La búsqueda con erratas también funciona con nombres compuestos, como los del GTFS real. */
    @Test
    void endpointEncuentraErrataEnNombreCompuestoGtfs() throws Exception {
        red.addEstacion(new Estacion("GTFS-A", "Madrid-Atocha Cercanías", 40.0, -3.0));

        http.perform(get("/api/estaciones").param("nombre", "Atoca"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].nombre", hasItem("Madrid-Atocha Cercanías")));
    }

    /** La petición HTTP consulta el horario real de prueba y serializa los datos de llegada. */
    @Test
    void endpointLlegadasDevuelveTrenProgramado() throws Exception {
        http.perform(get("/api/estaciones/A/llegadas")
                .param("desde", "2026-10-26T07:59:00")
                .param("max", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].linea").value("C1"))
                .andExpect(jsonPath("$[0].destino").value("Chamartín"))
                .andExpect(jsonPath("$[0].horaPlanificada").value("08:00:00"))
                .andExpect(jsonPath("$[0].horaEstimada").value("08:00:00"))
                .andExpect(jsonPath("$[0].estado").value("EN_HORA"))
                .andExpect(jsonPath("$[0].esTiempoReal").value(false));
    }

    /**
     * US-025: con retraso en tiempo real, la hora planificada es la del horario y la estimada le suma
     * el retraso (antes la planificada ya llevaba el retraso y la estimada lo sumaba dos veces).
     */
    @Test
    void endpointLlegadasConRetrasoSeparaHoraPlanificadaYEstimada() throws Exception {
        red.setHorariosTiempoRealActivos(true);
        red.reemplazarRetrasos(java.util.Map.of("T1", List.of(modelo.RetrasoParada.deTodoElViaje(300))));

        http.perform(get("/api/estaciones/A/llegadas").param("desde", "2026-10-26T07:59:00"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].horaPlanificada").value("08:00:00"))
                .andExpect(jsonPath("$[0].horaEstimada").value("08:05:00"))
                .andExpect(jsonPath("$[0].retrasoMinutos").value(5))
                .andExpect(jsonPath("$[0].estado").value("CON_RETRASO"))
                .andExpect(jsonPath("$[0].esTiempoReal").value(true));
    }

    /** US-025, criterio 3: si el feed funciona pero no trae datos de este tren, la llegada es de horario previsto. */
    @Test
    void endpointLlegadasSinDatosDelTrenNoEsTiempoReal() throws Exception {
        red.setHorariosTiempoRealActivos(true);
        red.reemplazarRetrasos(java.util.Map.of("OTRO-TREN", List.of(modelo.RetrasoParada.deTodoElViaje(300))));

        http.perform(get("/api/estaciones/A/llegadas").param("desde", "2026-10-26T07:59:00"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].esTiempoReal").value(false))
                .andExpect(jsonPath("$[0].retrasoMinutos").value(0));
    }

    /** US-025, criterios 1 a 4: el detalle trae nombre, ubicación, líneas, llegadas y horas de los datos. */
    @Test
    void endpointDetalleEstacionDevuelveDatosYLlegadas() throws Exception {
        http.perform(get("/api/estaciones/A/detalle").param("desde", "2026-10-26T07:59:00"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value("A"))
                .andExpect(jsonPath("$.nombre").value("Atocha"))
                .andExpect(jsonPath("$.latitud").value(40.0))
                .andExpect(jsonPath("$.longitud").value(-3.0))
                .andExpect(jsonPath("$.lineas[0]").value("C1"))
                .andExpect(jsonPath("$.llegadas[0].destino").value("Chamartín"))
                .andExpect(jsonPath("$.llegadas[0].esTiempoReal").value(false))
                .andExpect(jsonPath("$.consultadoEn").exists())
                .andExpect(jsonPath("$.tiempoRealActivo").value(false))
                .andExpect(jsonPath("$.motivoSinLlegadas").doesNotExist());
    }

    /** US-025: una estación que no existe responde 404. */
    @Test
    void endpointDetalleEstacionInexistenteRespondeNotFound() throws Exception {
        http.perform(get("/api/estaciones/NO-EXISTE/detalle"))
                .andExpect(status().isNotFound());
    }

    /** US-025, criterio 7: si los horarios no cubren la fecha, se explica que faltan datos. */
    @Test
    void endpointDetalleSinHorariosVigentesExplicaFaltaDeDatos() throws Exception {
        http.perform(get("/api/estaciones/A/detalle").param("desde", "2026-12-01T08:00:00"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.llegadas").isEmpty())
                .andExpect(jsonPath("$.motivoSinLlegadas").value("HORARIOS_NO_VIGENTES"))
                .andExpect(jsonPath("$.causaSinLlegadas").value("SIN_DATOS"))
                .andExpect(jsonPath("$.mensajeSinLlegadas").isNotEmpty());
    }

    /** US-025, criterio 7: una estación sin trenes en los horarios cargados también es falta de datos. */
    @Test
    void endpointDetalleEstacionSinHorariosExplicaFaltaDeDatos() throws Exception {
        http.perform(get("/api/estaciones/S1/detalle").param("desde", "2026-10-26T07:00:00"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.motivoSinLlegadas").value("ESTACION_SIN_HORARIOS"))
                .andExpect(jsonPath("$.causaSinLlegadas").value("SIN_DATOS"));
    }

    /** US-025, criterio 7: si ya no quedan trenes ese día, se explica que no hay servicio. */
    @Test
    void endpointDetalleSinTrenesProximosExplicaQueNoHayServicio() throws Exception {
        http.perform(get("/api/estaciones/A/detalle").param("desde", "2026-10-26T09:00:00"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.llegadas").isEmpty())
                .andExpect(jsonPath("$.motivoSinLlegadas").value("SIN_TRENES_PROXIMOS"))
                .andExpect(jsonPath("$.causaSinLlegadas").value("SIN_SERVICIO"));
    }

    /** US-025, criterio 7: si se filtra por una línea que no para en la estación, se dice así. */
    @Test
    void endpointDetalleConLineaQueNoParaLoExplica() throws Exception {
        http.perform(get("/api/estaciones/A/detalle")
                .param("desde", "2026-10-26T07:00:00")
                .param("linea", "C5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.motivoSinLlegadas").value("LINEA_NO_PASA"))
                .andExpect(jsonPath("$.causaSinLlegadas").value("SIN_SERVICIO"));
    }

    /** Si no hay coincidencias, la API responde 200 con una lista JSON vacía. */
    @Test
    void endpointEstacionesDevuelveListaVaciaSiNoHayCoincidencias() throws Exception {
        http.perform(get("/api/estaciones").param("nombre", "Barcelona"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isEmpty());
    }

    /** El controlador no debe escoger arbitrariamente entre dos estaciones llamadas San... */
    @Test
    void endpointRutasRespondeBadRequestParaOrigenAmbiguo() throws Exception {
        http.perform(get("/api/rutas")
                .param("origen", "San")
                .param("destino", "Atocha")
                .param("salida", "2026-10-26T07:00:00"))
                .andExpect(status().isBadRequest());
        assertEquals(null, servicioRutas.ultimoOrigen);
    }

    /** Si no existe el origen, la API responde 404 y no intenta buscar la ruta. */
    @Test
    void endpointRutasRespondeNotFoundParaEstacionInexistente() throws Exception {
        http.perform(get("/api/rutas")
                .param("origen", "Barcelona")
                .param("destino", "Atocha")
                .param("salida", "2026-10-26T07:00:00"))
                .andExpect(status().isNotFound());
        assertEquals(null, servicioRutas.ultimoOrigen);
    }

    /** La petición HTTP debe resolver nombres y fecha y pasarlos al servicio de rutas. */
    @Test
    void endpointRutasPasaEstacionesYHoraAlServicio() throws Exception {
        LocalDateTime salida = LocalDateTime.of(2026, 10, 26, 7, 0);

        http.perform(get("/api/rutas")
                .param("origen", "ATOCHA")
                .param("destino", "chamartin")
                .param("salida", "2026-10-26T07:00:00"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isEmpty());

        assertEquals(atocha, servicioRutas.ultimoOrigen);
        assertEquals(chamartin, servicioRutas.ultimoDestino);
        assertEquals(salida, servicioRutas.ultimaSalida);
    }

    @Test
    void endpointRutasPasaElLimiteAlServicioCuandoElModoEsLlegada() throws Exception {
        LocalDateTime limite = LocalDateTime.of(2026, 10, 26, 8, 30);

        http.perform(get("/api/rutas")
                .param("origen", "Atocha")
                .param("destino", "Chamartín")
                .param("salida", "2026-10-26T08:30:00")
                .param("modo", "llegada"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isEmpty());

        assertEquals(atocha, servicioRutas.ultimoOrigen);
        assertEquals(chamartin, servicioRutas.ultimoDestino);
        assertEquals(limite, servicioRutas.ultimaSalida);
        assertEquals(true, servicioRutas.ultimaBusquedaLlegada);
    }

    /** US-027: los datos del título viajan en la petición y una caducidad mal escrita da 400. */
    @Test
    void endpointRutasAceptaLosDatosDelTituloYRechazaCaducidadMalEscrita() throws Exception {
        http.perform(get("/api/rutas")
                .param("origen", "Atocha")
                .param("destino", "Chamartín")
                .param("salida", "2026-10-26T07:00:00")
                .param("titulo", "ABONO_TRANSPORTES")
                .param("zonaAbono", "A")
                .param("caducidadTitulo", "2026-12-31"))
                .andExpect(status().isOk());
        assertEquals(atocha, servicioRutas.ultimoOrigen);

        http.perform(get("/api/rutas")
                .param("origen", "Atocha")
                .param("destino", "Chamartín")
                .param("titulo", "ABONO_TRANSPORTES")
                .param("caducidadTitulo", "31/12/2026"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void endpointRutasRechazaModoHorarioDesconocido() throws Exception {
        http.perform(get("/api/rutas")
                .param("origen", "Atocha")
                .param("destino", "Chamartín")
                .param("modo", "aleatorio"))
                .andExpect(status().isBadRequest());
    }

    /** La petición HTTP recorre también el algoritmo real y devuelve una ruta con trenes de prueba. */
    @Test
    void endpointRutasEncuentraUnTrenDirectoDePrincipioAFin() throws Exception {
        ServicioBuscadorRutas buscadorReal = new ServicioBuscadorRutas(red);
        RutasController controladorReal = new RutasController(
                red,
                new BuscadorEstaciones(red),
                new ConsultaLlegadas(red),
                buscadorReal);
        MockMvc httpConBuscadorReal = MockMvcBuilders.standaloneSetup(controladorReal).build();

        httpConBuscadorReal.perform(get("/api/rutas")
                .param("origen", "Atocha")
                .param("destino", "Chamartín")
                .param("salida", "2026-10-26T07:00:00"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].tramos.length()").value(1))
                .andExpect(jsonPath("$[0].tramos[0].linea.shortName").value("C1"))
                // US-022: datos que la web necesita para pintar cada tramo y comparar alternativas
                .andExpect(jsonPath("$[0].tramos[0].sentido").value("Chamartín"))
                .andExpect(jsonPath("$[0].tramos[0].tiempoReal").value(false))
                .andExpect(jsonPath("$[0].tramos[0].tramoAPie").value(false))
                .andExpect(jsonPath("$[0].tramos[0].paradasIntermedias").isEmpty())
                .andExpect(jsonPath("$[0].minutosAPie").value(0))
                .andExpect(jsonPath("$[0].ultimaActualizacionTiempoReal").doesNotExist());
    }

    /** US-022: si no hay ruta, el endpoint del motivo explica por qué con los mismos parámetros. */
    @Test
    void endpointMotivoSinRutaExplicaPorQueNoHayRuta() throws Exception {
        http.perform(get("/api/rutas/motivo-sin-ruta")
                .param("origen", "Atocha")
                .param("destino", "San Blas")
                .param("salida", "2026-10-26T07:00:00"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.motivo").value("SIN_CONEXION"))
                .andExpect(jsonPath("$.mensaje").isNotEmpty());

        http.perform(get("/api/rutas/motivo-sin-ruta")
                .param("origen", "Atocha")
                .param("destino", "Chamartín")
                .param("salida", "2026-10-26T23:00:00"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.motivo").value("SIN_TRENES_A_ESA_HORA"));
    }

    @Test
    void endpointMotivoSinRutaProponeLaPrimeraSalidaRealDisponible() throws Exception {
        LocalDate fechaServicio = LocalDate.of(2026, 10, 29);
        boolean[] diasActivos = new boolean[7];
        diasActivos[fechaServicio.getDayOfWeek().getValue() - 1] = true;
        red.addViaje(new Viaje("T2", "R1", "SERVICIO_JUEVES"));
        red.addServicioCalendario(new ServicioCalendario("SERVICIO_JUEVES", diasActivos,
                fechaServicio, fechaServicio));
        red.addParadaHorario(new ParadaHorario("T2", 8 * 3600, 8 * 3600, "A", 1));
        red.addParadaHorario(new ParadaHorario("T2", 8 * 3600 + 1800, 8 * 3600 + 1800, "C", 2));

        RutasController controladorReal = new RutasController(
                red, new BuscadorEstaciones(red), new ConsultaLlegadas(red), new ServicioBuscadorRutas(red));
        MockMvc httpReal = MockMvcBuilders.standaloneSetup(controladorReal).build();

        httpReal.perform(get("/api/rutas/motivo-sin-ruta")
                .param("origen", "Atocha")
                .param("destino", "Chamartín")
                .param("salida", "2026-10-26T23:00:00"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.motivo").value("SIN_TRENES_A_ESA_HORA"))
                .andExpect(jsonPath("$.primeraSalidaDisponible").value("2026-10-29T08:00:00"));
    }

    /** US-022: una estación que no existe en el motivo sin ruta responde 404, como en /rutas. */
    @Test
    void endpointMotivoSinRutaConEstacionInexistenteRespondeNotFound() throws Exception {
        http.perform(get("/api/rutas/motivo-sin-ruta")
                .param("origen", "Atocha")
                .param("destino", "Xyzzy"))
                .andExpect(status().isNotFound());
    }
    /** Una fecha mal formada debe producir HTTP 400 antes de buscar la ruta. */
    @Test
    void endpointRutasRechazaFechaConFormatoIncorrecto() throws Exception {
        http.perform(get("/api/rutas")
                .param("origen", "Atocha")
                .param("destino", "Chamartín")
                .param("salida", "mañana"))
                .andExpect(status().isBadRequest());
        assertEquals(null, servicioRutas.ultimoOrigen);
    }

    /** Una línea que no existe produce HTTP 404. */
    @Test
    void endpointLineaInexistenteRespondeNotFound() throws Exception {
        http.perform(get("/api/lineas/C99/estaciones"))
                .andExpect(status().isNotFound());
    }
    
    /** Sin actualizador en tiempo real, /api/trenes/mapa responde 200 con lista vacía. */
    @Test
    void endpointTrenesMapaSinActualizadorDevuelveListaVacia() throws Exception {
        http.perform(get("/api/trenes/mapa"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.disponible").value(false))
                .andExpect(jsonPath("$.trenes").isEmpty());
    }

    /** Con posiciones GPS activas, /api/trenes/mapa sitúa cada tren en el tramo y calcula su progreso. */
    @Test
    void endpointTrenesMapaSituaTrenEnTramoConCoordenadasGps() throws Exception {
        com.backendapi.ActualizadorTiempoReal actualizadorMock =
                org.mockito.Mockito.mock(com.backendapi.ActualizadorTiempoReal.class);

        modelo.GtfsRtJsonDto.Trip trip = new modelo.GtfsRtJsonDto.Trip();
        trip.setTripId("1000_C1_TEST");

        modelo.GtfsRtJsonDto.Position pos = new modelo.GtfsRtJsonDto.Position();
        pos.setLatitude(40.25);   // Punto intermedio entre Atocha (40.0) y Chamartín (40.5)
        pos.setLongitude(-3.35);

        modelo.GtfsRtJsonDto.VehiclePosition vp = new modelo.GtfsRtJsonDto.VehiclePosition();
        vp.setTrip(trip);
        vp.setPosition(pos);

        org.mockito.Mockito.when(actualizadorMock.getPosicionesEnVivo()).thenReturn(List.of(vp));

        RutasController controladorConMapa = new RutasController(
                red,
                new BuscadorEstaciones(red),
                new ConsultaLlegadas(red),
                servicioRutas,
                actualizadorMock);
        MockMvc httpConMapa = MockMvcBuilders.standaloneSetup(controladorConMapa).build();

        httpConMapa.perform(get("/api/trenes/mapa"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.disponible").value(true))
                .andExpect(jsonPath("$.trenes.length()").value(1))
                .andExpect(jsonPath("$.trenes[0].linea").value("C1"))
                .andExpect(jsonPath("$.trenes[0].desde").value("A"))
                .andExpect(jsonPath("$.trenes[0].hasta").value("C"));
    }

    /**
     * El feed de posiciones de Renfe es nacional: un tren de Sevilla ("30…") no debe aparecer en el
     * mapa de Madrid aunque se le pueda asignar la estación de Madrid más cercana.
     */
    @Test
    void endpointTrenesMapaIgnoraTrenesDeOtrosNucleos() throws Exception {
        com.backendapi.ActualizadorTiempoReal actualizadorMock =
                org.mockito.Mockito.mock(com.backendapi.ActualizadorTiempoReal.class);

        modelo.GtfsRtJsonDto.Trip tripMadrid = new modelo.GtfsRtJsonDto.Trip();
        tripMadrid.setTripId("1000_C1_TEST");
        modelo.GtfsRtJsonDto.Position posMadrid = new modelo.GtfsRtJsonDto.Position();
        posMadrid.setLatitude(40.25);
        posMadrid.setLongitude(-3.35);
        modelo.GtfsRtJsonDto.VehiclePosition deMadrid = new modelo.GtfsRtJsonDto.VehiclePosition();
        deMadrid.setTrip(tripMadrid);
        deMadrid.setPosition(posMadrid);

        modelo.GtfsRtJsonDto.Trip tripSevilla = new modelo.GtfsRtJsonDto.Trip();
        tripSevilla.setTripId("3032D18779C1");
        modelo.GtfsRtJsonDto.Position posSevilla = new modelo.GtfsRtJsonDto.Position();
        posSevilla.setLatitude(37.39);
        posSevilla.setLongitude(-5.98);
        modelo.GtfsRtJsonDto.VehiclePosition deSevilla = new modelo.GtfsRtJsonDto.VehiclePosition();
        deSevilla.setTrip(tripSevilla);
        deSevilla.setPosition(posSevilla);

        org.mockito.Mockito.when(actualizadorMock.getPosicionesEnVivo()).thenReturn(List.of(deMadrid, deSevilla));

        RutasController controladorConMapa = new RutasController(
                red,
                new BuscadorEstaciones(red),
                new ConsultaLlegadas(red),
                servicioRutas,
                actualizadorMock);
        MockMvc httpConMapa = MockMvcBuilders.standaloneSetup(controladorConMapa).build();

        httpConMapa.perform(get("/api/trenes/mapa"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.trenes.length()").value(1))
                .andExpect(jsonPath("$.trenes[0].tripId").value("1000_C1_TEST"));
    }

    /** Implementación de prueba que guarda las entradas y responde con cero rutas. */
    private static class ServicioRutasDePrueba extends ServicioBuscadorRutas {
        private Estacion ultimoOrigen;
        private Estacion ultimoDestino;
        private LocalDateTime ultimaSalida;
        private boolean ultimaBusquedaLlegada;

        private ServicioRutasDePrueba(RedTransporte red) {
            super(red);
        }

        @Override
        public List<Ruta> buscarRutas(Estacion origen, Estacion destino, LocalDateTime salida) {
            ultimoOrigen = origen;
            ultimoDestino = destino;
            ultimaSalida = salida;
            ultimaBusquedaLlegada = false;
            return List.of();
        }

        @Override
        public List<Ruta> buscarRutasLlegadaAntes(Estacion origen, Estacion destino, LocalDateTime limiteLlegada) {
            ultimoOrigen = origen;
            ultimoDestino = destino;
            ultimaSalida = limiteLlegada;
            ultimaBusquedaLlegada = true;
            return List.of();
        }
    }
}



