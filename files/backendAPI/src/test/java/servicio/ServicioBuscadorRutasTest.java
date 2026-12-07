package servicio;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

import modelo.Estacion;
import modelo.Linea;
import modelo.MotivoSinRuta;
import modelo.ParadaHorario;
import modelo.RetrasoParada;
import modelo.ServicioCalendario;
import modelo.Transbordo;
import modelo.Viaje;
import repositorio.RedTransporte;

class ServicioBuscadorRutasTest {

    /** Las búsquedas simultáneas durante la construcción inicial deben observar el índice completo. */
    @Test
    void construyeIndiceDeRutasDeFormaSeguraParaLlamadasConcurrentes() throws Exception {
        RedTransporte red = crearRedDirecta();
        ServicioBuscadorRutas buscador = new ServicioBuscadorRutas(red);
        int cantidad = 32;
        CountDownLatch salida = new CountDownLatch(1);
        ExecutorService ejecutores = Executors.newFixedThreadPool(8);
        try {
            List<Future<Integer>> resultados = new ArrayList<>();
            for (int i = 0; i < cantidad; i++) {
                resultados.add(ejecutores.submit(() -> {
                    salida.await();
                    return buscador.buscarRutas(red.getEstacion("A"), red.getEstacion("B"),
                            LocalDateTime.of(2026, 10, 26, 7, 0)).size();
                }));
            }
            salida.countDown();
            for (Future<Integer> resultado : resultados) {
                assertEquals(1, resultado.get(3, TimeUnit.SECONDS));
            }
        } finally {
            ejecutores.shutdownNow();
        }
    }

    /** La misma estación como origen y destino no produce una ruta vacía engañosa. */
    @Test
    void devuelveListaVaciaCuandoOrigenYDestinoSonLaMismaEstacion() {
        RedTransporte red = crearRedDirecta();
        ServicioBuscadorRutas buscador = new ServicioBuscadorRutas(red);

        assertTrue(buscador.buscarRutas(red.getEstacion("A"), red.getEstacion("A"),
                LocalDateTime.of(2026, 10, 26, 7, 0)).isEmpty());
    }

    /** Una ruta con dos líneas debe respetar el orden de los trenes y completar el transbordo. */
    @Test
    void encuentraRutaDeDosTrenesConTransbordoProgramado() {
        RedTransporte red = new RedTransporte();
        red.addEstacion(new Estacion("A", "Origen", 40.0, -3.0));
        red.addEstacion(new Estacion("B", "Intercambio", 40.1, -3.1));
        red.addEstacion(new Estacion("C", "Destino", 40.2, -3.2));
        red.addLinea(new Linea("1001", "C1", "Primera", "000000"));
        red.addLinea(new Linea("1002", "C2", "Segunda", "000000"));
        red.addViaje(new Viaje("T1", "1001", "SVC"));
        red.addViaje(new Viaje("T2", "1002", "SVC"));
        LocalDate lunes = LocalDate.of(2026, 10, 26);
        boolean[] dias = new boolean[7];
        dias[0] = true;
        red.addServicioCalendario(new ServicioCalendario("SVC", dias, lunes, lunes));
        red.addParadaHorario(new ParadaHorario("T1", 8 * 3600, 8 * 3600, "A", 1));
        red.addParadaHorario(new ParadaHorario("T1", 8 * 3600 + 20 * 60, 8 * 3600 + 20 * 60, "B", 2));
        red.addParadaHorario(new ParadaHorario("T2", 8 * 3600 + 25 * 60, 8 * 3600 + 25 * 60, "B", 1));
        red.addParadaHorario(new ParadaHorario("T2", 8 * 3600 + 45 * 60, 8 * 3600 + 45 * 60, "C", 2));

        var rutas = new ServicioBuscadorRutas(red).buscarRutas(red.getEstacion("A"), red.getEstacion("C"),
                LocalDateTime.of(2026, 10, 26, 7, 0));

        assertEquals(1, rutas.size());
        assertEquals(2, rutas.get(0).getTramos().size());
        assertEquals("C1", rutas.get(0).getTramos().get(0).getLinea().getShortName());
        assertEquals("C2", rutas.get(0).getTramos().get(1).getLinea().getShortName());
        assertEquals(LocalDateTime.of(2026, 10, 26, 8, 45), rutas.get(0).getFechaHoraLlegada());
    }

