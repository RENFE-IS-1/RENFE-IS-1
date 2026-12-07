package com.backendapi.controlador;

import com.backendapi.modelo.Incidencia;
import com.backendapi.modelo.LineaFrecuente;
import com.backendapi.modelo.TipoIncidenciaUsuario;
import com.backendapi.modelo.Usuario;
import com.backendapi.repositorio.LineaFrecuenteRepository;
import com.backendapi.servicio.ServicioIncidencias;
import com.backendapi.servicio.ServicioUsuarios;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * API de incidencias.
 *
 * - GET /api/incidencias: incidencias activas (y, con ?linea=, las finalizadas recientes). Pública.
 * - GET /api/incidencias/mis-lineas: incidencias de las líneas frecuentes del usuario (con sesión).
 * - GET /api/incidencias/{id}: detalle de una incidencia. Pública.
 * - GET /api/incidencias/estado: si los datos de incidencias son actuales. Pública.
 * - POST /api/incidencias: un VIAJERO declara una incidencia.
 * - PUT /api/incidencias/{id}/finalizar: un GESTOR cierra una incidencia declarada.
 * - GET /api/incidencias/tipos: lista cerrada de tipos que se pueden declarar.
 */
@RestController
@RequestMapping("/api/incidencias")
@CrossOrigin(origins = "*")
public class IncidenciasController {

    private static final ZoneId MADRID = ZoneId.of("Europe/Madrid");

    private final ServicioUsuarios servicioUsuarios;
    private final ServicioIncidencias servicioIncidencias;
    private final LineaFrecuenteRepository lineaFrecuenteRepo;

    /**
     * Recibe el servicio de usuarios (para la sesión), el de incidencias y las líneas frecuentes de
     * los usuarios (US-016), que se usan en /mis-lineas (Spring los inyecta).
     */
    public IncidenciasController(ServicioUsuarios servicioUsuarios, ServicioIncidencias servicioIncidencias,
                                 LineaFrecuenteRepository lineaFrecuenteRepo) {
        this.servicioUsuarios = servicioUsuarios;
        this.servicioIncidencias = servicioIncidencias;
        this.lineaFrecuenteRepo = lineaFrecuenteRepo;
    }

    /**
     * Consulta las incidencias de todos los orígenes (avisos de Renfe, retrasos y declaradas por
     * viajeros). Lo necesitamos para que la web muestre las incidencias (US-031).
     * Es pública, sin iniciar sesión: son incidencias del servicio, como los avisos de Renfe.
     *
     * - Sin parámetros: todas las activas.
     * - Con ?recientes=true: las activas y las finalizadas en las últimas 24 horas de todas las líneas.
     * - Con ?linea=C3: las activas de la C3 y las finalizadas en las últimas 24 horas.
     * Una línea que no existe da 400.
     */
    @GetMapping
    public List<Incidencia> listar(@RequestParam(value = "linea", required = false) String linea,
                                   @RequestParam(value = "recientes", defaultValue = "false") boolean recientes) {
        if (recientes && (linea == null || linea.isBlank())) {
            return servicioIncidencias.listarActivasYRecientes(LocalDateTime.now(MADRID));
        }
        return servicioIncidencias.listarIncidencias(linea, LocalDateTime.now(MADRID));
    }

    /** Respuesta de /mis-lineas: las líneas frecuentes del usuario y sus incidencias. */
    public record IncidenciasDeMisLineas(List<String> lineas, List<Incidencia> incidencias) {}

    /**
     * Incidencias de las líneas frecuentes del usuario (criterio 1 de US-031): las activas primero y
     * después las finalizadas en las últimas 24 horas. Lo necesitamos para que la web le muestre solo
     * lo que le afecta. Requiere sesión (401 sin ella); sin líneas devuelve las dos listas vacías.
     */
    @GetMapping("/mis-lineas")
    public IncidenciasDeMisLineas misLineas(@RequestHeader(value = "Authorization", required = false) String auth) {
        Usuario usuario = servicioUsuarios.obtenerUsuarioPorToken(auth);
        List<String> lineas = lineaFrecuenteRepo.findByUsuarioId(usuario.getId()).stream()
                .map(LineaFrecuente::getLinea)
                .sorted(LineasFrecuentesController::compararLineas)
                .toList();
        return new IncidenciasDeMisLineas(lineas,
                servicioIncidencias.listarIncidenciasDeLineas(lineas, LocalDateTime.now(MADRID)));
    }

    /**
     * Estado de los datos de incidencias (criterio 5 de US-031): si los avisos de Renfe están al día y
     * cuándo se actualizaron. Lo necesitamos para que la web no diga "no hay incidencias" cuando en
     * realidad no tiene datos actuales. Es pública.
     */
    @GetMapping("/estado")
    public ServicioIncidencias.EstadoDatosIncidencias estado() {
        return servicioIncidencias.estadoDatos(java.time.Instant.now());
    }

    /**
     * Detalle de una incidencia (criterio 3 de US-031). Lo necesitamos para que la web abra una
     * incidencia desde los resultados de una ruta. Es pública, como el listado; 404 si no existe.
     */
    @GetMapping("/{id}")
    public Incidencia detalle(@PathVariable Long id) {
        return servicioIncidencias.obtenerIncidencia(id);
    }

    /** Datos que envía la web al declarar una incidencia. */
    public record DeclaracionRequest(String linea, String tipo, String especificacion, String comentario) {}

    /**
     * Un viajero declara una incidencia en una línea. Lo necesitamos para que la web pueda enviar las
     * declaraciones. Devuelve 201 con la incidencia (grupo) en la que queda la declaración.
     */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Incidencia declarar(@RequestHeader(value = "Authorization", required = false) String auth,
                               @RequestBody DeclaracionRequest req) {
        Usuario usuario = servicioUsuarios.obtenerUsuarioPorToken(auth);
        return servicioIncidencias.declararIncidencia(usuario, req.linea(), leerTipo(req.tipo()),
                req.especificacion(), req.comentario(), LocalDateTime.now(MADRID));
    }

    /** Un gestor cierra una incidencia declarada. Lo necesitamos para que las incidencias declaradas no queden abiertas para siempre. */
    @PutMapping("/{id}/finalizar")
    public Incidencia finalizar(@RequestHeader(value = "Authorization", required = false) String auth,
                                @PathVariable Long id) {
        Usuario usuario = servicioUsuarios.obtenerUsuarioPorToken(auth);
        return servicioIncidencias.finalizarIncidenciaDeclarada(usuario, id, LocalDateTime.now(MADRID));
    }

    /** Devuelve los tipos que se pueden declarar con su texto. Lo necesitamos para que la web muestre el desplegable. */
    @GetMapping("/tipos")
    public List<Map<String, Object>> tipos() {
        return Arrays.stream(TipoIncidenciaUsuario.values())
                .map(t -> Map.<String, Object>of(
                        "codigo", t.name(),
                        "etiqueta", t.getEtiqueta(),
                        "requiereEspecificacion", t.requiereEspecificacion()))
                .toList();
    }

    /**
     * Convierte el tipo recibido (p. ej. "AVERIA_TREN") en el enum; null si no viene.
     * Lo necesitamos para responder 400 con un mensaje claro si el tipo no es de la lista.
     */
    private static TipoIncidenciaUsuario leerTipo(String tipo) {
        if (tipo == null || tipo.isBlank()) return null;
        try {
            return TipoIncidenciaUsuario.valueOf(tipo.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Tipo de incidencia no válido.");
        }
    }
}
