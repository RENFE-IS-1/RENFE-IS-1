package com.backendapi.controlador;

import com.backendapi.modelo.LineaFrecuente;
import com.backendapi.modelo.Usuario;
import com.backendapi.repositorio.LineaFrecuenteRepository;
import com.backendapi.repositorio.UsuarioRepository;
import com.backendapi.servicio.ServicioUsuarios;
import modelo.Linea;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import repositorio.RedTransporte;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Líneas frecuentes de un viajero y sus avisos (US-016). Como las favoritas y las rutas guardadas,
 * cada operación saca el usuario del token y solo toca sus propios datos; sin sesión responde 401.
 *
 * Solo se aceptan líneas que existen en los horarios cargados, con la misma regla que las
 * incidencias, para que luego se puedan cruzar las líneas del usuario con las incidencias (US-031).
 * Por ahora no se envía ningún email: solo se guarda si el usuario quiere avisos y si ha dado su
 * consentimiento, que es lo que necesitará US-018.
 */
@RestController
@RequestMapping("/api/usuarios")
@CrossOrigin(origins = "*")
public class LineasFrecuentesController {

    /** Separa el número y la letra de una línea ("C4a" → 4 y "a") para ordenarlas como en el plano. */
    private static final Pattern PATRON_LINEA = Pattern.compile("C(\\d+)(.*)", Pattern.CASE_INSENSITIVE);

    private final ServicioUsuarios servicioUsuarios;
    private final LineaFrecuenteRepository lineaRepo;
    private final UsuarioRepository usuarioRepo;
    private final RedTransporte red;

    /** Spring inyecta aquí los servicios y repositorios que usa el controlador. */
    public LineasFrecuentesController(ServicioUsuarios servicioUsuarios, LineaFrecuenteRepository lineaRepo,
                                      UsuarioRepository usuarioRepo, RedTransporte red) {
        this.servicioUsuarios = servicioUsuarios;
        this.lineaRepo = lineaRepo;
        this.usuarioRepo = usuarioRepo;
        this.red = red;
    }

    /** Cuerpo de PUT /lineas: la lista completa de líneas que el usuario quiere tener. */
    public record LineasRequest(List<String> lineas) {}

    /** Cuerpo de PUT /avisos: si quiere los avisos y si da su consentimiento explícito. */
    public record AvisosRequest(Boolean activos, Boolean consentimiento) {}

    /** Respuesta común: las líneas suscritas y el estado de los avisos, para el panel personal (criterio 4). */
    public record ResumenLineas(List<String> lineas, boolean avisosActivos, boolean consentimientoAvisosEmail) {}

    /** Devuelve las líneas frecuentes del usuario y si tiene los avisos activos; lo usa el panel personal. */
    @GetMapping("/lineas")
    public ResumenLineas listarLineas(@RequestHeader(value = "Authorization", required = false) String auth) {
        Usuario u = servicioUsuarios.obtenerUsuarioPorToken(auth);
        return resumen(u);
    }

    /**
     * Sustituye las líneas frecuentes del usuario por las que envía (criterios 1 y 3). Una lista vacía
     * las quita todas. Solo borra las que ya no están y añade las nuevas, para no chocar con la
     * restricción de línea única al guardar la misma línea otra vez.
     */
    @PutMapping("/lineas")
    @Transactional
    public ResumenLineas guardarLineas(@RequestHeader(value = "Authorization", required = false) String auth,
                                       @RequestBody(required = false) LineasRequest req) {
        Usuario u = servicioUsuarios.obtenerUsuarioPorToken(auth);
        if (req == null || req.lineas() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Falta la lista de líneas.");
        }
        Set<String> nuevas = normalizarLineas(req.lineas());

        List<LineaFrecuente> actuales = lineaRepo.findByUsuarioId(u.getId());
        Set<String> yaGuardadas = new HashSet<>();
        for (LineaFrecuente actual : actuales) {
            if (nuevas.contains(actual.getLinea())) yaGuardadas.add(actual.getLinea());
            else lineaRepo.delete(actual);
        }
        for (String linea : nuevas) {
            if (!yaGuardadas.contains(linea)) lineaRepo.save(new LineaFrecuente(linea, u));
        }
        return resumen(u);
    }

    /**
     * Activa o desactiva los avisos de las líneas frecuentes (criterios 2 y 3). Para activarlos hace
     * falta el consentimiento explícito y al menos una línea; desactivarlos siempre se puede.
     */
    @PutMapping("/avisos")
    @Transactional
    public ResumenLineas cambiarAvisos(@RequestHeader(value = "Authorization", required = false) String auth,
                                       @RequestBody(required = false) AvisosRequest req) {
        Usuario u = servicioUsuarios.obtenerUsuarioPorToken(auth);
        if (req == null || req.activos() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Indica si quieres activar o desactivar los avisos.");
        }
        if (req.activos()) {
            if (!Boolean.TRUE.equals(req.consentimiento())) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "Para activar los avisos debes dar tu consentimiento expreso.");
            }
            if (lineaRepo.findByUsuarioId(u.getId()).isEmpty()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "Elige al menos una línea frecuente antes de activar los avisos.");
            }
        }
        u.cambiarAvisos(req.activos());
        usuarioRepo.save(u);
        return resumen(u);
    }

    /** Monta la respuesta con las líneas ordenadas y el estado de los avisos; la usan los tres endpoints. */
    private ResumenLineas resumen(Usuario u) {
        List<String> lineas = lineaRepo.findByUsuarioId(u.getId()).stream()
                .map(LineaFrecuente::getLinea)
                .sorted(LineasFrecuentesController::compararLineas)
                .toList();
        return new ResumenLineas(lineas, u.isAvisosActivos(), u.isConsentimientoAvisosEmail());
    }

    /**
     * Comprueba que cada línea existe en los horarios y la devuelve con su nombre exacto ("c4A" → "C4a").
     * Quita repetidas. Si aún no hay horarios cargados responde 503, porque no se puede validar.
     */
    private Set<String> normalizarLineas(List<String> pedidas) {
        Map<String, String> existentes = new HashMap<>();
        for (Linea l : red.getAllLineas()) {
            String nombre = l.getShortName() == null ? null : l.getShortName().trim();
            if (nombre != null && !nombre.isEmpty()) existentes.put(nombre.toLowerCase(Locale.ROOT), nombre);
        }
        if (existentes.isEmpty() && !pedidas.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Todavía no se han cargado los horarios; inténtalo de nuevo en unos minutos.");
        }
        Set<String> resultado = new LinkedHashSet<>();
        for (String pedida : pedidas) {
            String nombre = pedida == null ? null : existentes.get(pedida.trim().toLowerCase(Locale.ROOT));
            if (nombre == null) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "La línea " + pedida + " no existe.");
            }
            resultado.add(nombre);
        }
        return resultado;
    }

    /** Ordena las líneas por número y luego por letra (C2, C4a, C4b, C10), como en el plano de Cercanías. */
    static int compararLineas(String a, String b) {
        Matcher ma = PATRON_LINEA.matcher(a);
        Matcher mb = PATRON_LINEA.matcher(b);
        if (ma.matches() && mb.matches()) {
            int porNumero = Integer.compare(Integer.parseInt(ma.group(1)), Integer.parseInt(mb.group(1)));
            return porNumero != 0 ? porNumero : ma.group(2).compareToIgnoreCase(mb.group(2));
        }
        return a.compareToIgnoreCase(b);
    }
}
