package com.backendapi.controlador;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDateTime;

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

/**
 * Tests de integración de AnalisisController (US-030 y US-008): peticiones HTTP reales contra la aplicación
 * completa, con los horarios GTFS reales (la línea C3 existe en ellos).
 *
 * Usa una base de datos H2 en memoria propia (no toca data/usuarios_db) y desactiva la descarga de
 * Renfe, así que no necesita Internet. El analista es la cuenta de demostración que crea
 * ServicioUsuarios al arrancar.
 */
@SpringBootTest(properties = {
        "renfe.api.activo=false",
        // Horarios inventados (US-033: ya no hay horarios reales en el repositorio)
        "renfe.datos=src/test/resources/gtfs-pruebas/",
        "renfe.gtfs.directorio=target/gtfs-pruebas-descargas",
        "spring.datasource.url=jdbc:h2:mem:analisis_controller_test;DB_CLOSE_DELAY=-1"
})
class AnalisisControllerTest {

    /** Periodo de prueba en el pasado: dos horas de la mañana del 10/11/2026 en la C3. */
    private static final LocalDateTime DESDE = LocalDateTime.of(2026, 11, 10, 7, 0);
    private static final String URL = "/api/analisis/incidencias?desde=2026-11-10T07:00&hasta=2026-11-10T09:00&linea=C3";

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private IncidenciaRepository repositorio;

    private final ObjectMapper objectMapper = new ObjectMapper();

    private MockMvc mockMvc;

