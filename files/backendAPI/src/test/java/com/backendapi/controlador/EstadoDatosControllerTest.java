package com.backendapi.controlador;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.client.RestTemplate;

import com.backendapi.ActualizadorHorarios;
import com.backendapi.AvisoHorariosInterceptor;

import consultas.BuscadorEstaciones;
import consultas.ConsultaLlegadas;
import loader.AlmacenGTFS;
import loader.DescargadorGTFS;
import loader.GtfsDePrueba;
import repositorio.RedTransporte;
import servicio.ServicioBuscadorRutas;

/**
 * US-033: GET /api/estado-datos y el aviso en las cabeceras de /api/rutas y de las llegadas
 * cuando los horarios han caducado. Peticiones HTTP simuladas (MockMvc), sin abrir puertos.
 */
class EstadoDatosControllerTest {

    private static final ZoneId MADRID = ZoneId.of("Europe/Madrid");
    private static final LocalDate INICIO = LocalDate.of(2026, 10, 23);
    private static final LocalDate FIN = LocalDate.of(2026, 11, 21);

    @TempDir
    Path raiz;

    /** App pequeña con horarios válidos del 23/10 al 21/11 (como los del repositorio) y "hoy" = {@code hoy}. */
    private MockMvc app(LocalDate hoy) throws IOException {
        Path repo = raiz.resolve("data");
        Files.createDirectories(repo);
        for (Map.Entry<String, String> e : GtfsDePrueba.archivos("C1", INICIO, FIN).entrySet()) {
            Files.writeString(repo.resolve(e.getKey()), e.getValue());
        }
        AlmacenGTFS almacen = new AlmacenGTFS(repo.toString(), raiz.resolve("descargas").toString());
        RedTransporte red = almacen.cargarAlArrancar();
        Clock reloj = Clock.fixed(hoy.atTime(10, 0).atZone(MADRID).toInstant(), MADRID);
        ActualizadorHorarios actualizador = new ActualizadorHorarios(red, almacen,
                new DescargadorGTFS(new RestTemplate(), 1, 1),
                new ActualizadorHorarios.Configuracion("https://renfe-pruebas.test/gtfs.zip", false, 7, 7, 2, 1, 0.5), reloj);
        RutasController rutas = new RutasController(red, new BuscadorEstaciones(red), new ConsultaLlegadas(red),
                new ServicioBuscadorRutas(red));
        return MockMvcBuilders.standaloneSetup(new EstadoDatosController(actualizador, null), rutas)
                .addMappedInterceptors(new String[]{"/api/rutas", "/api/estaciones/*/llegadas"},
                        new AvisoHorariosInterceptor(actualizador))
                .build();
    }

    @Test
    void estadoDatosDevuelveLasFechasDeValidez() throws Exception {
        app(LocalDate.of(2026, 11, 10)).perform(get("/api/estado-datos"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.estado").value("VIGENTE"))
                .andExpect(jsonPath("$.validoDesde").value("2026-10-23"))
                .andExpect(jsonPath("$.validoHasta").value("2026-11-21"))
                .andExpect(jsonPath("$.diasRestantes").value(11))
                .andExpect(jsonPath("$.origen").value("REPOSITORIO"))
                .andExpect(jsonPath("$.mensaje").value("Horarios válidos hasta el 21/11/2026."));
    }

    @Test
    void estadoDatosAvisaCuandoQuedanMenosDeTresDias() throws Exception {
        app(LocalDate.of(2026, 11, 20)).perform(get("/api/estado-datos"))
                .andExpect(jsonPath("$.estado").value("POR_CADUCAR"))
                .andExpect(jsonPath("$.diasRestantes").value(1))
                .andExpect(jsonPath("$.mensaje").value("Los horarios caducan el 21/11/2026 (quedan 1 día)."));
    }

    @Test
    void estadoDatosDiceCaducadoDespuesDelUltimoDia() throws Exception {
        app(LocalDate.of(2026, 11, 29)).perform(get("/api/estado-datos"))
                .andExpect(jsonPath("$.estado").value("CADUCADO"))
                .andExpect(jsonPath("$.diasRestantes").value(-8));
    }

    /** /api/rutas avisa en sus cabeceras de que los datos han caducado, sin cambiar su JSON. */
    @Test
    void rutasLlevaElAvisoDeHorariosCaducados() throws Exception {
        app(LocalDate.of(2026, 11, 29)).perform(get("/api/rutas").param("origen", "Origen").param("destino", "Final"))
                .andExpect(status().isOk())
                .andExpect(header().string(AvisoHorariosInterceptor.CABECERA_ESTADO, "CADUCADO"))
                .andExpect(header().string(AvisoHorariosInterceptor.CABECERA_VALIDOS_HASTA, "2026-11-21"))
                .andExpect(jsonPath("$").isArray());
    }

    @Test
    void llegadasLlevanElEstadoDeLosHorarios() throws Exception {
        app(LocalDate.of(2026, 11, 10)).perform(get("/api/estaciones/Intermedia/llegadas"))
                .andExpect(status().isOk())
                .andExpect(header().string(AvisoHorariosInterceptor.CABECERA_ESTADO, "VIGENTE"));
    }

    @Test
    void otrasRutasDeLaApiNoLlevanLaCabecera() throws Exception {
        app(LocalDate.of(2026, 11, 29)).perform(get("/api/estado-datos"))
                .andExpect(header().doesNotExist(AvisoHorariosInterceptor.CABECERA_ESTADO));
    }
}