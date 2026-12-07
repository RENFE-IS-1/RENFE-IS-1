package com.backendapi.servicio;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import com.backendapi.modelo.EstacionFavorita;
import com.backendapi.modelo.LineaFrecuente;
import com.backendapi.modelo.Usuario;
import com.backendapi.repositorio.EstacionFavoritaRepository;
import com.backendapi.repositorio.LineaFrecuenteRepository;
import com.backendapi.repositorio.UsuarioRepository;

/**
 * US-013, criterio 8 (T-013.8): al borrar la cuenta se borran también los datos que se añadieron
 * después de US-013: las líneas frecuentes (US-016) y el título de transporte (US-027), además de
 * las estaciones favoritas. Base de datos en memoria propia, sin Internet.
 */
@SpringBootTest(properties = {
        "renfe.api.activo=false",
        "renfe.datos=src/test/resources/gtfs-pruebas/",
        "renfe.gtfs.directorio=target/gtfs-pruebas-descargas",
        "spring.datasource.url=jdbc:h2:mem:eliminar_cuenta_test;DB_CLOSE_DELAY=-1"
})
class EliminarCuentaTest {

    @Autowired private ServicioUsuarios servicio;
    @Autowired private UsuarioRepository usuarios;
    @Autowired private LineaFrecuenteRepository lineas;
    @Autowired private EstacionFavoritaRepository favoritas;

    @Test
    void eliminarCuenta_borraLineasFrecuentesFavoritasYTitulo() {
        String email = "borrar_" + System.nanoTime() + "@cercanias.es";
        Usuario u = servicio.registrarViajero("Borrar", email, "Clave1234!", true);
        u.setTipoTituloTransporte("ABONO_TRANSPORTE");
        u.setZonaValidezTitulo("B1");
        usuarios.save(u);
        lineas.save(new LineaFrecuente("C3", u));
        favoritas.save(new EstacionFavorita("18000", "Madrid-Atocha", u));
        String token = (String) servicio.iniciarSesion(email, "Clave1234!").get("token");

        servicio.eliminarCuenta("Bearer " + token);

        assertTrue(usuarios.findByEmailIgnoreCase(email).isEmpty(), "La cuenta, con su título, ya no existe");
        assertTrue(lineas.findByUsuarioId(u.getId()).isEmpty(), "Sus líneas frecuentes se han borrado");
        assertTrue(favoritas.findByUsuarioId(u.getId()).isEmpty(), "Sus favoritas se han borrado");
    }
}
