package com.backendapi.controlador;

import com.backendapi.ActualizadorHorarios;
import com.backendapi.ActualizadorTiempoReal;
import com.backendapi.modelo.EstadoHorarios;

import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.HashMap;
import java.util.Map;

/**
 * US-033 y US-032: dice si los horarios y el tiempo real están al día, para que la web pueda avisar al viajero.
 */
@RestController
@RequestMapping("/api")
@CrossOrigin(origins = "*")
public class EstadoDatosController {

    private final ActualizadorHorarios actualizador;
    private final ActualizadorTiempoReal actualizadorTiempoReal;

    public EstadoDatosController(ActualizadorHorarios actualizador,
                                 ActualizadorTiempoReal actualizadorTiempoReal) {
        this.actualizador = actualizador;
        this.actualizadorTiempoReal = actualizadorTiempoReal;
    }

    /** Validez de los horarios, de dónde salen y cómo fue la última comprobación. */
    @GetMapping("/estado-datos")
    public EstadoHorarios estadoDatos() {
        return actualizador.estado();
    }

    /** US-032: Estado de la conexión en tiempo real con Renfe y marca temporal de última actualización. */
    @GetMapping("/estado-tiempo-real")
    public Map<String, Object> estadoTiempoReal() {
        Map<String, Object> estado = new HashMap<>();
        long ultimaMs = actualizadorTiempoReal.getUltimaActualizacionExitosaMs();
        boolean activo = actualizadorTiempoReal.isTiempoRealOperativo() && ultimaMs > 0;

        estado.put("activo", activo);
        estado.put("ultimaActualizacionMs", ultimaMs > 0 ? ultimaMs : null);
        return estado;
    }
}