    /** La API puede hacer viable un tren que ya salió según el GTFS, y la ruta muestra sus horas reales. */
    @Test
    void aplicaRetrasosRenfeAlSeleccionarElTrenYMostrarLaRuta() {
        RedTransporte red = crearRedDirecta();
        LocalDate dia = LocalDate.of(2026, 10, 26);
        red.reemplazarRetrasosPorFecha(Map.of(dia, Map.of("T1", List.of(
                new RetrasoParada("A", 1, null, null, 300),
                new RetrasoParada("B", 2, null, 300, null)))));
        red.setHorariosTiempoRealActivos(true);

        var rutas = new ServicioBuscadorRutas(red).buscarRutas(red.getEstacion("A"), red.getEstacion("B"),
                LocalDateTime.of(2026, 10, 26, 8, 2));

        assertEquals(1, rutas.size());
        assertEquals(LocalDateTime.of(2026, 10, 26, 8, 5), rutas.get(0).getTramos().get(0).getFechaHoraSalida());
        assertEquals(LocalDateTime.of(2026, 10, 26, 8, 35), rutas.get(0).getFechaHoraLlegada());
    }

    /** Un retraso de llegada invalida el enlace GTFS; un retraso del siguiente tren puede rescatarlo. */
    @Test
    void usaHorasRealesParaDecidirSiSeLlegaAlTransbordo() {
        LocalDate dia = LocalDate.of(2026, 10, 26);
        RedTransporte red = crearRedConTransbordo(8 * 3600 + 25 * 60, null);
        red.reemplazarRetrasosPorFecha(Map.of(dia, Map.of("T1", List.of(
                new RetrasoParada("B", 2, null, 300, null)))));
        red.setHorariosTiempoRealActivos(true);

        assertTrue(new ServicioBuscadorRutas(red).buscarRutas(red.getEstacion("A"), red.getEstacion("C"),
                LocalDateTime.of(2026, 10, 26, 7, 0)).isEmpty());

        red.reemplazarRetrasosPorFecha(Map.of(dia, Map.of(
                "T1", List.of(new RetrasoParada("B", 2, null, 300, null)),
                "T2", List.of(new RetrasoParada("B", 1, null, null, 180)))));
        var rutas = new ServicioBuscadorRutas(red).buscarRutas(red.getEstacion("A"), red.getEstacion("C"),
                LocalDateTime.of(2026, 10, 26, 7, 0));

        assertEquals(1, rutas.size());
        assertEquals(LocalDateTime.of(2026, 10, 26, 8, 28), rutas.get(0).getTramos().get(1).getFechaHoraSalida());
        assertEquals(LocalDateTime.of(2026, 10, 26, 8, 48), rutas.get(0).getFechaHoraLlegada());
    }

    /** Los datos de un start_date no deben cambiar rutas del mismo trip_id en otro día. */
    @Test
    void noAplicaRetrasosRenfeAUnaFechaDeServicioDistinta() {
        RedTransporte red = crearRedDirecta();
        red.reemplazarRetrasosPorFecha(Map.of(LocalDate.of(2026, 10, 25), Map.of("T1", List.of(
                new RetrasoParada("A", 1, null, null, 300)))));
        red.setHorariosTiempoRealActivos(true);

        assertTrue(new ServicioBuscadorRutas(red).buscarRutas(red.getEstacion("A"), red.getEstacion("B"),
                LocalDateTime.of(2026, 10, 26, 8, 2)).isEmpty());
    }

    @Test
    void llegarAntesDeEligeLaSalidaMasTardiaQueCumpleElLimite() {
        RedTransporte red = new RedTransporte();
        red.addEstacion(new Estacion("A", "Origen", 40, -3));
        red.addEstacion(new Estacion("B", "Destino", 40, -3));
        red.addLinea(new Linea("1001", "C1", "Prueba", "000000"));
        for (String viaje : List.of("T1", "T2")) red.addViaje(new Viaje(viaje, "1001", "SVC"));
        LocalDate dia = LocalDate.of(2026, 10, 26);
        boolean[] dias = new boolean[7];
        dias[dia.getDayOfWeek().getValue() - 1] = true;
        red.addServicioCalendario(new ServicioCalendario("SVC", dias, dia, dia));
        red.addParadaHorario(new ParadaHorario("T1", 8 * 3600, 8 * 3600, "A", 1));
        red.addParadaHorario(new ParadaHorario("T1", 8 * 3600 + 30 * 60, 8 * 3600 + 30 * 60, "B", 2));
        red.addParadaHorario(new ParadaHorario("T2", 8 * 3600 + 10 * 60, 8 * 3600 + 10 * 60, "A", 1));
        red.addParadaHorario(new ParadaHorario("T2", 8 * 3600 + 40 * 60, 8 * 3600 + 40 * 60, "B", 2));

        var rutas = new ServicioBuscadorRutas(red).buscarRutasLlegadaAntes(red.getEstacion("A"), red.getEstacion("B"),
                LocalDateTime.of(2026, 10, 26, 8, 45));

        assertEquals(1, rutas.size());
        assertEquals(LocalDateTime.of(2026, 10, 26, 8, 10), rutas.get(0).getTramos().get(0).getFechaHoraSalida());
        assertEquals(LocalDateTime.of(2026, 10, 26, 8, 40), rutas.get(0).getFechaHoraLlegada());
    }

