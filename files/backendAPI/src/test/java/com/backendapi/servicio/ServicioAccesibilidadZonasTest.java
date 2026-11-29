package com.backendapi.servicio;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;

import com.backendapi.modelo.InformeAccesibilidadZonas;
import com.backendapi.modelo.InformeAccesibilidadZonas.IndicadoresFranja;
import com.backendapi.modelo.InformeAccesibilidadZonas.ResultadoZona;
import com.backendapi.modelo.RolUsuario;
import com.backendapi.modelo.Usuario;
import com.backendapi.servicio.ServicioAccesibilidadZonas.FranjaSolicitada;
import com.backendapi.servicio.ServicioAccesibilidadZonas.SolicitudAccesibilidad;
import com.backendapi.servicio.ServicioAccesibilidadZonas.ZonaSolicitada;

import modelo.Estacion;
import modelo.Linea;
import modelo.ParadaHorario;
import modelo.Ruta;
import modelo.Tramo;
import modelo.Viaje;
import repositorio.RedTransporte;
import servicio.ServicioBuscadorRutas;

/**
 * Tests unitarios de ServicioAccesibilidadZonas (US-008).
 *
 * Usa una red pequeña inventada y un buscador de rutas simulado (mock), así que no necesita los
 * horarios reales ni Internet:
 * - C3: estaciones Alfa y Beta (a 1,1 km), con 8 trenes entre las 7:00 y las 9:00 (uno cada 15 min).
 * - C9: estación Remota, a unos 33 km, con un solo tren a las 8:00.
 * Los horarios son válidos del domingo 15 al sábado 21 de noviembre de 2026.
 */
class ServicioAccesibilidadZonasTest {

    /** Lunes con servicio. */
    private static final LocalDate FECHA = LocalDate.of(2026, 11, 16);

    private static final FranjaSolicitada PUNTA = new FranjaSolicitada("07:00", "09:00");
    private static final FranjaSolicitada VALLE = new FranjaSolicitada("11:00", "13:00");

    private RedTransporte red;
    private ServicioBuscadorRutas buscador;
    private ServicioAccesibilidadZonas servicio;
    private final Usuario analista = usuario(RolUsuario.ANALISTA);

    private Estacion alfa;
    private Estacion beta;
    private Estacion remota;

    /** Monta la red de prueba descrita arriba. */
    @BeforeEach
    void preparar() {
        red = new RedTransporte();
        red.addLinea(new Linea("R_C3", "C3", "Alfa - Beta", "8F2D86"));
        red.addLinea(new Linea("R_C9", "C9", "Remota", "999999"));
        alfa = new Estacion("E_A", "Alfa", 40.00, -3.70);
        beta = new Estacion("E_B", "Beta", 40.01, -3.70);
        remota = new Estacion("E_R", "Remota", 40.30, -3.70);
        red.addEstacion(alfa);
        red.addEstacion(beta);
        red.addEstacion(remota);
        for (int i = 0; i < 8; i++) {
            String trip = "T" + i;
            int salida = 7 * 3600 + i * 15 * 60;
            red.addViaje(new Viaje(trip, "R_C3", "SVC"));
            red.addParadaHorario(new ParadaHorario(trip, salida, salida, "E_A", 1));
            red.addParadaHorario(new ParadaHorario(trip, salida + 120, salida + 120, "E_B", 2));
        }
        red.addViaje(new Viaje("R1", "R_C9", "SVC"));
        red.addParadaHorario(new ParadaHorario("R1", 8 * 3600, 8 * 3600, "E_R", 1));
        red.addExcepcionCalendario("SVC", FECHA, 1);
        red.addExcepcionCalendario("OTRO", LocalDate.of(2026, 11, 15), 1);
        red.addExcepcionCalendario("OTRO", LocalDate.of(2026, 11, 21), 1);

        buscador = mock(ServicioBuscadorRutas.class);
        when(buscador.buscarRutas(any(Estacion.class), any(Estacion.class), any(LocalDateTime.class)))
                .thenReturn(Collections.emptyList());
        servicio = new ServicioAccesibilidadZonas(red, buscador);
    }