    /** Prepara MockMvc y guarda una incidencia de 30 minutos en el periodo y otra la semana anterior. */
    @BeforeEach
    void preparar() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
        repositorio.deleteAll();
        Incidencia actual = new Incidencia("C3", "AVISO_OFICIAL", "Avería", OrigenIncidencia.AVISO_OFICIAL, "A1", DESDE);
        actual.finalizar(DESDE.plusMinutes(30));
        Incidencia anterior = new Incidencia("C3", "AVISO_OFICIAL", "Avería", OrigenIncidencia.AVISO_OFICIAL, "A0",
                DESDE.minusDays(7));
        anterior.finalizar(DESDE.minusDays(7).plusMinutes(6));
        repositorio.save(anterior);
        repositorio.save(actual);
    }

    /** Inicia sesión y devuelve la cabecera Authorization. */
    private String iniciarSesion(String email, String password) throws Exception {
        MvcResult login = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\": \"%s\", \"password\": \"%s\"}".formatted(email, password)))
                .andExpect(status().isOk())
                .andReturn();
        return "Bearer " + objectMapper.readTree(login.getResponse().getContentAsString()).get("token").asText();
    }

    /** Sin sesión: 401. */
    @Test
    void sinSesion_da401() throws Exception {
        mockMvc.perform(get(URL)).andExpect(status().isUnauthorized());
    }

    /** Un gestor no es analista: 403. */
    @Test
    void comoGestor_da403() throws Exception {
        mockMvc.perform(get(URL).header("Authorization", iniciarSesion("gestor@cercanias.es", "Gestor1234!")))
                .andExpect(status().isForbidden());
    }

    /**
     * El analista recibe el informe de la C3: 30 minutos con incidencia (25 % de 2 horas) frente a 6
     * en la semana anterior, estaciones afectadas estimadas y las limitaciones.
     */
    @Test
    void comoAnalista_devuelveElInforme() throws Exception {
        mockMvc.perform(get(URL).header("Authorization", iniciarSesion("analista@cercanias.es", "Analista1234!")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lineaSeleccionada").value("C3"))
                .andExpect(jsonPath("$.periodoReferencia.desde").value("2026-11-03T07:00:00"))
                .andExpect(jsonPath("$.incidencias.length()").value(1))
                .andExpect(jsonPath("$.lineasAfectadas[0].linea").value("C3"))
                .andExpect(jsonPath("$.lineasAfectadas[0].observado.tipoResultado").value("OBSERVADO"))
                .andExpect(jsonPath("$.lineasAfectadas[0].observado.minutosConIncidencia").value(30))
                .andExpect(jsonPath("$.lineasAfectadas[0].observado.porcentajeTiempoAfectado").value(25.0))
                .andExpect(jsonPath("$.lineasAfectadas[0].comparacionDisponible").value(true))
                .andExpect(jsonPath("$.lineasAfectadas[0].referencia.minutosConIncidencia").value(6))
                .andExpect(jsonPath("$.lineasAfectadas[0].diferencia.minutosConIncidencia").value(24))
                .andExpect(jsonPath("$.lineasAfectadas[0].accesibilidad.tipoResultado").value("ESTIMADO"))
                .andExpect(jsonPath("$.lineasAfectadas[0].accesibilidad.estacionesDeLinea").isNumber())
                .andExpect(jsonPath("$.cobertura.incidenciasEnPeriodo").value(1))
                .andExpect(jsonPath("$.limitaciones").isNotEmpty());
    }

    /** El analista puede seleccionar varias incidencias concretas, como hace la lista múltiple de la web. */
    @Test
    void comoAnalista_filtraPorVariasIncidenciasConcretas() throws Exception {
        Incidencia elegida = repositorio.findAll().stream()
                .filter(i -> DESDE.equals(i.getInicio()))
                .findFirst().orElseThrow();
        Incidencia segunda = new Incidencia("C3", "AVISO_OFICIAL", "Avería", OrigenIncidencia.AVISO_OFICIAL,
                "A2", DESDE.plusHours(1));
        segunda.finalizar(DESDE.plusHours(1).plusMinutes(15));
        segunda = repositorio.save(segunda);

        mockMvc.perform(get("/api/analisis/incidencias")
                        .param("desde", DESDE.toString())
                        .param("hasta", DESDE.plusHours(2).toString())
                        .param("linea", "C3")
                        .param("incidencias", elegida.getId() + "," + segunda.getId())
                        .header("Authorization", iniciarSesion("analista@cercanias.es", "Analista1234!")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.incidenciasSeleccionadas.length()").value(2))
                .andExpect(jsonPath("$.incidencias[0].id").value(elegida.getId()))
                .andExpect(jsonPath("$.incidencias[1].id").value(segunda.getId()));
    }

    /** Una línea que no existe y una fecha mal escrita dan 400. */
    @Test
    void parametrosNoValidos_dan400() throws Exception {
        String auth = iniciarSesion("analista@cercanias.es", "Analista1234!");
        mockMvc.perform(get("/api/analisis/incidencias?linea=C99").header("Authorization", auth))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/analisis/incidencias?desde=ayer").header("Authorization", auth))
                .andExpect(status().isBadRequest());
    }

    /** Elegir una incidencia que no existe da 404. */
    @Test
    void incidenciaInexistente_da404() throws Exception {
        mockMvc.perform(get("/api/analisis/incidencias?incidencias=999999")
                        .header("Authorization", iniciarSesion("analista@cercanias.es", "Analista1234!")))
                .andExpect(status().isNotFound());
    }

    // ---------- POST /api/analisis/accesibilidad (US-008) ----------

    /** Dos zonas con los horarios reales: junto a Atocha y en un punto sin estaciones cerca. */
    private static final String CUERPO_ACCESIBILIDAD = """
            {"fecha": "2026-11-16",
             "franjas": [{"desde": "07:00", "hasta": "09:00"}],
             "zonas": [
               {"nombre": "Atocha", "latitud": 40.4065, "longitud": -3.6908, "radioKm": 0.5},
               {"nombre": "Sin tren", "latitud": 40.62, "longitud": -4.40, "radioKm": 1}
             ]}
            """;

    /** Sin sesión: 401; con un gestor: 403. */
    @Test
    void accesibilidad_sinSesionOGestor_daError() throws Exception {
        mockMvc.perform(post("/api/analisis/accesibilidad").contentType(MediaType.APPLICATION_JSON).content(CUERPO_ACCESIBILIDAD))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/analisis/accesibilidad")
                        .header("Authorization", iniciarSesion("gestor@cercanias.es", "Gestor1234!"))
                        .contentType(MediaType.APPLICATION_JSON).content(CUERPO_ACCESIBILIDAD))
                .andExpect(status().isForbidden());
    }

    /**
     * El analista recibe el informe: Atocha tiene estaciones, varias líneas y muchos trenes en hora
     * punta; el punto sin estaciones cerca sale con baja accesibilidad por el acceso a pie.
     */
    @Test
    void accesibilidad_comoAnalista_devuelveElInforme() throws Exception {
        mockMvc.perform(post("/api/analisis/accesibilidad")
                        .header("Authorization", iniciarSesion("analista@cercanias.es", "Analista1234!"))
                        .contentType(MediaType.APPLICATION_JSON).content(CUERPO_ACCESIBILIDAD))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fechaSolicitada").value("2026-11-16"))
                .andExpect(jsonPath("$.zonas.length()").value(2))
                .andExpect(jsonPath("$.zonas[0].acceso.estacionesEnZona").isNotEmpty())
                .andExpect(jsonPath("$.zonas[0].acceso.lineasEnZona.length()").value(org.hamcrest.Matchers.greaterThan(1)))
                .andExpect(jsonPath("$.zonas[0].porFranja[0].trenesPorHora").value(org.hamcrest.Matchers.greaterThan(4.0)))
                .andExpect(jsonPath("$.zonas[0].porFranja[0].bajaAccesibilidad").value(false))
                .andExpect(jsonPath("$.zonas[1].bajaAccesibilidadEnAlgunaFranja").value(true))
                .andExpect(jsonPath("$.zonasBajaAccesibilidad[0]").value("Sin tren"))
                .andExpect(jsonPath("$.comparacionPorFranja['07:00-09:00'][0]").value("Sin tren"))
                .andExpect(jsonPath("$.umbrales.trenesPorHoraMin").value(4.0))
                .andExpect(jsonPath("$.limitaciones").isNotEmpty());
    }

    /** Sin zonas: 400. */
    @Test
    void accesibilidad_sinZonas_da400() throws Exception {
        mockMvc.perform(post("/api/analisis/accesibilidad")
                        .header("Authorization", iniciarSesion("analista@cercanias.es", "Analista1234!"))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"zonas\": []}"))
                .andExpect(status().isBadRequest());
    }
}