    /** Una línea que solo circula de madrugada no debe ocultar el tren cercano a la hora pedida (US-011). */
    @Test
    void llegarAntesDeNoOfreceSoloElTrenDeMadrugada() {
        RedTransporte red = new RedTransporte();
        red.addEstacion(new Estacion("A", "Origen", 40, -3));
        red.addEstacion(new Estacion("B", "Destino", 40, -3));
        red.addLinea(new Linea("1001", "C1", "Prueba", "000000"));
        red.addLinea(new Linea("1002", "C2", "Madrugada", "000000"));
        red.addViaje(new Viaje("T1", "1001", "SVC"));
        red.addViaje(new Viaje("T2", "1002", "SVC"));
        LocalDate dia = LocalDate.of(2026, 10, 26);
        boolean[] dias = new boolean[7];
        dias[dia.getDayOfWeek().getValue() - 1] = true;
        red.addServicioCalendario(new ServicioCalendario("SVC", dias, dia, dia));
        red.addParadaHorario(new ParadaHorario("T1", 8 * 3600, 8 * 3600, "A", 1));
        red.addParadaHorario(new ParadaHorario("T1", 8 * 3600 + 30 * 60, 8 * 3600 + 30 * 60, "B", 2));
        red.addParadaHorario(new ParadaHorario("T2", 20 * 60, 20 * 60, "A", 1));
        red.addParadaHorario(new ParadaHorario("T2", 40 * 60, 40 * 60, "B", 2));

        var rutas = new ServicioBuscadorRutas(red).buscarRutasLlegadaAntes(red.getEstacion("A"), red.getEstacion("B"),
                LocalDateTime.of(2026, 10, 26, 9, 0));

        assertEquals(1, rutas.size());
        assertEquals(LocalDateTime.of(2026, 10, 26, 8, 0), rutas.get(0).getFechaHoraSalida());
    }

    @Test
    void primeraSalidaDisponibleEncuentraElPrimerServicioPosteriorAlHorizonteDeBusqueda() {
        RedTransporte red = new RedTransporte();
        red.addEstacion(new Estacion("A", "Origen", 40, -3));
        red.addEstacion(new Estacion("B", "Destino", 40, -3));
        red.addLinea(new Linea("1001", "C1", "Prueba", "000000"));
        red.addViaje(new Viaje("T1", "1001", "SVC"));
        LocalDate primeraFechaConServicio = LocalDate.of(2026, 10, 29);
        boolean[] dias = new boolean[7];
        dias[primeraFechaConServicio.getDayOfWeek().getValue() - 1] = true;
        red.addServicioCalendario(new ServicioCalendario("SVC", dias, primeraFechaConServicio,
                primeraFechaConServicio));
        red.addParadaHorario(new ParadaHorario("T1", 8 * 3600, 8 * 3600, "A", 1));
        red.addParadaHorario(new ParadaHorario("T1", 8 * 3600 + 30 * 60, 8 * 3600 + 30 * 60, "B", 2));

        LocalDateTime primeraSalida = new ServicioBuscadorRutas(red).buscarPrimeraSalidaDisponible(
                red.getEstacion("A"), red.getEstacion("B"), LocalDateTime.of(2026, 10, 26, 23, 0));

        assertEquals(LocalDateTime.of(2026, 10, 29, 8, 0), primeraSalida);
    }