    private static Usuario usuario(RolUsuario rol) {
        Usuario u = new Usuario("Usuario", "u@cercanias.es", "hash", rol, true);
        ReflectionTestUtils.setField(u, "id", 1L);
        return u;
    }

    /** Zona con centro en una estación y radio de 0,5 km. */
    private static ZonaSolicitada zonaEn(String nombre, Estacion e) {
        return new ZonaSolicitada(nombre, e.getLatitud(), e.getLongitud(), 0.5);
    }

    private static SolicitudAccesibilidad solicitud(List<ZonaSolicitada> zonas, List<FranjaSolicitada> franjas) {
        return new SolicitudAccesibilidad(zonas, FECHA, franjas, null, null, null, null);
    }

    private InformeAccesibilidadZonas analizar(SolicitudAccesibilidad s) {
        return servicio.analizar(analista, s, FECHA);
    }

    private static void esperarError(HttpStatus estado, Runnable llamada) {
        ResponseStatusException e = assertThrows(ResponseStatusException.class, llamada::run);
        assertEquals(estado, e.getStatusCode());
    }

    /** Ruta simulada que llega a la hora indicada. */
    private Ruta rutaQueLlega(Estacion origen, Estacion destino, LocalDateTime llegada) {
        Ruta r = new Ruta();
        r.agregarTramo(new Tramo(origen, destino, red.getLinea("R_C3"), llegada.minusMinutes(5), llegada, 0));
        return r;
    }

    // ---------- Permisos y validación (criterio 1) ----------

    /** Solo un analista puede usarlo. */
    @Test
    void soloAnalista() {
        SolicitudAccesibilidad s = solicitud(List.of(zonaEn("A", alfa)), List.of(PUNTA));
        esperarError(HttpStatus.FORBIDDEN, () -> servicio.analizar(usuario(RolUsuario.VIAJERO), s, FECHA));
        esperarError(HttpStatus.FORBIDDEN, () -> servicio.analizar(usuario(RolUsuario.GESTOR), s, FECHA));
    }

    /** Peticiones no válidas dan 400. */
    @Test
    void peticionesNoValidas_dan400() {
        esperarError(HttpStatus.BAD_REQUEST, () -> analizar(solicitud(List.of(), null)));
        esperarError(HttpStatus.BAD_REQUEST, () -> analizar(solicitud(
                Collections.nCopies(ServicioAccesibilidadZonas.MAX_ZONAS + 1, zonaEn(null, alfa)), null)));
        esperarError(HttpStatus.BAD_REQUEST, () -> analizar(solicitud(List.of(new ZonaSolicitada("X", null, -3.7, 1.0)), null)));
        esperarError(HttpStatus.BAD_REQUEST, () -> analizar(solicitud(List.of(new ZonaSolicitada("X", 40.0, -3.7, 50.0)), null)));
        esperarError(HttpStatus.BAD_REQUEST, () -> analizar(solicitud(List.of(zonaEn("A", alfa)), List.of(new FranjaSolicitada("09:00", "07:00")))));
        esperarError(HttpStatus.BAD_REQUEST, () -> analizar(solicitud(List.of(zonaEn("A", alfa)), List.of(new FranjaSolicitada("7h", "09:00")))));
        esperarError(HttpStatus.BAD_REQUEST, () -> analizar(solicitud(List.of(zonaEn("A", alfa), zonaEn("A", beta)), null)));
        esperarError(HttpStatus.BAD_REQUEST, () -> analizar(new SolicitudAccesibilidad(List.of(zonaEn("A", alfa)), FECHA, null, "Inexistente", null, null, null)));
        esperarError(HttpStatus.BAD_REQUEST, () -> analizar(new SolicitudAccesibilidad(List.of(zonaEn("A", alfa)), FECHA, null, null, -5, null, null)));
    }

