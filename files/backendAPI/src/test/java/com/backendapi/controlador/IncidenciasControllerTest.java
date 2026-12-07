package com.backendapi.controlador;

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

import com.backendapi.modelo.Incidencia;
import com.backendapi.modelo.OrigenIncidencia;
import com.backendapi.repositorio.IncidenciaRepository;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.time.LocalDateTime;

/**
 * Tests de integración de IncidenciasController: peticiones HTTP reales contra la aplicación completa.
 *
 * Usa una base de datos H2 en memoria propia (no toca data/usuarios_db) y desactiva la descarga de
 * Renfe, así que no necesita Internet. La línea C3 existe en los datos GTFS que carga la aplicación.
 * El gestor es la cuenta de demostración que crea ServicioUsuarios al arrancar.
 */
@SpringBootTest(properties = {
        "renfe.api.activo=false",
        // Horarios inventados (US-033: ya no hay horarios reales en el repositorio)
        "renfe.datos=src/test/resources/gtfs-pruebas/",
        "renfe.gtfs.directorio=target/gtfs-pruebas-descargas",
        "spring.datasource.url=jdbc:h2:mem:incidencias_controller_test;DB_CLOSE_DELAY=-1"
})
class IncidenciasControllerTest {

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private IncidenciaRepository incidencias;

    private final ObjectMapper objectMapper = new ObjectMapper();

    private MockMvc mockMvc;