    @Test
    void llegarAntesDeDescartaUnTrenQueElRetrasoRenfeHaceLlegarTarde() {
        RedTransporte red = new RedTransporte();
        red.addEstacion(new Estacion("A", "Origen", 40, -3));
        red.addEstacion(new Estacion("B", "Destino", 40, -3));
        red.addLinea(new Linea("1001", "C1", "Prueba", "000000"));
        for (String viaje : List.of("T1", "T2", "T3")) red.addViaje(new Viaje(viaje, "1001", "SVC"));
        LocalDate dia = LocalDate.of(2026, 10, 26);
        boolean[] dias = new boolean[7];
        dias[dia.getDayOfWeek().getValue() - 1] = true;
        red.addServicioCalendario(new ServicioCalendario("SVC", dias, dia, dia));
        red.addParadaHorario(new ParadaHorario("T1", 7 * 3600 + 50 * 60, 7 * 3600 + 50 * 60, "A", 1));
        red.addParadaHorario(new ParadaHorario("T1", 8 * 3600 + 15 * 60, 8 * 3600 + 15 * 60, "B", 2));
        red.addParadaHorario(new ParadaHorario("T2", 8 * 3600, 8 * 3600, "A", 1));
        red.addParadaHorario(new ParadaHorario("T2", 8 * 3600 + 30 * 60, 8 * 3600 + 30 * 60, "B", 2));
        red.addParadaHorario(new ParadaHorario("T3", 8 * 3600 + 15 * 60, 8 * 3600 + 15 * 60, "A", 1));
        red.addParadaHorario(new ParadaHorario("T3", 8 * 3600 + 35 * 60, 8 * 3600 + 35 * 60, "B", 2));
        red.reemplazarRetrasosPorFecha(Map.of(dia, Map.of("T3", List.of(
                new RetrasoParada("B", 2, null, 600, null)))));
        red.setHorariosTiempoRealActivos(true);

        var rutas = new ServicioBuscadorRutas(red).buscarRutasLlegadaAntes(red.getEstacion("A"), red.getEstacion("B"),
                LocalDateTime.of(2026, 10, 26, 8, 42));

        assertEquals(1, rutas.size());
        assertEquals(LocalDateTime.of(2026, 10, 26, 8, 0), rutas.get(0).getTramos().get(0).getFechaHoraSalida());
        assertEquals(LocalDateTime.of(2026, 10, 26, 8, 30), rutas.get(0).getFechaHoraLlegada());
    }

    @Test
    void llegarAntesDeRespetaRetrasosRealesEnUnTransbordo() {
        RedTransporte red = crearRedConTransbordo(8 * 3600 + 25 * 60, null);
        LocalDate dia = LocalDate.of(2026, 10, 26);
        red.reemplazarRetrasosPorFecha(Map.of(dia, Map.of("T1", List.of(
                new RetrasoParada("B", 2, null, 300, null)))));
        red.setHorariosTiempoRealActivos(true);

        var rutas = new ServicioBuscadorRutas(red).buscarRutasLlegadaAntes(red.getEstacion("A"), red.getEstacion("C"),
                LocalDateTime.of(2026, 10, 26, 9, 0));

        assertTrue(rutas.isEmpty());
    }

    /** GTFS puede permitir una conexión inferior al fallback de dos minutos. */
    @Test
    void usaTiempoGtfsCuandoEsMenorQueElFallback() {
        RedTransporte red = crearRedConTransbordo(8 * 3600 + 21 * 60, new Transbordo("B", "B", 2, 60));

        var rutas = new ServicioBuscadorRutas(red).buscarRutas(red.getEstacion("A"), red.getEstacion("C"),
                LocalDateTime.of(2026, 10, 26, 7, 0));

        assertEquals(1, rutas.size());
        assertEquals(LocalDateTime.of(2026, 10, 26, 8, 41), rutas.get(0).getFechaHoraLlegada());
    }

    /** Una regla de 180 segundos debe impedir un enlace de solo dos minutos. */
    @Test
    void rechazaConexionMasCortaQueElMinimoGtfs() {
        RedTransporte red = crearRedConTransbordo(8 * 3600 + 22 * 60, new Transbordo("B", "B", 2, 180));

        var rutas = new ServicioBuscadorRutas(red).buscarRutas(red.getEstacion("A"), red.getEstacion("C"),
                LocalDateTime.of(2026, 10, 26, 7, 0));

        assertTrue(rutas.isEmpty());
    }

    /** transfer_type=3 prohíbe el enlace, aunque sobre tiempo suficiente. */
    @Test
    void rechazaConexionProhibidaPorGtfs() {
        RedTransporte red = crearRedConTransbordo(8 * 3600 + 25 * 60, new Transbordo("B", "B", 3, 0));

        var rutas = new ServicioBuscadorRutas(red).buscarRutas(red.getEstacion("A"), red.getEstacion("C"),
                LocalDateTime.of(2026, 10, 26, 7, 0));

        assertTrue(rutas.isEmpty());
    }

