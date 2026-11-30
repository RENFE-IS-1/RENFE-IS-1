package com.backendapi.repositorio;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;

import com.backendapi.modelo.LineaFrecuente;
import com.backendapi.modelo.RolUsuario;
import com.backendapi.modelo.Usuario;

/**
 * Tests de LineaFrecuenteRepository (US-016).
 *
 * Usa una base de datos H2 en memoria propia, para no escribir datos de prueba en data/usuarios_db,
 * y los horarios inventados de src/test/resources, así que no necesita Internet.
 */
@SpringBootTest(properties = {
        "renfe.api.activo=false",
        "renfe.datos=src/test/resources/gtfs-pruebas/",
        "renfe.gtfs.directorio=target/gtfs-pruebas-descargas",
        "spring.datasource.url=jdbc:h2:mem:lineas_frecuentes_test;DB_CLOSE_DELAY=-1"
})
class LineaFrecuenteRepositoryTest {

    @Autowired
    private LineaFrecuenteRepository repositorio;

    @Autowired
    private UsuarioRepository usuarios;

    private Usuario ana;
    private Usuario luis;

    /** Crea dos viajeros nuevos antes de cada test para que no se mezclen los datos entre tests. */
    @BeforeEach
    void crearUsuarios() {
        long n = System.nanoTime();
        ana = usuarios.save(new Usuario("Ana", "ana_" + n + "@cercanias.es", "hash", RolUsuario.VIAJERO, true));
        luis = usuarios.save(new Usuario("Luis", "luis_" + n + "@cercanias.es", "hash", RolUsuario.VIAJERO, true));
    }

    /** Cada usuario ve solo sus propias líneas. */
    @Test
    void findByUsuarioId_devuelveSoloLasLineasDelUsuario() {
        repositorio.save(new LineaFrecuente("C3", ana));
        repositorio.save(new LineaFrecuente("C5", ana));
        repositorio.save(new LineaFrecuente("C1", luis));

        List<String> deAna = repositorio.findByUsuarioId(ana.getId()).stream().map(LineaFrecuente::getLinea).sorted().toList();

        assertEquals(List.of("C3", "C5"), deAna);
        assertEquals(1, repositorio.findByUsuarioId(luis.getId()).size());
    }

    /** La base de datos impide guardar la misma línea dos veces para el mismo usuario. */
    @Test
    void mismaLineaDosVeces_laRechazaLaBaseDeDatos() {
        repositorio.save(new LineaFrecuente("C3", ana));

        assertThrows(DataIntegrityViolationException.class,
                () -> repositorio.save(new LineaFrecuente("C3", ana)));
    }

    /** Dos usuarios distintos sí pueden tener la misma línea. */
    @Test
    void mismaLineaEnDosUsuarios_seGuarda() {
        repositorio.save(new LineaFrecuente("C3", ana));
        repositorio.save(new LineaFrecuente("C3", luis));

        assertEquals(1, repositorio.findByUsuarioId(ana.getId()).size());
        assertEquals(1, repositorio.findByUsuarioId(luis.getId()).size());
    }

    /** Al borrar la cuenta se borran también sus líneas frecuentes. */
    @Test
    void borrarUsuario_borraSusLineas() {
        repositorio.save(new LineaFrecuente("C3", ana));

        usuarios.delete(usuarios.findById(ana.getId()).orElseThrow());

        assertTrue(repositorio.findByUsuarioId(ana.getId()).isEmpty());
    }

    /** Un usuario nuevo empieza sin avisos ni consentimiento; activarlos guarda ambos y desactivarlos los quita. */
    @Test
    void avisos_empiezanDesactivadosYSeGuardanAlCambiarlos() {
        Usuario leido = usuarios.findById(ana.getId()).orElseThrow();
        assertFalse(leido.isAvisosActivos());
        assertFalse(leido.isConsentimientoAvisosEmail());

        leido.cambiarAvisos(true);
        usuarios.save(leido);
        Usuario activado = usuarios.findById(ana.getId()).orElseThrow();
        assertTrue(activado.isAvisosActivos());
        assertTrue(activado.isConsentimientoAvisosEmail());

        activado.cambiarAvisos(false);
        usuarios.save(activado);
        Usuario desactivado = usuarios.findById(ana.getId()).orElseThrow();
        assertFalse(desactivado.isAvisosActivos());
        assertFalse(desactivado.isConsentimientoAvisosEmail());
    }
}