    /** Prepara MockMvc sobre la aplicación arrancada antes de cada test. */
    @BeforeEach
    void prepararMockMvc() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    /** Inicia sesión y devuelve la cabecera Authorization; lo usan los tests que necesitan un usuario. */
    private String iniciarSesion(String email, String password) throws Exception {
        MvcResult login = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\": \"%s\", \"password\": \"%s\"}".formatted(email, password)))
                .andExpect(status().isOk())
                .andReturn();
        String token = objectMapper.readTree(login.getResponse().getContentAsString()).get("token").asText();
        return "Bearer " + token;
    }

    /** Registra un viajero nuevo con un email único e inicia su sesión; devuelve la cabecera Authorization. */
    private String sesionDeViajeroNuevo() throws Exception {
        String email = "incidencias_" + System.nanoTime() + "@cercanias.es";
        mockMvc.perform(post("/api/auth/registro")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"nombre": "Viajera", "email": "%s", "password": "Password123!", "aceptaPrivacidad": true}
                                """.formatted(email)))
                .andExpect(status().isCreated());
        return iniciarSesion(email, "Password123!");
    }

    /** Sesión de la cuenta de gestor de demostración. */
    private String sesionDeGestor() throws Exception {
        return iniciarSesion("gestor@cercanias.es", "Gestor1234!");
    }

    /** Declara una incidencia con la sesión y el tipo dados; devuelve el resultado de la petición. */
    private MvcResult declarar(String auth, String linea, String tipo) throws Exception {
        return mockMvc.perform(post("/api/incidencias")
                        .header("Authorization", auth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"linea": "%s", "tipo": "%s", "comentario": "Tren parado"}
                                """.formatted(linea, tipo)))
                .andReturn();
    }

    /** Un viajero declara una incidencia: 201 con el grupo, 1 declarante y confianza BAJA. */
    @Test
    void declarar_comoViajero_devuelve201ConLaIncidencia() throws Exception {
        mockMvc.perform(post("/api/incidencias")
                        .header("Authorization", sesionDeViajeroNuevo())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"linea": "C3", "tipo": "TREN_PARADO", "comentario": "Parado en Atocha"}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.linea").value("C3"))
                .andExpect(jsonPath("$.tipo").value("TREN_PARADO"))
                .andExpect(jsonPath("$.origen").value("DECLARADA_POR_USUARIO"))
                .andExpect(jsonPath("$.activa").value(true))
                .andExpect(jsonPath("$.numeroDeclarantes").value(1))
                .andExpect(jsonPath("$.nivelConfianza").value("BAJA"));
    }

    /** Dos viajeros distintos declaran lo mismo: queda una sola incidencia con 2 declarantes y confianza MEDIA. */
    @Test
    void declarar_dosViajeros_seAgrupanEnLaMismaIncidencia() throws Exception {
        MvcResult primera = declarar(sesionDeViajeroNuevo(), "C3", "ACCESIBILIDAD");
        long id = objectMapper.readTree(primera.getResponse().getContentAsString()).get("id").asLong();

        mockMvc.perform(post("/api/incidencias")
                        .header("Authorization", sesionDeViajeroNuevo())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"linea\": \"C3\", \"tipo\": \"ACCESIBILIDAD\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(id))
                .andExpect(jsonPath("$.numeroDeclarantes").value(2))
                .andExpect(jsonPath("$.nivelConfianza").value("MEDIA"));
    }

    /** El mismo viajero declara dos veces lo mismo: la segunda vez recibe 409. */
    @Test
    void declarar_mismoViajeroDosVeces_devuelve409() throws Exception {
        String viajero = sesionDeViajeroNuevo();
        declarar(viajero, "C3", "SEGURIDAD");

        mockMvc.perform(post("/api/incidencias")
                        .header("Authorization", viajero)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"linea\": \"C3\", \"tipo\": \"SEGURIDAD\"}"))
                .andExpect(status().isConflict());
    }

    /** Sin sesión no se puede declarar: 401. */
    @Test
    void declarar_sinSesion_devuelve401() throws Exception {
        mockMvc.perform(post("/api/incidencias")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"linea\": \"C3\", \"tipo\": \"RETRASO\"}"))
                .andExpect(status().isUnauthorized());
    }

    /** Un gestor no puede declarar incidencias: 403. */
    @Test
    void declarar_comoGestor_devuelve403() throws Exception {
        mockMvc.perform(post("/api/incidencias")
                        .header("Authorization", sesionDeGestor())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"linea\": \"C3\", \"tipo\": \"RETRASO\"}"))
                .andExpect(status().isForbidden());
    }

    /** Tipo que no está en la lista: 400. */
    @Test
    void declarar_tipoNoValido_devuelve400() throws Exception {
        mockMvc.perform(post("/api/incidencias")
                        .header("Authorization", sesionDeViajeroNuevo())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"linea\": \"C3\", \"tipo\": \"INVENTADO\"}"))
                .andExpect(status().isBadRequest());
    }

    /** Un gestor cierra una incidencia declarada: 200 y queda finalizada. */
    @Test
    void finalizar_comoGestor_cierraLaIncidencia() throws Exception {
        MvcResult declarada = declarar(sesionDeViajeroNuevo(), "C3", "AGLOMERACION");
        long id = objectMapper.readTree(declarada.getResponse().getContentAsString()).get("id").asLong();

        mockMvc.perform(put("/api/incidencias/" + id + "/finalizar")
                        .header("Authorization", sesionDeGestor()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.activa").value(false))
                .andExpect(jsonPath("$.fin").exists());
    }

    /** US-031, criterio 4: las finalizadas hace poco solo salen en la lista general con recientes=true. */
    @Test
    void listar_conRecientes_incluyeLasFinalizadasHacePoco() throws Exception {
        MvcResult declarada = declarar(sesionDeViajeroNuevo(), "C3", "AVERIA_TREN");
        int id = objectMapper.readTree(declarada.getResponse().getContentAsString()).get("id").asInt();
        mockMvc.perform(put("/api/incidencias/" + id + "/finalizar").header("Authorization", sesionDeGestor()))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/incidencias").param("recientes", "true"))
                .andExpect(jsonPath("$[?(@.id == " + id + ")].activa").value(false));
        mockMvc.perform(get("/api/incidencias"))
                .andExpect(jsonPath("$[?(@.id == " + id + ")]").isEmpty());
    }

    /** Un viajero no puede cerrar incidencias: 403. */
    @Test
    void finalizar_comoViajero_devuelve403() throws Exception {
        String viajero = sesionDeViajeroNuevo();
        MvcResult declarada = declarar(viajero, "C3", "ESTACION_O_ACCESO_CERRADO");
        long id = objectMapper.readTree(declarada.getResponse().getContentAsString()).get("id").asLong();

        mockMvc.perform(put("/api/incidencias/" + id + "/finalizar")
                        .header("Authorization", viajero))
                .andExpect(status().isForbidden());
    }

    /** La lista de tipos devuelve los 8 tipos, y OTRO indica que requiere especificación. */
    @Test
    void tipos_devuelveLaListaCerrada() throws Exception {
        mockMvc.perform(get("/api/incidencias/tipos"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(8))
                .andExpect(jsonPath("$[7].codigo").value("OTRO"))
                .andExpect(jsonPath("$[7].requiereEspecificacion").value(true));
    }

    // --- GET /api/incidencias ---

    /**
     * Ciclo completo sin iniciar sesión para consultar: una incidencia declarada en la C5 aparece como
     * activa; cuando el gestor la cierra deja de salir en la lista general, pero sigue en la de la C5
     * marcada como finalizada (US-031, criterio 4).
     */
    @Test
    void listar_sinSesion_muestraActivasYFinalizadasRecientesDeLaLinea() throws Exception {
        MvcResult declarada = declarar(sesionDeViajeroNuevo(), "C5", "AVERIA_TREN");
        long id = objectMapper.readTree(declarada.getResponse().getContentAsString()).get("id").asLong();
        String filtro = "$[?(@.id == " + id + ")]";

        mockMvc.perform(get("/api/incidencias"))
                .andExpect(status().isOk())
                .andExpect(jsonPath(filtro + ".activa").value(true));
        mockMvc.perform(get("/api/incidencias").param("linea", "c5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath(filtro + ".linea").value("C5"))
                .andExpect(jsonPath(filtro + ".nivelConfianza").value("BAJA"));

        mockMvc.perform(put("/api/incidencias/" + id + "/finalizar").header("Authorization", sesionDeGestor()))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/incidencias"))
                .andExpect(status().isOk())
                .andExpect(jsonPath(filtro).isEmpty());
        mockMvc.perform(get("/api/incidencias").param("linea", "C5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath(filtro + ".activa").value(false));
    }

    /** Consultar una línea que no existe da 400. */
    @Test
    void listar_lineaInexistente_devuelve400() throws Exception {
        mockMvc.perform(get("/api/incidencias").param("linea", "C99"))
                .andExpect(status().isBadRequest());
    }

    /** Los datos de quien declaró una incidencia no salen en la respuesta pública. */
    @Test
    void listar_noExponeDatosDelUsuario() throws Exception {
        declarar(sesionDeViajeroNuevo(), "C5", "RETRASO");

        mockMvc.perform(get("/api/incidencias").param("linea", "C5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].usuario").doesNotExist())
                .andExpect(jsonPath("$[0].email").doesNotExist())
                .andExpect(jsonPath("$[0].declaraciones").doesNotExist());
    }

    // --- US-031 criterio 1: incidencias de las líneas frecuentes del usuario ---

    /** Sin sesión no se pueden pedir las incidencias de "mis líneas". */
    @Test
    void misLineas_sinSesion_responde401() throws Exception {
        mockMvc.perform(get("/api/incidencias/mis-lineas"))
                .andExpect(status().isUnauthorized());
    }

    /** Un viajero sin líneas frecuentes recibe las dos listas vacías, para que la web le invite a elegirlas. */
    @Test
    void misLineas_sinLineasFrecuentes_devuelveListasVacias() throws Exception {
        mockMvc.perform(get("/api/incidencias/mis-lineas").header("Authorization", sesionDeViajeroNuevo()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lineas.length()").value(0))
                .andExpect(jsonPath("$.incidencias.length()").value(0));
    }

    /**
     * Con la C1 como línea frecuente solo salen incidencias de la C1: la activa primero, después la
     * finalizada hace una hora, y no la que terminó hace días ni la activa de la C5.
     */
    @Test
    void misLineas_devuelveSoloLasDeSusLineasConLasActivasPrimero() throws Exception {
        LocalDateTime ahora = LocalDateTime.now(java.time.ZoneId.of("Europe/Madrid"));
        Incidencia activaC1 = incidencias.save(new Incidencia("C1", "AVISO_OFICIAL", "Obras en Atocha",
                OrigenIncidencia.AVISO_OFICIAL, "aviso-c1-" + System.nanoTime(), ahora.minusHours(2)));
        Incidencia recienteC1 = new Incidencia("C1", "RETRASO", "Retrasos", OrigenIncidencia.DETECCION_PROPIA, null, ahora.minusHours(3));
        recienteC1.finalizar(ahora.minusHours(1));
        recienteC1 = incidencias.save(recienteC1);
        Incidencia antiguaC1 = new Incidencia("C1", "RETRASO", "Retrasos", OrigenIncidencia.DETECCION_PROPIA, null, ahora.minusDays(4));
        antiguaC1.finalizar(ahora.minusDays(3));
        antiguaC1 = incidencias.save(antiguaC1);
        Incidencia activaC5 = incidencias.save(new Incidencia("C5", "RETRASO", "Retrasos",
                OrigenIncidencia.DETECCION_PROPIA, null, ahora.minusHours(1)));

        String viajero = sesionDeViajeroNuevo();
        mockMvc.perform(put("/api/usuarios/lineas")
                        .header("Authorization", viajero)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"lineas\": [\"C1\"]}"))
                .andExpect(status().isOk());

        MvcResult res = mockMvc.perform(get("/api/incidencias/mis-lineas").header("Authorization", viajero))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lineas[0]").value("C1"))
                .andReturn();

        com.fasterxml.jackson.databind.JsonNode lista = objectMapper.readTree(res.getResponse().getContentAsString()).get("incidencias");
        java.util.List<Long> ids = new java.util.ArrayList<>();
        lista.forEach(i -> {
            org.junit.jupiter.api.Assertions.assertEquals("C1", i.get("linea").asText());
            ids.add(i.get("id").asLong());
        });
        org.junit.jupiter.api.Assertions.assertTrue(ids.contains(activaC1.getId()));
        org.junit.jupiter.api.Assertions.assertTrue(ids.contains(recienteC1.getId()));
        org.junit.jupiter.api.Assertions.assertFalse(ids.contains(antiguaC1.getId()));
        org.junit.jupiter.api.Assertions.assertFalse(ids.contains(activaC5.getId()));
        org.junit.jupiter.api.Assertions.assertTrue(lista.get(0).get("activa").asBoolean());
        org.junit.jupiter.api.Assertions.assertFalse(lista.get(lista.size() - 1).get("activa").asBoolean());
    }

    // --- US-031 criterio 3: abrir una incidencia para ver sus detalles ---

    /** El detalle de una incidencia se puede abrir sin sesión y trae sus datos, sin los del usuario. */
    @Test
    void detalle_devuelveLaIncidenciaSinDatosDelUsuario() throws Exception {
        MvcResult declarada = declarar(sesionDeViajeroNuevo(), "C5", "SEGURIDAD");
        long id = objectMapper.readTree(declarada.getResponse().getContentAsString()).get("id").asLong();

        mockMvc.perform(get("/api/incidencias/" + id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id))
                .andExpect(jsonPath("$.linea").value("C5"))
                .andExpect(jsonPath("$.activa").value(true))
                .andExpect(jsonPath("$.origen").value("DECLARADA_POR_USUARIO"))
                .andExpect(jsonPath("$.inicio").exists())
                .andExpect(jsonPath("$.ultimaActualizacion").exists())
                .andExpect(jsonPath("$.usuario").doesNotExist())
                .andExpect(jsonPath("$.declaraciones").doesNotExist());
    }

    /** Una incidencia que no existe responde 404. */
    @Test
    void detalle_incidenciaQueNoExiste_responde404() throws Exception {
        mockMvc.perform(get("/api/incidencias/999999999"))
                .andExpect(status().isNotFound());
    }

    // --- US-031 criterio 5: estado de los datos ---

    /** En los tests no se descarga nada de Renfe, así que los datos no son actuales y se explica por qué. */
    @Test
    void estado_sinDescargas_indicaQueNoHayDatosActuales() throws Exception {
        mockMvc.perform(get("/api/incidencias/estado"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.datosActuales").value(false))
                .andExpect(jsonPath("$.ultimaActualizacion").doesNotExist())
                .andExpect(jsonPath("$.mensaje").isNotEmpty());
    }

    /** Las rutas fijas (/tipos) siguen funcionando aunque exista /{id}. */
    @Test
    void tipos_sigueFuncionandoConElDetalle() throws Exception {
        mockMvc.perform(get("/api/incidencias/tipos"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].codigo").exists());
    }
}