    /** Si falta una regla explícita, se utiliza el fallback configurable, expresado en segundos. */
    @Test
    void usaFallbackConfigurableCuandoGtfsNoTieneRegla() {
        RedTransporte red = crearRedConTransbordo(8 * 3600 + 21 * 60 + 30, null);
        LocalDateTime salida = LocalDateTime.of(2026, 10, 26, 7, 0);

        assertTrue(new ServicioBuscadorRutas(red).buscarRutas(red.getEstacion("A"), red.getEstacion("C"), salida)
                .isEmpty());
        assertEquals(1, new ServicioBuscadorRutas(red, 90)
                .buscarRutas(red.getEstacion("A"), red.getEstacion("C"), salida).size());
    }

    /** Las reglas de viaje prevalecen sobre una regla general para la misma estación. */
    @Test
    void priorizaReglaGtfsEspecificaDeViaje() {
        RedTransporte red = crearRedConTransbordo(8 * 3600 + 21 * 60,
                new Transbordo("B", "B", 0, 300));
        red.addTransbordo(new Transbordo("B", "B", "1001", "1002", "T1", "T2", 2, 60));

        var rutas = new ServicioBuscadorRutas(red).buscarRutas(red.getEstacion("A"), red.getEstacion("C"),
                LocalDateTime.of(2026, 10, 26, 7, 0));

        assertEquals(1, rutas.size());
    }

    /** Un cambio entre dos paradas usa los segundos exactos, no minutos truncados. */
    @Test
    void conservaSegundosEnTransbordoEntreParadas() {
        RedTransporte red = new RedTransporte();
        red.addEstacion(new Estacion("A", "Origen", 40.0, -3.0));
        red.addEstacion(new Estacion("X", "Andén de llegada", 40.1, -3.1));
        red.addEstacion(new Estacion("Y", "Andén de salida", 40.1, -3.1));
        red.addEstacion(new Estacion("C", "Destino", 40.2, -3.2));
        red.addLinea(new Linea("1001", "C1", "Primera", "000000"));
        red.addLinea(new Linea("1002", "C2", "Segunda", "000000"));
        red.addViaje(new Viaje("T1", "1001", "SVC"));
        red.addViaje(new Viaje("T2", "1002", "SVC"));
        LocalDate lunes = LocalDate.of(2026, 10, 26);
        boolean[] dias = new boolean[7];
        dias[0] = true;
        red.addServicioCalendario(new ServicioCalendario("SVC", dias, lunes, lunes));
        red.addParadaHorario(new ParadaHorario("T1", 8 * 3600, 8 * 3600, "A", 1));
        red.addParadaHorario(new ParadaHorario("T1", 8 * 3600 + 20 * 60, 8 * 3600 + 20 * 60, "X", 2));
        red.addParadaHorario(new ParadaHorario("T2", 8 * 3600 + 21 * 60 + 30,
                8 * 3600 + 21 * 60 + 30, "Y", 1));
        red.addParadaHorario(new ParadaHorario("T2", 8 * 3600 + 41 * 60 + 30,
                8 * 3600 + 41 * 60 + 30, "C", 2));
        red.addTransbordo(new Transbordo("X", "Y", 2, 90));

        var rutas = new ServicioBuscadorRutas(red).buscarRutas(red.getEstacion("A"), red.getEstacion("C"),
                LocalDateTime.of(2026, 10, 26, 7, 0));

        assertEquals(1, rutas.size());
        assertEquals(LocalDateTime.of(2026, 10, 26, 8, 41, 30), rutas.get(0).getFechaHoraLlegada());
    }

