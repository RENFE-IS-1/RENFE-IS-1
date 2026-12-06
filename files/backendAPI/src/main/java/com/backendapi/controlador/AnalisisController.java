package com.backendapi.controlador;

import com.backendapi.modelo.InformeAccesibilidadZonas;
import com.backendapi.modelo.InformeImpactoIncidencias;
import com.backendapi.modelo.Usuario;
import com.backendapi.servicio.ServicioAccesibilidadZonas;
import com.backendapi.servicio.ServicioAnalisisIncidencias;
import com.backendapi.servicio.ServicioComparacionPeriodos;
import com.backendapi.servicio.ServicioUsuarios;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

/**
 * API de análisis de movilidad (EP-05). Solo para usuarios con rol ANALISTA.
 *
 * - GET /api/analisis/incidencias: impacto de las incidencias en un periodo (US-030).
 * - POST /api/analisis/accesibilidad: zonas mal comunicadas (US-008).
 * - GET /api/analisis/comparacion: comparar indicadores entre dos periodos (US-029).
 */
@RestController
@RequestMapping("/api/analisis")
@CrossOrigin(origins = "*")
public class AnalisisController {

    private static final ZoneId MADRID = ZoneId.of("Europe/Madrid");

    private final ServicioUsuarios servicioUsuarios;
    private final ServicioAnalisisIncidencias servicioAnalisis;
    private final ServicioAccesibilidadZonas servicioAccesibilidad;
    private final ServicioComparacionPeriodos servicioComparacion;

    /** Recibe el servicio de usuarios (para la sesión) y los de análisis (Spring los inyecta). */
    public AnalisisController(ServicioUsuarios servicioUsuarios, ServicioAnalisisIncidencias servicioAnalisis,
                              ServicioAccesibilidadZonas servicioAccesibilidad, ServicioComparacionPeriodos servicioComparacion) {
        this.servicioUsuarios = servicioUsuarios;
        this.servicioAnalisis = servicioAnalisis;
        this.servicioAccesibilidad = servicioAccesibilidad;
        this.servicioComparacion = servicioComparacion;
    }

    /**
     * Analiza la accesibilidad de una o varias zonas. Lo necesitamos para que el analista encuentre
     * zonas con poco servicio o accesos largos y las compare entre sí y entre franjas horarias.
     *
     * Cuerpo JSON: "zonas" (obligatorio, cada una con nombre, latitud, longitud y radioKm opcional) y,
     * opcionales, "fecha" (AAAA-MM-DD), "franjas" ([{"desde":"07:00","hasta":"09:00"}]), "destino"
     * (estación) y los umbrales tiempoAccesoMaxMinutos, trenesPorHoraMin y tiempoDestinoMaxMinutos.
     *
     * Respuestas: 200 con el informe; 401 sin sesión; 403 si no es analista; 400 si los datos no son válidos.
     */
    @PostMapping("/accesibilidad")
    public InformeAccesibilidadZonas accesibilidad(@RequestHeader(value = "Authorization", required = false) String auth,
                                                   @RequestBody ServicioAccesibilidadZonas.SolicitudAccesibilidad solicitud) {
        Usuario usuario = servicioUsuarios.obtenerUsuarioPorToken(auth);
        return servicioAccesibilidad.analizar(usuario, solicitud, LocalDate.now(MADRID));
    }

    /**
     * Analiza el impacto de las incidencias. Lo necesitamos para que el analista vea qué líneas y
     * estaciones salen más perjudicadas en un periodo y cómo cambia respecto a una referencia.
     *
     * Parámetros, todos opcionales (fechas en formato ISO, p. ej. 2026-11-20T07:00):
     * - desde, hasta: periodo. Por defecto, el de las incidencias elegidas o los últimos 7 días.
     * - linea: solo esa línea, p. ej. C3.
     * - incidencias: ids de incidencias concretas, p. ej. incidencias=4,7.
     *
     * Respuestas: 200 con el informe; 401 sin sesión; 403 si no es analista; 400 si los datos no son
     * válidos; 404 si una incidencia no existe.
     */
    @GetMapping("/incidencias")
    public InformeImpactoIncidencias impactoIncidencias(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @RequestParam(value = "desde", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime desde,
            @RequestParam(value = "hasta", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime hasta,
            @RequestParam(value = "linea", required = false) String linea,
            @RequestParam(value = "incidencias", required = false) List<Long> incidencias) {
        Usuario usuario = servicioUsuarios.obtenerUsuarioPorToken(auth);
        return servicioAnalisis.analizarImpacto(usuario, desde, hasta, linea, incidencias, LocalDateTime.now(MADRID));
    }

    /**
     * US-029: Compara indicadores de servicio entre dos periodos (solo ANALISTA).
     */
    @GetMapping("/comparacion")
    public ServicioComparacionPeriodos.InformeComparacionPeriodos compararPeriodos(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @RequestParam("indicador") ServicioComparacionPeriodos.IndicadorComparacion indicador,
            @RequestParam("p1Desde") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate p1Desde,
            @RequestParam("p1Hasta") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate p1Hasta,
            @RequestParam("p2Desde") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate p2Desde,
            @RequestParam("p2Hasta") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate p2Hasta,
            @RequestParam(value = "linea", required = false) String linea,
            @RequestParam(value = "zona", required = false) String zona,
            @RequestParam(value = "minDias", required = false) Integer minDias) {
        Usuario usuario = servicioUsuarios.obtenerUsuarioPorToken(auth);
        return servicioComparacion.comparar(
                usuario, indicador, p1Desde, p1Hasta, p2Desde, p2Hasta,
                linea, zona, minDias, LocalDateTime.now(MADRID));
    }
}