    /** Sin franjas se usan las cuatro de por defecto, y sin nombre la zona se llama "Zona 1". */
    @Test
    void valoresPorDefecto() {
        InformeAccesibilidadZonas informe = analizar(solicitud(List.of(new ZonaSolicitada(null, 40.0, -3.7, null)), null));
        assertEquals(4, informe.franjas().size());
        assertEquals("Zona 1", informe.zonas().get(0).nombre());
        assertEquals(ServicioAccesibilidadZonas.RADIO_POR_DEFECTO_KM, informe.zonas().get(0).radioKm());
    }

    // ---------- Indicadores (criterios 2 y 3) ----------

    /** Zona en Alfa en hora punta: 8 trenes en 2 h = 4 por hora, uno cada 15 min, acceso inmediato. */
    @Test
    void indicadores_zonaConServicio() {
        ResultadoZona zona = analizar(solicitud(List.of(zonaEn("Alfa", alfa)), List.of(PUNTA))).zonas().get(0);
        IndicadoresFranja punta = zona.porFranja().get(0);

        assertEquals(List.of("Alfa"), zona.acceso().estacionesEnZona());
        assertEquals(List.of("C3"), zona.acceso().lineasEnZona());
        assertEquals(0, zona.acceso().tiempoAccesoMinutos());
        assertEquals(4.0, punta.trenesPorHora());
        assertEquals("Alfa", punta.mejorEstacion());
        assertEquals(15.0, punta.intervaloMedioMinutos());
        assertEquals(List.of("C3"), punta.lineasConServicio());
        assertFalse(punta.bajaAccesibilidad());
        assertTrue(punta.motivos().isEmpty());
    }

    /** Un mismo tren que para en dos estaciones de la zona cuenta una sola vez. */
    @Test
    void indicadores_unTrenEnDosEstacionesCuentaUnaVez() {
        ZonaSolicitada amplia = new ZonaSolicitada("Alfa y Beta", 40.005, -3.70, 1.0);
        IndicadoresFranja punta = analizar(solicitud(List.of(amplia), List.of(PUNTA))).zonas().get(0).porFranja().get(0);
        assertEquals(4.0, punta.trenesPorHora());
    }

    /** En la franja de valle no pasa ningún tren: 0 trenes, sin intervalo y baja accesibilidad. */
    @Test
    void indicadores_franjaSinTrenes() {
        IndicadoresFranja valle = analizar(solicitud(List.of(zonaEn("Alfa", alfa)), List.of(VALLE))).zonas().get(0).porFranja().get(0);
        assertEquals(0.0, valle.trenesPorHora());
        assertNull(valle.intervaloMedioMinutos());
        assertNull(valle.mejorEstacion());
        assertTrue(valle.bajaAccesibilidad());
        assertTrue(valle.motivos().get(0).contains("trenes por hora"));
    }

    /** Sin estaciones en el radio se usa la más cercana y el acceso a pie largo marca baja accesibilidad. */
    @Test
    void indicadores_zonaSinEstacionesUsaLaMasCercana() {
        ResultadoZona zona = analizar(solicitud(List.of(new ZonaSolicitada("Lejos", 40.15, -3.70, 1.0)), List.of(PUNTA))).zonas().get(0);

        assertTrue(zona.acceso().estacionesEnZona().isEmpty());
        assertEquals("Beta", zona.acceso().estacionMasCercana());
        assertTrue(zona.acceso().tiempoAccesoMinutos() > ServicioAccesibilidadZonas.TIEMPO_ACCESO_MAX_MINUTOS);
        assertTrue(zona.porFranja().get(0).motivos().get(0).startsWith("Acceso a pie"));
        assertTrue(zona.bajaAccesibilidadEnAlgunaFranja());
    }

