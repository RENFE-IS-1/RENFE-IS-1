package com.backendapi.modelo;

import jakarta.persistence.*;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "usuarios")
public class Usuario {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String nombre;

    @Column(nullable = false, unique = true)
    private String email;

    @Column(nullable = false)
    private String passwordHash;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private RolUsuario rol;

    @Column(nullable = false)
    private boolean aceptaPrivacidad;

    @Column(nullable = false)
    private LocalDateTime fechaRegistro;

    @OneToMany(mappedBy = "usuario", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<EstacionFavorita> estacionesFavoritas = new ArrayList<>();

    @OneToMany(mappedBy = "usuario", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<RutaGuardada> rutasGuardadas = new ArrayList<>();

    // Líneas frecuentes (US-016): se borran junto con la cuenta
    @OneToMany(mappedBy = "usuario", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<LineaFrecuente> lineasFrecuentes = new ArrayList<>();

    // Avisos de las líneas frecuentes (US-016). Son Boolean y no boolean para que la columna admita
    // null: así H2 puede añadirla a una tabla que ya tiene usuarios guardados; null cuenta como false
    private Boolean avisosActivos;
    private Boolean consentimientoAvisosEmail;

    // --- US-027: Tarjeta y título de transporte del viajero ---
    private String tarjetaSoporte;
    private String tipoTituloTransporte;
    private String zonaValidezTitulo;
    private String trayectoOrigenTitulo;
    private String trayectoDestinoTitulo;
    private LocalDate fechaCaducidadTitulo;
    private Boolean avisosTituloActivos;

    public Usuario() {}

    public Usuario(String nombre, String email, String passwordHash, RolUsuario rol, boolean aceptaPrivacidad) {
        this.nombre = nombre;
        this.email = email.toLowerCase().trim();
        this.passwordHash = passwordHash;
        this.rol = rol;
        this.aceptaPrivacidad = aceptaPrivacidad;
        this.fechaRegistro = LocalDateTime.now();
    }

    public Long getId() { return id; }
    public String getNombre() { return nombre; }
    public void setNombre(String nombre) { this.nombre = nombre; }
    public String getEmail() { return email; }
    public void setEmail(String email) { this.email = email; }
    public String getPasswordHash() { return passwordHash; }
    public void setPasswordHash(String passwordHash) { this.passwordHash = passwordHash; }
    public RolUsuario getRol() { return rol; }
    public void setRol(RolUsuario rol) { this.rol = rol; }
    public boolean isAceptaPrivacidad() { return aceptaPrivacidad; }
    public void setAceptaPrivacidad(boolean aceptaPrivacidad) { this.aceptaPrivacidad = aceptaPrivacidad; }
    public LocalDateTime getFechaRegistro() { return fechaRegistro; }

    /** Indica si el usuario quiere recibir avisos de sus líneas frecuentes; los usuarios antiguos (null) no los tienen. */
    public boolean isAvisosActivos() { return Boolean.TRUE.equals(avisosActivos); }

    /** Indica si el usuario ha dado su consentimiento explícito para recibir avisos por email (criterio 2 de US-016). */
    public boolean isConsentimientoAvisosEmail() { return Boolean.TRUE.equals(consentimientoAvisosEmail); }

    /**
     * Activa o desactiva los avisos de las líneas frecuentes. Al activarlos se guarda el consentimiento;
     * al desactivarlos se retira, para que no quede un consentimiento que el usuario ya no quiere dar.
     */
    public void cambiarAvisos(boolean activos) {
        this.avisosActivos = activos;
        this.consentimientoAvisosEmail = activos;
    }

    // --- Getters y Setters US-027 ---
    public String getTarjetaSoporte() { return tarjetaSoporte; }
    public void setTarjetaSoporte(String tarjetaSoporte) { this.tarjetaSoporte = tarjetaSoporte; }

    public String getTipoTituloTransporte() { return tipoTituloTransporte; }
    public void setTipoTituloTransporte(String tipoTituloTransporte) { this.tipoTituloTransporte = tipoTituloTransporte; }

    public String getZonaValidezTitulo() { return zonaValidezTitulo; }
    public void setZonaValidezTitulo(String zonaValidezTitulo) { this.zonaValidezTitulo = zonaValidezTitulo; }

    public String getTrayectoOrigenTitulo() { return trayectoOrigenTitulo; }
    public void setTrayectoOrigenTitulo(String trayectoOrigenTitulo) { this.trayectoOrigenTitulo = trayectoOrigenTitulo; }

    public String getTrayectoDestinoTitulo() { return trayectoDestinoTitulo; }
    public void setTrayectoDestinoTitulo(String trayectoDestinoTitulo) { this.trayectoDestinoTitulo = trayectoDestinoTitulo; }

    public LocalDate getFechaCaducidadTitulo() { return fechaCaducidadTitulo; }
    public void setFechaCaducidadTitulo(LocalDate fechaCaducidadTitulo) { this.fechaCaducidadTitulo = fechaCaducidadTitulo; }

    /** Por defecto los avisos de validez están activos salvo que el usuario los desactive explícitamente. */
    public boolean isAvisosTituloActivos() { return !Boolean.FALSE.equals(avisosTituloActivos); }
    public void setAvisosTituloActivos(Boolean avisosTituloActivos) { this.avisosTituloActivos = avisosTituloActivos; }
}