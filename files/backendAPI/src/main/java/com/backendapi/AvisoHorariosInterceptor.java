package com.backendapi;

import com.backendapi.modelo.EstadoHorarios;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * US-033: añade a las respuestas de rutas y llegadas dos cabeceras con el estado de los horarios,
 * sin cambiar el JSON que ya usan la web y los tests:
 * - X-Horarios-Estado: VIGENTE, POR_CADUCAR, CADUCADO o SIN_DATOS
 * - X-Horarios-Validos-Hasta: último día con horarios (AAAA-MM-DD), si lo hay
 */
public class AvisoHorariosInterceptor implements HandlerInterceptor {

    public static final String CABECERA_ESTADO = "X-Horarios-Estado";
    public static final String CABECERA_VALIDOS_HASTA = "X-Horarios-Validos-Hasta";

    private final ActualizadorHorarios actualizador;

    public AvisoHorariosInterceptor(ActualizadorHorarios actualizador) {
        this.actualizador = actualizador;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        EstadoHorarios estado = actualizador.estado();
        response.setHeader(CABECERA_ESTADO, estado.estado());
        if (estado.validoHasta() != null) response.setHeader(CABECERA_VALIDOS_HASTA, estado.validoHasta().toString());
        return true;
    }
}