    /** Tiempo a pie: 1 km en línea recta x 1,3 de rodeo a 4,5 km/h = 17,3 min, redondeado a 18. */
    @Test
    void minutosAPie_conRodeo() {
        assertEquals(18, ServicioAccesibilidadZonas.minutosAPie(1.0));
        assertEquals(0, ServicioAccesibilidadZonas.minutosAPie(0.0));
    }

    /** Solo cuentan los trenes que circulan ese día: otro día sin servicio da 0 trenes. */
    @Test
    void indicadores_soloTrenesDelDia() {
        SolicitudAccesibilidad s = new SolicitudAccesibilidad(List.of(zonaEn("Alfa", alfa)), FECHA.plusDays(1), List.of(PUNTA), null, null, null, null);
        assertEquals(0.0, servicio.analizar(analista, s, FECHA).zonas().get(0).porFranja().get(0).trenesPorHora());
    }

    /** Un tren con hora 24:30 del día anterior cuenta en la franja 00:00-01:00 del día analizado. */
    @Test
    void indicadores_trenesDespuesDeMedianoche() {
        red.addViaje(new Viaje("NOCHE", "R_C3", "NOC"));
        red.addParadaHorario(new ParadaHorario("NOCHE", 24 * 3600 + 1800, 24 * 3600 + 1800, "E_A", 1));
        red.addExcepcionCalendario("NOC", FECHA.minusDays(1), 1);

        IndicadoresFranja madrugada = analizar(solicitud(List.of(zonaEn("Alfa", alfa)),
                List.of(new FranjaSolicitada("00:00", "01:00")))).zonas().get(0).porFranja().get(0);
        assertEquals(1.0, madrugada.trenesPorHora());
    }

    /** Con destino se calcula el tiempo con el buscador de rutas: salida 7:00, llegada 7:25 = 25 min. */
    @Test
    void destino_tiempoConElBuscador() {
        when(buscador.buscarRutas(eq(alfa), eq(remota), any(LocalDateTime.class)))
                .thenReturn(List.of(rutaQueLlega(alfa, remota, FECHA.atTime(7, 25))));
        SolicitudAccesibilidad s = new SolicitudAccesibilidad(List.of(zonaEn("Alfa", alfa)), FECHA, List.of(PUNTA), "Remota", null, null, 20);

        InformeAccesibilidadZonas informe = analizar(s);
        IndicadoresFranja punta = informe.zonas().get(0).porFranja().get(0);

        assertEquals("Remota", informe.destino());
        assertEquals(25, punta.tiempoHastaDestinoMinutos());
        assertTrue(punta.bajaAccesibilidad()); // 25 > 20 (umbral pedido)
        verify(buscador).buscarRutas(alfa, remota, FECHA.atTime(7, 0));
    }

    /** Sin ruta al destino, el tiempo es null y se explica como motivo. */
    @Test
    void destino_sinRuta() {
        SolicitudAccesibilidad s = new SolicitudAccesibilidad(List.of(zonaEn("Alfa", alfa)), FECHA, List.of(PUNTA), "E_R", null, null, null);
        IndicadoresFranja punta = analizar(s).zonas().get(0).porFranja().get(0);
        assertNull(punta.tiempoHastaDestinoMinutos());
        assertTrue(punta.motivos().stream().anyMatch(m -> m.contains("No hay ruta")));
    }

    /** Si el destino está en la zona, el tiempo es solo el de ir a pie. */
    @Test
    void destino_enLaPropiaZona() {
        SolicitudAccesibilidad s = new SolicitudAccesibilidad(List.of(zonaEn("Alfa", alfa)), FECHA, List.of(PUNTA), "Alfa", null, null, null);
        assertEquals(0, analizar(s).zonas().get(0).porFranja().get(0).tiempoHastaDestinoMinutos());
    }

    // ---------- Criterios 4 y 5: umbrales y comparación ----------

