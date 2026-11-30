package com.backendapi.modelo;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.*;

/**
 * Línea de Cercanías que un viajero ha marcado como frecuente (US-016). Sirve para mostrarle
 * solo las incidencias que le afectan (US-031) y, más adelante, para los avisos por email (US-018).
 * Un usuario no puede tener la misma línea dos veces.
 */
@Entity
@Table(name = "lineas_frecuentes", uniqueConstraints = {
    @UniqueConstraint(columnNames = {"usuario_id", "linea"})
})
public class LineaFrecuente {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** Nombre comercial de la línea, tal como aparece en los horarios (p. ej. "C3", "C4a"). */
    @Column(nullable = false, length = 10)
    private String linea;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "usuario_id", nullable = false)
    @JsonIgnore
    private Usuario usuario;

    /** Constructor vacío que necesita JPA para crear el objeto al leerlo de la base de datos. */
    public LineaFrecuente() {}

    /** Crea la suscripción de un usuario a una línea; lo usa el controlador al guardar sus líneas. */
    public LineaFrecuente(String linea, Usuario usuario) {
        this.linea = linea;
        this.usuario = usuario;
    }

    /** Identificador en la base de datos. */
    public Long getId() { return id; }

    /** Nombre de la línea suscrita; lo necesitamos para listar y comparar las líneas del usuario. */
    public String getLinea() { return linea; }

    /** Usuario al que pertenece la línea; no se envía en el JSON. */
    public Usuario getUsuario() { return usuario; }
}
