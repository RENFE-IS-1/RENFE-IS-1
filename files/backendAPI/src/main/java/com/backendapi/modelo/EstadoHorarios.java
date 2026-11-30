package com.backendapi.modelo;

import java.time.Instant;
import java.time.LocalDate;

/**
 * US-033: estado de los horarios GTFS que usa la app, para GET /api/estado-datos y para el aviso
 * de la web.
 *
 * @param estado              VIGENTE, POR_CADUCAR (quedan menos de 3 días), CADUCADO o SIN_DATOS
 * @param mensaje             frase lista para enseñar al usuario
 * @param validoDesde         primer día con horarios
 * @param validoHasta         último día con horarios
 * @param diasRestantes       días desde hoy hasta validoHasta (0 = hoy es el último; negativo = caducado)
 * @param origen              DESCARGA, REPOSITORIO o NINGUNO: de dónde salen los horarios en uso
 * @param fechaCopia          cuándo se descargó la copia en uso
 * @param ultimaComprobacion  última vez que se comprobó la vigencia
 * @param ultimaActualizacion última vez que se cambiaron los horarios por unos descargados
 * @param ultimoError         motivo del último intento fallido (null si el último fue bien)
 * @param ultimoFallo         cuándo falló el último intento
 */
public record EstadoHorarios(String estado, String mensaje, LocalDate validoDesde, LocalDate validoHasta,
                             Long diasRestantes, String origen, Instant fechaCopia, Instant ultimaComprobacion,
                             Instant ultimaActualizacion, String ultimoError, Instant ultimoFallo) {

    public static final String VIGENTE = "VIGENTE";
    public static final String POR_CADUCAR = "POR_CADUCAR";
    public static final String CADUCADO = "CADUCADO";
    public static final String SIN_DATOS = "SIN_DATOS";
}
