# RENFE-IS1

## Descripción
Aplicación para la planificación de rutas y consulta de horarios de la red de Cercanías de Madrid. Análisis de datos y mejoras del servicio.

## Documentación y seguimiento

* [Wiki del proyecto](https://github.com/RENFE-IS-1/RENFE-IS-1/wiki): historias de usuario, planificación, riesgos y memoria.
* [Kanban del proyecto](https://github.com/orgs/RENFE-IS-1/projects/1): estado de historias y tareas.

## Requisitos previos
* **Java 17** (JDK 17).
* **Spring Boot 4.1.1** (lo descarga Maven; no hay que instalarlo).
* No hace falta instalar Maven: el repositorio incluye Maven Wrapper (`mvnw.cmd`), que descarga la versión del proyecto. La primera ejecución puede tardar porque descarga Maven y las dependencias.
* Eclipse es opcional (ver «Backend»).

## Instalación y ejecución
1. Clonar el repositorio: `git clone https://github.com/RENFE-IS-1/RENFE-IS-1`
2. Entrar en el backend: `cd files/backendAPI`
3. Arrancar la aplicación: `mvnw.cmd spring-boot:run`
4. Ejecutar las pruebas: `mvnw.cmd test`

En Linux o macOS se usa `./mvnw` en lugar de `mvnw.cmd`.

## Pruebas
El backend tiene 404 pruebas automatizadas (JUnit) que cubren todo el backend (carga de horarios, tiempo real, servicios, controladores y repositorios), no solo la búsqueda de estaciones. Se ejecutan con `mvnw.cmd test` desde `files/backendAPI`.

Las pruebas usan datos de ejemplo creados dentro de cada test, así que no necesitan descargar los horarios reales ni conectarse a servicios externos.

Para ejecutarlas desde Eclipse se importa `files/backendAPI` como proyecto Maven (ver «Backend») y, en la carpeta `src/test/java`, se hace clic derecho → **Run As → Maven test**. Tarda un poco porque arranca Spring Boot; al final se muestra el número de pruebas ejecutadas y los errores. Eclipse IDE for Java Developers incluye soporte Maven; en otras ediciones puede hacer falta instalar Maven Integration for Eclipse (m2e).

## Horarios GTFS (US-033)

Los horarios ya NO están en el repositorio ni se usa Git LFS. La app los descarga sola del portal de Renfe (`renfe.gtfs.url` en `application.properties`):

* **Al arrancar y cada día a las 04:00** comprueba hasta qué día valen los horarios. Descarga el ZIP si quedan menos de 7 días o si la copia tiene más de una semana; si falla, sigue con los que tenía y lo reintenta al día siguiente.
* La copia buena se guarda en `files/backendAPI/data/gtfs_descargado/` (unos 300 MB, en `.gitignore`). La primera vez que se arranca la app, hay que esperar unos segundos a que aparezca en consola `Horarios GTFS actualizados`.
* `http://localhost:8080/api/estado-datos` indica hasta cuándo valen los horarios y de dónde salen. La web avisa si van a caducar o han caducado.
* Para trabajar sin Internet, se pueden dejar los `.txt` del GTFS en `files/backendAPI/data/` (carpeta `renfe.datos`): se usan cuando no hay copia descargada.

## Backend (API REST con Spring Boot)
El proyecto `files/backendAPI` expone nuestras clases como una API web y sirve la web. Descarga los horarios GTFS de Renfe por sí solo (ver «Horarios GTFS»).

Además de con `mvnw.cmd spring-boot:run`, se puede arrancar desde Eclipse:

1. **File → Import… → Maven → Existing Maven Projects** → `files/backendAPI` → **Finish**. La primera vez descarga las dependencias (un par de minutos).
2. Abrir `com.backendapi.BackendApiApplication` → clic derecho → **Run As → Java Application** (o **Spring Boot App** si se tiene Spring Tools).
3. Cuando la consola diga `Started BackendApiApplication`, abrir http://localhost:8080/swagger-ui.html para probar los endpoints.
4. Para usar la web pensada para el usuario, abrir http://localhost:8080/ en su lugar.

Todo el código está en `files/backendAPI/src/main/java` (`modelo`, `consultas`, `servicio`, etc.). La versión antigua de terminal (`files/Java`) se ha quitado del repositorio; se puede recuperar desde la etiqueta `version-terminal`. El diagrama de clases actual está en la wiki: [diagrama-uml.pdf](https://raw.githubusercontent.com/wiki/RENFE-IS-1/RENFE-IS-1/diagrama-uml.pdf).

## Estructura del proyecto
* `files/backendAPI/src/main/java`: código fuente de la aplicación (API REST con Spring Boot).
* `files/backendAPI/src/main/resources/static`: web (`index.html`) y mapa de Cercanías.
* `files/backendAPI/src/test`: pruebas JUnit.
* `files/backendAPI/data`: base de datos local y horarios GTFS que descarga la app (`gtfs_descargado/`); no se suben al repositorio.
* La documentación del proyecto (historias, sprints, riesgos, memoria y diagrama de clases) está en la [wiki](https://github.com/RENFE-IS-1/RENFE-IS-1/wiki).

## Origen de los datos
Los horarios y los datos en tiempo real proceden de los datos abiertos de Renfe ([Renfe Data](https://data.renfe.com)), publicados con licencia [Creative Commons Reconocimiento 4.0 (CC BY 4.0)](https://creativecommons.org/licenses/by/4.0/deed.es). Más detalle en la página [Fuentes de datos](https://github.com/RENFE-IS-1/RENFE-IS-1/wiki/fuentes_de_datos) de la wiki.

## Licencia
El código se distribuye bajo la licencia Apache 2.0. Ver [`LICENSE`](LICENSE) y [`NOTICE`](NOTICE).

## Autores
* Íñigo Cueto Hernández
* Rodrigo Antequera Díaz
* Diego Bañares Díez
* Pedro Vicente Polo
* Sergio Vazquez Fernandez