    /** Si el calendario no ofrece viajes en esa fecha, una ruta física no basta para ofrecer servicio. */
    @Test
    void noOfreceRutaCuandoElServicioNoCirculaEseDia() {
        RedTransporte red = crearRedDirecta();
        ServicioBuscadorRutas buscador = new ServicioBuscadorRutas(red);

        assertTrue(buscador.buscarRutas(red.getEstacion("A"), red.getEstacion("B"),
                LocalDateTime.of(2026, 10, 27, 7, 0)).isEmpty());
    }
    /** US-022: cada tramo en tren dice hacia dónde va el tren y por qué estaciones pasa antes de bajarse. */
    @Test
    void tramoIncluyeSentidoYParadasIntermediasConSuHora() {
        RedTransporte red = new RedTransporte();
        red.addEstacion(new Estacion("A", "Origen", 40.0, -3.0));
        red.addEstacion(new Estacion("M", "Intermedia", 40.1, -3.1));
        red.addEstacion(new Estacion("B", "Destino", 40.2, -3.2));
        red.addEstacion(new Estacion("Z", "Final de línea", 40.3, -3.3));
        red.addLinea(new Linea("1001", "C1", "Prueba", "000000"));
        red.addViaje(new Viaje("T1", "1001", "SVC"));
        LocalDate lunes = LocalDate.of(2026, 10, 26);
        boolean[] dias = new boolean[7];
        dias[0] = true;
        red.addServicioCalendario(new ServicioCalendario("SVC", dias, lunes, lunes));
        red.addParadaHorario(new ParadaHorario("T1", 8 * 3600, 8 * 3600, "A", 1));
        red.addParadaHorario(new ParadaHorario("T1", 8 * 3600 + 600, 8 * 3600 + 660, "M", 2));
        red.addParadaHorario(new ParadaHorario("T1", 8 * 3600 + 1200, 8 * 3600 + 1200, "B", 3));
        red.addParadaHorario(new ParadaHorario("T1", 8 * 3600 + 1800, 8 * 3600 + 1800, "Z", 4));

        var rutas = new ServicioBuscadorRutas(red).buscarRutas(red.getEstacion("A"), red.getEstacion("B"),
                LocalDateTime.of(2026, 10, 26, 7, 0));

        assertEquals(1, rutas.size());
        var tramo = rutas.get(0).getTramos().get(0);
        assertEquals("Final de línea", tramo.getSentido());
        assertEquals(1, tramo.getParadasIntermedias().size());
        assertEquals("Intermedia", tramo.getParadasIntermedias().get(0).nombre());
        assertEquals(LocalDateTime.of(2026, 10, 26, 8, 10), tramo.getParadasIntermedias().get(0).hora());
        assertFalse(tramo.isTiempoReal());
        assertFalse(rutas.get(0).isTiempoReal());
    }

    /** US-022: un tramo con datos de Renfe para ese día se marca como tiempo real; sin ellos, como previsto. */
    @Test
    void tramoSeMarcaComoTiempoRealSoloSiRenfeTraeDatosDeEseTren() {
        RedTransporte red = crearRedDirecta();
        LocalDate dia = LocalDate.of(2026, 10, 26);
        red.reemplazarRetrasosPorFecha(Map.of(dia, Map.of("OTRO", List.of(
                new RetrasoParada("A", 1, null, null, 60)))));
        red.setHorariosTiempoRealActivos(true);
        ServicioBuscadorRutas buscador = new ServicioBuscadorRutas(red);
        LocalDateTime salida = LocalDateTime.of(2026, 10, 26, 7, 0);

        assertFalse(buscador.buscarRutas(red.getEstacion("A"), red.getEstacion("B"), salida)
                .get(0).getTramos().get(0).isTiempoReal());

        red.reemplazarRetrasosPorFecha(Map.of(dia, Map.of("T1", List.of(
                new RetrasoParada("A", 1, null, null, 60)))));
        var ruta = buscador.buscarRutas(red.getEstacion("A"), red.getEstacion("B"), salida).get(0);
        assertTrue(ruta.getTramos().get(0).isTiempoReal());
        assertTrue(ruta.isTiempoReal());
    }

    /** US-022: el transbordo a pie es un tramo propio y sus minutos se suman en la ruta. */
    @Test
    void rutaSumaLosMinutosAPieDeSusTransbordos() {
        RedTransporte red = new RedTransporte();
        red.addEstacion(new Estacion("A", "Origen", 40.0, -3.0));
        red.addEstacion(new Estacion("X", "Andén de llegada", 40.1, -3.1));
        red.addEstacion(new Estacion("Y", "Andén de salida", 40.1, -3.1));
        red.addEstacion(new Estacion("C", "Destino", 40.2, -3.2));
        red.addLinea(new Linea("1001", "C1", "Primera", "000000"));
        red.addLinea(new Linea("1002", "C2", "Segunda", "000000"));
        red.addViaje(new Viaje("T1", "1001", "SVC"));
        red.addViaje(new Viaje("T2", "1002", "SVC"));
        LocalDate lunes = LocalDate.of(2026, 10, 26);
        boolean[] dias = new boolean[7];
        dias[0] = true;
        red.addServicioCalendario(new ServicioCalendario("SVC", dias, lunes, lunes));
        red.addParadaHorario(new ParadaHorario("T1", 8 * 3600, 8 * 3600, "A", 1));
        red.addParadaHorario(new ParadaHorario("T1", 8 * 3600 + 20 * 60, 8 * 3600 + 20 * 60, "X", 2));
        red.addParadaHorario(new ParadaHorario("T2", 8 * 3600 + 30 * 60, 8 * 3600 + 30 * 60, "Y", 1));
        red.addParadaHorario(new ParadaHorario("T2", 8 * 3600 + 50 * 60, 8 * 3600 + 50 * 60, "C", 2));
        red.addTransbordo(new Transbordo("X", "Y", 2, 240));

        var rutas = new ServicioBuscadorRutas(red).buscarRutas(red.getEstacion("A"), red.getEstacion("C"),
                LocalDateTime.of(2026, 10, 26, 7, 0));

        assertEquals(1, rutas.size());
        var tramos = rutas.get(0).getTramos();
        assertEquals(3, tramos.size());
        assertTrue(tramos.get(1).isTramoAPie());
        assertEquals(null, tramos.get(1).getSentido());
        assertEquals(4, rutas.get(0).getMinutosAPie());
        assertEquals(1, rutas.get(0).getNumeroTransbordos());
    }

