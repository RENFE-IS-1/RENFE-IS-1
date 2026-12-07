package com.backendapi;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

// Sin descargar los datos en tiempo real de Renfe: el test no depende de la red
@SpringBootTest(properties = {"renfe.api.activo=false", "renfe.datos=src/test/resources/gtfs-pruebas/", "renfe.gtfs.directorio=target/gtfs-pruebas-descargas",
        // Base de datos en memoria: la prueba no escribe en data/usuarios_db (TT-M.2)
        "spring.datasource.url=jdbc:h2:mem:backend_api_application_test;DB_CLOSE_DELAY=-1"})
class BackendApiApplicationTests {

	@Test
	void contextLoads() {
	}

}
