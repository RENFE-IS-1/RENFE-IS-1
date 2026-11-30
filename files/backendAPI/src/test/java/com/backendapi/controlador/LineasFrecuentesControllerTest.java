package com.backendapi.controlador;

import static org.junit.jupiter.api.Assertions.*;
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
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Tests de los endpoints de líneas frecuentes y avisos (US-016) con la aplicación completa.
 * Los horarios de prueba solo tienen las líneas C1, C3 y C5.
 */
@SpringBootTest(properties = {
        "renfe.api.activo=false",
        "renfe.datos=src/test/resources/gtfs-pruebas/",
        "renfe.gtfs.directorio=target/gtfs-pruebas-descargas",
        "spring.datasource.url=jdbc:h2:mem:lineas_frecuentes_controller_test;DB_CLOSE_DELAY=-1"
})
class LineasFrecuentesControllerTest {

    @Autowired
    private WebApplicationContext context;

    private final ObjectMapper objectMapper = new ObjectMapper();

    private MockMvc mockMvc;
    private String authHeader;

    /** Registra un viajero nuevo e inicia sesión antes de cada test, para tener un token válido. */
    @BeforeEach
    void registrarYAutenticarViajero() throws Exception {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
        String email = "lineas_" + System.nanoTime() + "@cercanias.es";

        mockMvc.perform(post("/api/auth/registro")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"nombre": "Lucía", "email": "%s", "password": "Password123!", "aceptaPrivacidad": true}
                        """.formatted(email)))
                .andExpect(status().isCreated());

        MvcResult login = mockMvc.perform(post("/api/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"email": "%s", "password": "Password123!"}
                        """.formatted(email)))
                .andExpect(status().isOk())
                .andReturn();
        authHeader = "Bearer " + objectMapper.readTree(login.getResponse().getContentAsString()).get("token").asText();
    }

    /** Envía PUT /api/usuarios/lineas con la lista indicada; lo usan varios tests. */
    private ResultActions guardarLineas(String jsonLineas) throws Exception {
        return mockMvc.perform(put("/api/usuarios/lineas")
                .header("Authorization", authHeader)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"lineas\": " + jsonLineas + "}"));
    }

    /** Envía PUT /api/usuarios/avisos; lo usan los tests de activar y desactivar avisos. */
    private ResultActions cambiarAvisos(boolean activos, boolean consentimiento) throws Exception {
        return mockMvc.perform(put("/api/usuarios/avisos")
                .header("Authorization", authHeader)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"activos\": %s, \"consentimiento\": %s}".formatted(activos, consentimiento)));
    }

    /** Sin sesión no se puede consultar ni cambiar nada (criterio 1: con la sesión iniciada). */
    @Test
    void sinSesion_responde401() throws Exception {
        mockMvc.perform(get("/api/usuarios/lineas")).andExpect(status().isUnauthorized());
        mockMvc.perform(put("/api/usuarios/lineas")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"lineas\": [\"C3\"]}"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(put("/api/usuarios/avisos")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"activos\": false}"))
                .andExpect(status().isUnauthorized());
    }

    /** Un usuario nuevo no tiene líneas ni avisos. */
    @Test
    void usuarioNuevo_sinLineasNiAvisos() throws Exception {
        mockMvc.perform(get("/api/usuarios/lineas").header("Authorization", authHeader))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lineas.length()").value(0))
                .andExpect(jsonPath("$.avisosActivos").value(false))
                .andExpect(jsonPath("$.consentimientoAvisosEmail").value(false));
    }

    /** Criterio 1: puede elegir varias líneas; se guardan con su nombre exacto, ordenadas y sin repetir. */
    @Test
    void elegirVariasLineas_seGuardanNormalizadasYOrdenadas() throws Exception {
        guardarLineas("[\"c5\", \"C3\", \"c3\", \"C1\"]")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lineas.length()").value(3))
                .andExpect(jsonPath("$.lineas[0]").value("C1"))
                .andExpect(jsonPath("$.lineas[1]").value("C3"))
                .andExpect(jsonPath("$.lineas[2]").value("C5"));

        mockMvc.perform(get("/api/usuarios/lineas").header("Authorization", authHeader))
                .andExpect(jsonPath("$.lineas.length()").value(3));
    }

    /** Criterio 3: puede cambiar sus líneas en cualquier momento, y quitarlas todas con una lista vacía. */
    @Test
    void cambiarLineas_sustituyeLaListaAnterior() throws Exception {
        guardarLineas("[\"C1\", \"C3\"]").andExpect(status().isOk());

        guardarLineas("[\"C3\", \"C5\"]")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lineas.length()").value(2))
                .andExpect(jsonPath("$.lineas[0]").value("C3"))
                .andExpect(jsonPath("$.lineas[1]").value("C5"));

        guardarLineas("[]")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lineas.length()").value(0));
    }

    /** Una línea que no está en los horarios se rechaza y no se guarda ninguna de la lista. */
    @Test
    void lineaQueNoExiste_responde400YNoGuardaNada() throws Exception {
        MvcResult res = guardarLineas("[\"C3\", \"C99\"]").andExpect(status().isBadRequest()).andReturn();
        assertTrue(res.getResponse().getErrorMessage().contains("C99"));

        mockMvc.perform(get("/api/usuarios/lineas").header("Authorization", authHeader))
                .andExpect(jsonPath("$.lineas.length()").value(0));
    }

    /** Sin la lista de líneas en el cuerpo responde 400. */
    @Test
    void sinListaDeLineas_responde400() throws Exception {
        mockMvc.perform(put("/api/usuarios/lineas")
                .header("Authorization", authHeader)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}"))
                .andExpect(status().isBadRequest());
    }

    /** Criterio 2: sin consentimiento expreso no se pueden activar los avisos. */
    @Test
    void activarAvisosSinConsentimiento_responde400() throws Exception {
        guardarLineas("[\"C3\"]").andExpect(status().isOk());

        cambiarAvisos(true, false).andExpect(status().isBadRequest());

        mockMvc.perform(get("/api/usuarios/lineas").header("Authorization", authHeader))
                .andExpect(jsonPath("$.avisosActivos").value(false));
    }

    /** No tiene sentido activar avisos sin ninguna línea elegida. */
    @Test
    void activarAvisosSinLineas_responde400() throws Exception {
        cambiarAvisos(true, true).andExpect(status().isBadRequest());
    }

    /** Criterios 2, 3 y 4: con consentimiento se activan, se pueden desactivar y la consulta muestra el estado. */
    @Test
    void activarYDesactivarAvisos() throws Exception {
        guardarLineas("[\"C3\"]").andExpect(status().isOk());

        cambiarAvisos(true, true)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.avisosActivos").value(true))
                .andExpect(jsonPath("$.consentimientoAvisosEmail").value(true));

        mockMvc.perform(get("/api/usuarios/lineas").header("Authorization", authHeader))
                .andExpect(jsonPath("$.lineas[0]").value("C3"))
                .andExpect(jsonPath("$.avisosActivos").value(true));

        cambiarAvisos(false, false)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.avisosActivos").value(false))
                .andExpect(jsonPath("$.consentimientoAvisosEmail").value(false));
    }

    /** El orden de las líneas sigue el plano: por número y luego por letra. */
    @Test
    void compararLineas_ordenaPorNumeroYLetra() {
        java.util.List<String> lineas = new java.util.ArrayList<>(java.util.List.of("C10", "C4b", "C2", "C4a", "C1"));
        lineas.sort(LineasFrecuentesController::compararLineas);
        assertEquals(java.util.List.of("C1", "C2", "C4a", "C4b", "C10"), lineas);
    }
}
