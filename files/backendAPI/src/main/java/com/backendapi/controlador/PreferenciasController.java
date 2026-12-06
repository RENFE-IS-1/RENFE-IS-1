package com.backendapi.controlador;

import com.backendapi.modelo.EstacionFavorita;
import com.backendapi.modelo.RutaGuardada;
import com.backendapi.modelo.Usuario;
import com.backendapi.repositorio.EstacionFavoritaRepository;
import com.backendapi.repositorio.RutaGuardadaRepository;
import com.backendapi.repositorio.UsuarioRepository;
import com.backendapi.servicio.ServicioUsuarios;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Preferencias de un viajero con sesión iniciada: estaciones favoritas (US-014), rutas guardadas
 * (US-015) y tarjeta/título de transporte (US-027).
 */
@RestController
@RequestMapping("/api/usuarios")
@CrossOrigin(origins = "*")
public class PreferenciasController {

    static final int MAX_STOP_ID = 50;
    static final int MAX_TEXTO = 200;
    static final int MAX_NOMBRE_RUTA = 100;
    static final Set<String> CRITERIOS = Set.of("tiempo", "precio", "transbordos");
    static final Set<String> ZONAS_VALIDAS = Set.of("0", "A", "B1", "B2", "B3", "C1", "C2");
    static final Set<String> TITULOS_VALIDOS = Set.of("BILLETE_SENCILLO", "IDA_REGRESO", "BONOTREN", "ABONO_TRANSPORTES");
    /** US-027, criterio 2: la tarjeta se elige de esta lista (los mismos valores que el desplegable de la web). */
    static final Set<String> TARJETAS_VALIDAS = Set.of("Tarjeta Transporte Público (CRTM)",
            "+Renfe & Tú personalizada", "+Renfe & Tú no personalizada", "Tarjeta Multi");

    private final ServicioUsuarios servicioUsuarios;
    private final EstacionFavoritaRepository favoritaRepo;
    private final RutaGuardadaRepository rutaRepo;
    private final UsuarioRepository usuarioRepo;

    public PreferenciasController(ServicioUsuarios servicioUsuarios,
                                  EstacionFavoritaRepository favoritaRepo,
                                  RutaGuardadaRepository rutaRepo,
                                  UsuarioRepository usuarioRepo) {
        this.servicioUsuarios = servicioUsuarios;
        this.favoritaRepo = favoritaRepo;
        this.rutaRepo = rutaRepo;
        this.usuarioRepo = usuarioRepo;
    }

    // --- US-014: ESTACIONES FAVORITAS ---

    @GetMapping("/favoritos")
    public List<EstacionFavorita> listarFavoritas(@RequestHeader(value = "Authorization", required = false) String auth) {
        Usuario u = servicioUsuarios.obtenerUsuarioPorToken(auth);
        return favoritaRepo.findByUsuarioId(u.getId());
    }

    public record FavoritaRequest(String stopId, String nombreEstacion) {}

    @PostMapping("/favoritos")
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    public EstacionFavorita anadirFavorita(@RequestHeader(value = "Authorization", required = false) String auth,
                                             @RequestBody FavoritaRequest req) {
        Usuario u = servicioUsuarios.obtenerUsuarioPorToken(auth);
        if (req.stopId() == null || req.stopId().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Falta el identificador de la estación.");
        }
        if (req.stopId().length() > MAX_STOP_ID
                || (req.nombreEstacion() != null && req.nombreEstacion().length() > MAX_TEXTO)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El identificador o el nombre de la estación son demasiado largos.");
        }
        return favoritaRepo.findByUsuarioIdAndStopId(u.getId(), req.stopId())
            .orElseGet(() -> favoritaRepo.save(new EstacionFavorita(req.stopId(), req.nombreEstacion(), u)));
    }

