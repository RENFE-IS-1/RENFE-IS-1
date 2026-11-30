package com.backendapi.repositorio;

import com.backendapi.modelo.LineaFrecuente;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;

/** Acceso a las líneas frecuentes de los viajeros (US-016). */
public interface LineaFrecuenteRepository extends JpaRepository<LineaFrecuente, Long> {

    /** Devuelve las líneas frecuentes de un usuario; lo necesitamos para mostrarlas y para cambiarlas. */
    List<LineaFrecuente> findByUsuarioId(Long usuarioId);
}
