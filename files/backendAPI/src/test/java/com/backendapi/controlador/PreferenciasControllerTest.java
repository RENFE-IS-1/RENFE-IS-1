package com.backendapi.controlador;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import com.fasterxml.jackson.databind.ObjectMapper;

@SpringBootTest(properties = {"renfe.api.activo=false", "renfe.datos=src/test/resources/gtfs-pruebas/", "renfe.gtfs.directorio=target/gtfs-pruebas-descargas",
        // Base de datos en memoria: la prueba no escribe en data/usuarios_db (TT-M.2)
        "spring.datasource.url=jdbc:h2:mem:preferencias_controller_test;DB_CLOSE_DELAY=-1"})
class PreferenciasControllerTest {

    @Autowired
    private WebApplicationContext context;

    private final ObjectMapper objectMapper = new ObjectMapper();

    private MockMvc mockMvc;
    private String authHeader;

    @BeforeEach
    void registrarYAutenticarViajero() throws Exception {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();

        String email = "pref_" + System.nanoTime() + "@cercanias.es";

        mockMvc.perform(post("/api/auth/registro")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {
                          "nombre": "Carlos Cercanías",
                          "email": "%s",
                          "password": "Password123!",
                          "aceptaPrivacidad": true
                        }
                        """.formatted(email)))
                .andExpect(status().isCreated());

        MvcResult loginResult = mockMvc.perform(post("/api/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"email": "%s", "password": "Password123!"}
                        """.formatted(email)))
                .andExpect(status().isOk())
                .andReturn();