    @DeleteMapping("/favoritos/{stopId}")
    @Transactional
    public Map<String, String> eliminarFavorita(@RequestHeader(value = "Authorization", required = false) String auth,
                                                @PathVariable String stopId) {
        Usuario u = servicioUsuarios.obtenerUsuarioPorToken(auth);
        favoritaRepo.findByUsuarioIdAndStopId(u.getId(), stopId)
            .ifPresent(favoritaRepo::delete);
        return Map.of("mensaje", "Estación eliminada de favoritas.");
    }

    // --- US-015: RUTAS GUARDADAS ---

    @GetMapping("/rutas")
    public List<RutaGuardada> listarRutas(@RequestHeader(value = "Authorization", required = false) String auth) {
        Usuario u = servicioUsuarios.obtenerUsuarioPorToken(auth);
        return rutaRepo.findByUsuarioId(u.getId());
    }

    public record RutaRequest(String nombre, String origen, String destino, String criterio) {}

    @PostMapping("/rutas")
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    public RutaGuardada guardarRuta(@RequestHeader(value = "Authorization", required = false) String auth,
                                    @RequestBody RutaRequest req) {
        Usuario u = servicioUsuarios.obtenerUsuarioPorToken(auth);
        if (req.nombre() == null || req.nombre().isBlank() || req.origen() == null || req.origen().isBlank()
                || req.destino() == null || req.destino().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Nombre, origen y destino son obligatorios.");
        }
        if (req.nombre().trim().length() > MAX_NOMBRE_RUTA || req.origen().trim().length() > MAX_TEXTO
                || req.destino().trim().length() > MAX_TEXTO) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El nombre, el origen o el destino son demasiado largos.");
        }
        if (req.criterio() != null && !req.criterio().isBlank() && !CRITERIOS.contains(req.criterio())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El criterio debe ser tiempo, precio o transbordos.");
        }
        return rutaRepo.save(new RutaGuardada(req.nombre().trim(), req.origen().trim(), req.destino().trim(), req.criterio(), u));
    }

    @PutMapping("/rutas/{id}")
    @Transactional
    public RutaGuardada renombrarRuta(@RequestHeader(value = "Authorization", required = false) String auth,
                                      @PathVariable Long id,
                                      @RequestBody Map<String, String> body) {
        Usuario u = servicioUsuarios.obtenerUsuarioPorToken(auth);
        RutaGuardada ruta = rutaRepo.findByIdAndUsuarioId(id, u.getId())
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Ruta guardada no encontrada."));
        String nuevoNombre = body.get("nombre");
        if (nuevoNombre == null || nuevoNombre.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El nuevo nombre no puede estar vacío.");
        }
        if (nuevoNombre.trim().length() > MAX_NOMBRE_RUTA) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El nombre es demasiado largo.");
        }
        ruta.setNombre(nuevoNombre.trim());
        return rutaRepo.save(ruta);
    }

    @DeleteMapping("/rutas/{id}")
    @Transactional
    public Map<String, String> eliminarRuta(@RequestHeader(value = "Authorization", required = false) String auth,
                                            @PathVariable Long id) {
        Usuario u = servicioUsuarios.obtenerUsuarioPorToken(auth);
        RutaGuardada ruta = rutaRepo.findByIdAndUsuarioId(id, u.getId())
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Ruta guardada no encontrada."));
        rutaRepo.delete(ruta);
        return Map.of("mensaje", "Ruta guardada eliminada.");
    }

    // --- US-027: TARJETA Y TÍTULO DE TRANSPORTE DEL VIAJERO ---

    public record TituloTransporteRequest(
        String tarjetaSoporte,
        String tipoTitulo,
        String zonaValidez,
        String trayectoOrigen,
        String trayectoDestino,
        String fechaCaducidad,
        Boolean avisosActivos
    ) {}

    @GetMapping("/titulo")
    public Map<String, Object> obtenerTitulo(@RequestHeader(value = "Authorization", required = false) String auth) {
        Usuario u = servicioUsuarios.obtenerUsuarioPorToken(auth);
        return respuestaTitulo(u);
    }

    @PutMapping("/titulo")
    @Transactional
    public Map<String, Object> guardarTitulo(@RequestHeader(value = "Authorization", required = false) String auth,
                                             @RequestBody TituloTransporteRequest req) {
        Usuario u = servicioUsuarios.obtenerUsuarioPorToken(auth);

        if (req.tipoTitulo() == null || !TITULOS_VALIDOS.contains(req.tipoTitulo().trim().toUpperCase())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Selecciona un tipo de título de transporte válido.");
        }
        if (req.tarjetaSoporte() == null || !TARJETAS_VALIDAS.contains(req.tarjetaSoporte().trim())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Elige una tarjeta de la lista.");
        }

        if ((req.trayectoOrigen() != null && req.trayectoOrigen().length() > MAX_TEXTO)
                || (req.trayectoDestino() != null && req.trayectoDestino().length() > MAX_TEXTO)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El nombre de la estación es demasiado largo.");
        }

        String zona = req.zonaValidez() != null && !req.zonaValidez().isBlank()
                ? req.zonaValidez().trim().toUpperCase() : null;
        if (zona != null && !ZONAS_VALIDAS.contains(zona)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "La zona seleccionada no es válida.");
        }

        LocalDate caducidad = null;
        if (req.fechaCaducidad() != null && !req.fechaCaducidad().isBlank()) {
            try {
                caducidad = LocalDate.parse(req.fechaCaducidad().trim());
            } catch (DateTimeParseException e) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "La fecha de caducidad no tiene formato válido (AAAA-MM-DD).");
            }
        }

        u.setTarjetaSoporte(req.tarjetaSoporte().trim());
        u.setTipoTituloTransporte(req.tipoTitulo().trim().toUpperCase());
        u.setZonaValidezTitulo(zona);
        u.setTrayectoOrigenTitulo(req.trayectoOrigen() != null && !req.trayectoOrigen().isBlank() ? req.trayectoOrigen().trim() : null);
        u.setTrayectoDestinoTitulo(req.trayectoDestino() != null && !req.trayectoDestino().isBlank() ? req.trayectoDestino().trim() : null);
        u.setFechaCaducidadTitulo(caducidad);
        if (req.avisosActivos() != null) {
            u.setAvisosTituloActivos(req.avisosActivos());
        }

        usuarioRepo.save(u);
        return respuestaTitulo(u);
    }

    @DeleteMapping("/titulo")
    @Transactional
    public Map<String, Object> eliminarTitulo(@RequestHeader(value = "Authorization", required = false) String auth) {
        Usuario u = servicioUsuarios.obtenerUsuarioPorToken(auth);
        u.setTarjetaSoporte(null);
        u.setTipoTituloTransporte(null);
        u.setZonaValidezTitulo(null);
        u.setTrayectoOrigenTitulo(null);
        u.setTrayectoDestinoTitulo(null);
        u.setFechaCaducidadTitulo(null);
        u.setAvisosTituloActivos(true);
        usuarioRepo.save(u);
        return respuestaTitulo(u);
    }

    private Map<String, Object> respuestaTitulo(Usuario u) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("configurado", u.getTipoTituloTransporte() != null);
        map.put("tarjetaSoporte", u.getTarjetaSoporte());
        map.put("tipoTitulo", u.getTipoTituloTransporte());
        map.put("zonaValidez", u.getZonaValidezTitulo());
        map.put("trayectoOrigen", u.getTrayectoOrigenTitulo());
        map.put("trayectoDestino", u.getTrayectoDestinoTitulo());
        map.put("fechaCaducidad", u.getFechaCaducidadTitulo() != null ? u.getFechaCaducidadTitulo().toString() : null);
        map.put("avisosActivos", u.isAvisosTituloActivos());
        return map;
    }
}