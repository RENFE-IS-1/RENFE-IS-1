package com.backendapi.controlador;

import com.backendapi.ActualizadorHorarios;
import com.backendapi.modelo.EstadoHorarios;

import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * US-033: dice si los horarios están al día, para que la web pueda avisar al viajero.
 */
@RestController
@RequestMapping("/api")
@CrossOrigin(origins = "*")
public class EstadoDatosController {

    private final ActualizadorHorarios actualizador;

    public EstadoDatosController(ActualizadorHorarios actualizador) {
        this.actualizador = actualizador;
    }

    /** Validez de los horarios, de dónde salen y cómo fue la última comprobación. */
    @GetMapping("/estado-datos")
    public EstadoHorarios estadoDatos() {
        return actualizador.estado();
    }
}