        String token = objectMapper.readTree(loginResult.getResponse().getContentAsString())
                .get("token").asText();
        authHeader = "Bearer " + token;
    }

    @Test
    void gestionarEstacionesFavoritas() throws Exception {
        // Añadir favorita (US-014)
        mockMvc.perform(post("/api/usuarios/favoritos")
                .header("Authorization", authHeader)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"stopId": "18000", "nombreEstacion": "Atocha Cercanías"}
                        """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.stopId").value("18000"));

        // Listar favoritas
        mockMvc.perform(get("/api/usuarios/favoritos")
                .header("Authorization", authHeader))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].nombreEstacion").value("Atocha Cercanías"));

        // Eliminar favorita
        mockMvc.perform(delete("/api/usuarios/favoritos/18000")
                .header("Authorization", authHeader))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/usuarios/favoritos")
                .header("Authorization", authHeader))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isEmpty());
    }

    @Test
    void gestionarRutasGuardadas() throws Exception {
        // Guardar ruta (US-015)
        MvcResult creada = mockMvc.perform(post("/api/usuarios/rutas")
                .header("Authorization", authHeader)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {
                          "nombre": "Casa - Universidad",
                          "origen": "Atocha",
                          "destino": "Cantoblanco",
                          "criterio": "tiempo"
                        }
                        """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.nombre").value("Casa - Universidad"))
                .andReturn();

        long rutaId = objectMapper.readTree(creada.getResponse().getContentAsString())
                .get("id").asLong();

        // Renombrar ruta
        mockMvc.perform(put("/api/usuarios/rutas/" + rutaId)
                .header("Authorization", authHeader)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"nombre": "Ruta diaria"}
                        """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.nombre").value("Ruta diaria"));

        // Eliminar ruta
        mockMvc.perform(delete("/api/usuarios/rutas/" + rutaId)
                .header("Authorization", authHeader))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/usuarios/rutas")
                .header("Authorization", authHeader))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isEmpty());
    }

    // ---- Casos límite añadidos en la revisión del código ----

    @Test
    void sinCabeceraAuthorization_devuelve401() throws Exception {
        mockMvc.perform(get("/api/usuarios/favoritos")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/usuarios/rutas")).andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/usuarios/rutas")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"nombre": "Casa", "origen": "Atocha", "destino": "Sol"}
                        """))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void guardarRuta_rechazaCriterioDesconocidoYTextosDemasiadoLargos() throws Exception {
        mockMvc.perform(post("/api/usuarios/rutas")
                .header("Authorization", authHeader)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"nombre": "Casa", "origen": "Atocha", "destino": "Sol", "criterio": "velocidad"}
                        """))
                .andExpect(status().isBadRequest());

        mockMvc.perform(post("/api/usuarios/rutas")
                .header("Authorization", authHeader)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"nombre": "%s", "origen": "Atocha", "destino": "Sol"}
                        """.formatted("x".repeat(101))))
                .andExpect(status().isBadRequest());

        mockMvc.perform(post("/api/usuarios/rutas")
                .header("Authorization", authHeader)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"nombre": "Casa", "origen": "  ", "destino": "Sol"}
                        """))
                .andExpect(status().isBadRequest());
    }

    @Test
    void anadirFavorita_rechazaIdentificadorDemasiadoLargo() throws Exception {
        mockMvc.perform(post("/api/usuarios/favoritos")
                .header("Authorization", authHeader)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"stopId": "%s", "nombreEstacion": "Atocha"}
                        """.formatted("1".repeat(51))))
                .andExpect(status().isBadRequest());
    }

    @Test
    void rutaDeOtroUsuario_noSePuedeRenombrarNiBorrar() throws Exception {
        MvcResult creada = mockMvc.perform(post("/api/usuarios/rutas")
                .header("Authorization", authHeader)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"nombre": "Trabajo", "origen": "Atocha", "destino": "Chamartín"}
                        """))
                .andExpect(status().isCreated())
                .andReturn();
        long id = objectMapper.readTree(creada.getResponse().getContentAsString()).get("id").asLong();

        // Segundo viajero
        String otroEmail = "otro_" + System.nanoTime() + "@cercanias.es";
        mockMvc.perform(post("/api/auth/registro")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"nombre": "Otra", "email": "%s", "password": "Password123!", "aceptaPrivacidad": true}
                        """.formatted(otroEmail)))
                .andExpect(status().isCreated());
        MvcResult login = mockMvc.perform(post("/api/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"email": "%s", "password": "Password123!"}
                        """.formatted(otroEmail)))
                .andReturn();
        String otroAuth = "Bearer " + objectMapper.readTree(login.getResponse().getContentAsString()).get("token").asText();

        mockMvc.perform(put("/api/usuarios/rutas/" + id)
                .header("Authorization", otroAuth)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"nombre": "Robada"}
                        """))
                .andExpect(status().isNotFound());
        mockMvc.perform(delete("/api/usuarios/rutas/" + id).header("Authorization", otroAuth))
                .andExpect(status().isNotFound());

        // La ruta sigue siendo del primer usuario, con su nombre
        mockMvc.perform(get("/api/usuarios/rutas").header("Authorization", authHeader))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].nombre").value("Trabajo"));
    }

    /** US-027, criterios 1, 2, 3 y 7: guardar, ver, cambiar y borrar la tarjeta y el título. */
    @Test
    void gestionarTarjetaYTituloDeTransporte() throws Exception {
        // Sin título guardado
        mockMvc.perform(get("/api/usuarios/titulo").header("Authorization", authHeader))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.configurado").value(false));

        // Guardar un abono de zona B1 con caducidad
        mockMvc.perform(put("/api/usuarios/titulo")
                .header("Authorization", authHeader)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"tarjetaSoporte": "Tarjeta Transporte Público (CRTM)", "tipoTitulo": "ABONO_TRANSPORTES",
                         "zonaValidez": "b1", "fechaCaducidad": "2026-12-31", "avisosActivos": true}
                        """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.configurado").value(true))
                .andExpect(jsonPath("$.zonaValidez").value("B1"))
                .andExpect(jsonPath("$.fechaCaducidad").value("2026-12-31"));

        // Cambiarlo por un Bonotren con trayecto y desactivar los avisos
        mockMvc.perform(put("/api/usuarios/titulo")
                .header("Authorization", authHeader)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"tarjetaSoporte": "+Renfe & Tú personalizada", "tipoTitulo": "BONOTREN",
                         "trayectoOrigen": "Atocha", "trayectoDestino": "Getafe Centro", "avisosActivos": false}
                        """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tipoTitulo").value("BONOTREN"))
                .andExpect(jsonPath("$.trayectoDestino").value("Getafe Centro"))
                .andExpect(jsonPath("$.avisosActivos").value(false));

        // Borrarlo
        mockMvc.perform(delete("/api/usuarios/titulo").header("Authorization", authHeader))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.configurado").value(false));
    }

    /** US-027, criterios 2 y 3: la tarjeta, el título y la zona solo se aceptan de sus listas. */
    @Test
    void tituloDeTransporteRechazaValoresFueraDeLasListas() throws Exception {
        String[] peticiones = {
                """
                {"tarjetaSoporte": "Tarjeta inventada", "tipoTitulo": "ABONO_TRANSPORTES", "zonaValidez": "A"}
                """,
                """
                {"tarjetaSoporte": "Tarjeta Multi", "tipoTitulo": "ABONO_ANUAL"}
                """,
                """
                {"tarjetaSoporte": "Tarjeta Multi", "tipoTitulo": "ABONO_TRANSPORTES", "zonaValidez": "Z9"}
                """,
                """
                {"tarjetaSoporte": "Tarjeta Multi", "tipoTitulo": "ABONO_TRANSPORTES", "fechaCaducidad": "31/12/2026"}
                """
        };
        for (String peticion : peticiones) {
            mockMvc.perform(put("/api/usuarios/titulo")
                    .header("Authorization", authHeader)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(peticion))
                    .andExpect(status().isBadRequest());
        }
    }

    /** US-027, criterio 1: sin sesión no se puede guardar ni consultar el título. */
    @Test
    void tituloDeTransporteSinSesion_401() throws Exception {
        mockMvc.perform(get("/api/usuarios/titulo")).andExpect(status().isUnauthorized());
    }
}