    /** US-022: sin ruta, el buscador explica el motivo para que la web proponga qué hacer. */
    @Test
    void explicaElMotivoCuandoNoHayRuta() {
        RedTransporte red = crearRedDirecta();
        red.addEstacion(new Estacion("AISLADA", "Sin trenes", 41.0, -4.0));
        // Otro servicio alarga los horarios hasta noviembre: el martes 27 está cubierto, pero la línea no circula
        red.addExcepcionCalendario("OTRO", LocalDate.of(2026, 11, 30), 1);
        ServicioBuscadorRutas buscador = new ServicioBuscadorRutas(red);
        Estacion a = red.getEstacion("A");
        Estacion b = red.getEstacion("B");

        assertEquals(MotivoSinRuta.MISMA_ESTACION,
                buscador.motivoSinRuta(a, a, LocalDateTime.of(2026, 10, 26, 7, 0)));
        assertEquals(MotivoSinRuta.SIN_CONEXION,
                buscador.motivoSinRuta(a, red.getEstacion("AISLADA"), LocalDateTime.of(2026, 10, 26, 7, 0)));
        assertEquals(MotivoSinRuta.HORARIOS_NO_VIGENTES,
                buscador.motivoSinRuta(a, b, LocalDateTime.of(2027, 3, 1, 7, 0)));
        assertEquals(MotivoSinRuta.SIN_SERVICIO_ESE_DIA,
                buscador.motivoSinRuta(a, b, LocalDateTime.of(2026, 10, 27, 7, 0)));
        assertEquals(MotivoSinRuta.SIN_TRENES_A_ESA_HORA,
                buscador.motivoSinRuta(a, b, LocalDateTime.of(2026, 10, 26, 23, 0)));
    }

    /** US-011: el día siguiente al último de los horarios ya no está cubierto, aunque la víspera haya trenes. */
    @Test
    void elDiaSiguienteAlUltimoDeLosHorariosNoEstaCubierto() {
        RedTransporte red = crearRedDirecta();
        ServicioBuscadorRutas buscador = new ServicioBuscadorRutas(red);

        assertEquals(MotivoSinRuta.HORARIOS_NO_VIGENTES, buscador.motivoSinRuta(red.getEstacion("A"),
                red.getEstacion("B"), red.getFinValidez().plusDays(1).atTime(8, 0)));
    }

    private RedTransporte crearRedDirecta() {
        RedTransporte red = new RedTransporte();
        red.addEstacion(new Estacion("A", "Origen", 40.0, -3.0));
        red.addEstacion(new Estacion("B", "Destino", 40.5, -3.7));
        red.addLinea(new Linea("1001", "C1", "Prueba", "000000"));
        red.addViaje(new Viaje("T1", "1001", "SVC"));
        boolean[] dias = new boolean[7];
        dias[0] = true;
        LocalDate lunes = LocalDate.of(2026, 10, 26);
        red.addServicioCalendario(new ServicioCalendario("SVC", dias, lunes, lunes));
        red.addParadaHorario(new ParadaHorario("T1", 8 * 3600, 8 * 3600, "A", 1));
        red.addParadaHorario(new ParadaHorario("T1", 8 * 3600 + 1800, 8 * 3600 + 1800, "B", 2));
        return red;
    }