    /** Los umbrales se pueden cambiar: con un mínimo de 5 trenes por hora, Alfa pasa a baja accesibilidad. */
    @Test
    void umbralesPersonalizados() {
        SolicitudAccesibilidad s = new SolicitudAccesibilidad(List.of(zonaEn("Alfa", alfa)), FECHA, List.of(PUNTA), null, null, 5.0, null);
        InformeAccesibilidadZonas informe = analizar(s);
        assertEquals(5.0, informe.umbrales().trenesPorHoraMin());
        assertTrue(informe.zonas().get(0).porFranja().get(0).bajaAccesibilidad());
        assertEquals(List.of("Alfa"), informe.zonasBajaAccesibilidad());
    }

    /** Se comparan las zonas en cada franja, de menos a más trenes, y se listan las de baja accesibilidad. */
    @Test
    void comparacionEntreZonasYFranjas() {
        InformeAccesibilidadZonas informe = analizar(solicitud(
                List.of(zonaEn("Alfa", alfa), zonaEn("Remota", remota)), List.of(PUNTA, VALLE)));

        assertEquals(List.of("Remota", "Alfa"), informe.comparacionPorFranja().get("07:00-09:00"));
        assertEquals(List.of("07:00-09:00", "11:00-13:00"), new ArrayList<>(informe.comparacionPorFranja().keySet()));
        assertEquals(0.5, informe.zonas().get(1).porFranja().get(0).trenesPorHora());
        // Alfa: bien en punta, mal en valle; Remota: mal en las dos.
        assertEquals(List.of("Alfa", "Remota"), informe.zonasBajaAccesibilidad());
        assertFalse(informe.zonas().get(0).porFranja().get(0).bajaAccesibilidad());
    }

    // ---------- Criterios 6 y 7: documentación y fecha de los horarios ----------

    /** El informe documenta indicadores, umbrales y supuestos, y avisa de que no es una clasificación universal. */
    @Test
    void documentaIndicadoresYSupuestos() {
        InformeAccesibilidadZonas informe = analizar(solicitud(List.of(zonaEn("Alfa", alfa)), List.of(PUNTA)));
        assertTrue(informe.indicadores().containsKey("trenesPorHora"));
        assertTrue(informe.indicadores().containsKey("tiempoAccesoMinutos"));
        assertFalse(informe.supuestos().isEmpty());
        assertEquals(ServicioAccesibilidadZonas.TIEMPO_ACCESO_MAX_MINUTOS, informe.umbrales().tiempoAccesoMaxMinutos());
        assertTrue(informe.limitaciones().get(0).contains("no una clasificación universal"));
    }

    /**
     * Si el día pedido está fuera de los horarios (lunes 30, cuando los horarios acaban el sábado 21),
     * se usa el último lunes válido (16) y se avisa en las limitaciones.
     */
    @Test
    void fechaFueraDeLosHorarios_usaElMismoDiaDeLaSemana() {
        SolicitudAccesibilidad s = new SolicitudAccesibilidad(List.of(zonaEn("Alfa", alfa)), null, List.of(PUNTA), null, null, null, null);
        InformeAccesibilidadZonas informe = servicio.analizar(analista, s, LocalDate.of(2026, 11, 30));

        assertEquals(LocalDate.of(2026, 11, 30), informe.fechaSolicitada());
        assertEquals(FECHA, informe.fechaUsada());
        assertEquals(4.0, informe.zonas().get(0).porFranja().get(0).trenesPorHora());
        assertTrue(informe.limitaciones().stream().anyMatch(t -> t.contains("se han usado los del 2026-11-16")));
    }

    /** Dentro de la validez se usa el día pedido; antes del inicio se usa el mismo día de la semana. */
    @Test
    void fechaConHorarios_casos() {
        assertEquals(FECHA, servicio.fechaConHorarios(FECHA));
        assertEquals(LocalDate.of(2026, 11, 20), servicio.fechaConHorarios(LocalDate.of(2026, 11, 6))); // viernes
    }
}