    private RedTransporte crearRedConTransbordo(int salidaSegundo, Transbordo regla) {
        RedTransporte red = new RedTransporte();
        red.addEstacion(new Estacion("A", "Origen", 40.0, -3.0));
        red.addEstacion(new Estacion("B", "Intercambio", 40.1, -3.1));
        red.addEstacion(new Estacion("C", "Destino", 40.2, -3.2));
        red.addLinea(new Linea("1001", "C1", "Primera", "000000"));
        red.addLinea(new Linea("1002", "C2", "Segunda", "000000"));
        red.addViaje(new Viaje("T1", "1001", "SVC"));
        red.addViaje(new Viaje("T2", "1002", "SVC"));
        LocalDate lunes = LocalDate.of(2026, 10, 26);
        boolean[] dias = new boolean[7];
        dias[0] = true;
        red.addServicioCalendario(new ServicioCalendario("SVC", dias, lunes, lunes));
        red.addParadaHorario(new ParadaHorario("T1", 8 * 3600, 8 * 3600, "A", 1));
        red.addParadaHorario(new ParadaHorario("T1", 8 * 3600 + 20 * 60, 8 * 3600 + 20 * 60, "B", 2));
        red.addParadaHorario(new ParadaHorario("T2", salidaSegundo, salidaSegundo, "B", 1));
        red.addParadaHorario(new ParadaHorario("T2", salidaSegundo + 20 * 60, salidaSegundo + 20 * 60, "C", 2));
        if (regla != null) red.addTransbordo(regla);
        return red;
    }

    /**
     * US-034: el precio es un único billete por zonas para toda la ruta, aunque haya transbordo, y
     * cuenta las estaciones intermedias. Parla (B2) → Sol (0) en un tren y Sol → Alcobendas (B1) en
     * otro: zonas 0, A, B1 y B2 = 4 zonas = 2,60 €, no la suma de dos billetes.
     */
    @Test
    void precioDeUnaRutaConTransbordo_unSoloBilletePorZonas() {
        RedTransporte red = new RedTransporte();
        red.addEstacion(new Estacion("37012", "Parla", 40.23, -3.77));
        red.addEstacion(new Estacion("37002", "Getafe-Centro", 40.31, -3.73));
        red.addEstacion(new Estacion("18101", "Sol", 40.42, -3.70));
        red.addEstacion(new Estacion("19003", "Alcobendas-San Sebastián de los Reyes", 40.54, -3.64));
        red.addLinea(new Linea("10T0012C4", "C4", "Parla - Chamartín", "000000"));
        red.addLinea(new Linea("10T0013C4a", "C4a", "Chamartín - Alcobendas", "000000"));
        red.addViaje(new Viaje("T1", "10T0012C4", "SVC"));
        red.addViaje(new Viaje("T2", "10T0013C4a", "SVC"));
        LocalDate lunes = LocalDate.of(2026, 10, 26);
        boolean[] dias = new boolean[7];
        dias[0] = true;
        red.addServicioCalendario(new ServicioCalendario("SVC", dias, lunes, lunes));
        red.addParadaHorario(new ParadaHorario("T1", 8 * 3600, 8 * 3600, "37012", 1));
        red.addParadaHorario(new ParadaHorario("T1", 8 * 3600 + 12 * 60, 8 * 3600 + 12 * 60, "37002", 2));
        red.addParadaHorario(new ParadaHorario("T1", 8 * 3600 + 30 * 60, 8 * 3600 + 30 * 60, "18101", 3));
        red.addParadaHorario(new ParadaHorario("T2", 8 * 3600 + 40 * 60, 8 * 3600 + 40 * 60, "18101", 1));
        red.addParadaHorario(new ParadaHorario("T2", 9 * 3600, 9 * 3600, "19003", 2));

        var rutas = new ServicioBuscadorRutas(red).buscarRutas(red.getEstacion("37012"), red.getEstacion("19003"),
                LocalDateTime.of(2026, 10, 26, 7, 0));

        assertEquals(1, rutas.size());
        assertTrue(rutas.get(0).isPrecioDisponible());
        assertEquals(4, rutas.get(0).getZonas());
        assertEquals(2.60, rutas.get(0).getPrecioTotal(), 1e-9);
    }

    /** Con estaciones que no están en la tabla de zonas no se inventa un precio. */
    @Test
    void sinZonasConocidas_laRutaNoTienePrecio() {
        RedTransporte red = crearRedDirecta();
        var rutas = new ServicioBuscadorRutas(red).buscarRutas(red.getEstacion("A"), red.getEstacion("B"),
                LocalDateTime.of(2026, 10, 26, 7, 0));
        assertEquals(1, rutas.size());
        assertTrue(!rutas.get(0).isPrecioDisponible());
    }
}
