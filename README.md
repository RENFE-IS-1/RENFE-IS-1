# Sistema de Planificación de Cercanías Madrid <Nombre a elegir>

## Descripción
Aplicación para la planificación de rutas y consulta de horarios de la red de transporte. Análisis de datos y mejoras del servicio.

## Documentación y seguimiento

* [Wiki del proyecto](https://github.com/RENFE-IS-1/RENFE-IS-1/wiki): historias de usuario, planificación, riesgos y memoria.
* [Kanban del proyecto](https://github.com/orgs/RENFE-IS-1/projects/1): estado de historias y tareas.

## Requisitos Previos
* [Lenguaje y versión exacta: ] Java 17
* [Librerías o dependencias externas necesarias: ] a ver que programas usamos Eclipse 2026 y JDK25

## Instalación y Ejecución
1. Clonar el repositorio: `git clone https://github.com/RENFE-IS-1/RENFE-IS-1`
2. Instalar dependencias: `[comando de instalación]` a ver que usamos
3. Ejecutar la aplicación: `[comando de ejecución]` depende de la versión lo cambiamos

A medida que se escribe el código, ir comentando su funcionamiento, creando tests y actualizando la gestión de riesgos.

Luego esto ya lo formateais como querais, tampoco se hasta que punto vosotros os vais a tener que instalar nada.

He añadido pruebas automatizadas para la búsqueda de estaciones en el backend API. En mi equipo se ejecutan correctamente con `mvnw.cmd test` desde `files/backendAPI`.

Para ejecutarlas hace falta un **JDK 17**. No es necesario instalar Maven por separado porque el repositorio incluye Maven Wrapper (`mvnw.cmd`), que descarga y usa la versión de Maven del proyecto. La primera ejecución puede tardar porque descarga Maven y las dependencias.

Las pruebas usan estaciones de ejemplo creadas dentro del propio test, así que no necesitan descargar los horarios reales. Comprueban búsquedas sin distinguir mayúsculas ni tildes, texto vacío y ausencia de coincidencias.

Para ejecutarlas desde Eclipse, importad `files/backendAPI` como proyecto Maven y dejad que resuelva las dependencias. Eclipse IDE for Java Developers incluye soporte Maven; en otras ediciones puede hacer falta instalar Maven Integration for Eclipse (m2e). Esta configuración solo afecta a Eclipse, no al código ni a los requisitos de los tests.

Nota: para ejecutar los tests desde Eclipse, hay que abrir el proyecto de forma normal (ver sección de Spring Boot) y en la carpeta `src/test/java` hacer click derecho y hacer `Run as: Maven test`. Tarda un poco, ejecuta Spring Boot y al final saldrá el número de tests realizados y los errores.

-- OMITIR --

## Horarios GTFS (US-033)

Los horarios ya NO están en el repositorio ni se usa Git LFS. La app los descarga sola del portal de Renfe (`renfe.gtfs.url` en `application.properties`):

* **Al arrancar y cada día a las 04:00** comprueba hasta qué día valen los horarios. Descarga el ZIP si quedan menos de 7 días o si la copia tiene más de una semana; si falla, sigue con los que tenía y lo reintenta al día siguiente.
* La copia buena se guarda en `files/backendAPI/data/gtfs_descargado/` (unos 300 MB, en `.gitignore`). La primera vez que arranques la app, espera unos segundos a que aparezca en consola `Horarios GTFS actualizados`.
* `http://localhost:8080/api/estado-datos` dice hasta cuándo valen los horarios y de dónde salen. La web avisa si van a caducar o han caducado.
* Si quieres trabajar sin Internet, puedes dejar los `.txt` del GTFS en `files/backendAPI/data/` (carpeta `renfe.datos`): se usan cuando no hay copia descargada.


## Backend (API REST con Spring Boot)
El proyecto `files/backendAPI` expone nuestras clases como una API web y sirve la web. Descarga los horarios GTFS de Renfe por sí sola (ver "Horarios GTFS").

1. En Eclipse: **File → Import… → Maven → Existing Maven Projects** → `files/backendAPI` → **Finish**. La primera vez descarga las dependencias (un par de minutos).
2. Abre `com.backendapi.BackendApiApplication` → clic derecho → **Run As → Java Application** (o **Spring Boot App** si tienes Spring Tools).
3. Cuando la consola diga `Started BackendApiApplication`, abre http://localhost:8080/swagger-ui.html para probar los endpoints.
4. Si quieres meterte en la web visual pensada para el usuario, abre http://localhost:8080/ en su lugar.

Todo el código está en `files/backendAPI/src/main/java` (`modelo`, `consultas`, `servicio`, etc.). La versión antigua de terminal (`files/Java`) se ha quitado del repositorio; se puede recuperar desde la etiqueta `version-terminal`. El diagrama `diagrama-clases-java` corresponde a esa versión.

## Estructura del Proyecto (actualizar con el mapa UML)
* `files/backendAPI/src/main/java`: código fuente de la aplicación (API REST con Spring Boot).
* `files/backendAPI/src/main/resources/static`: web (`index.html`) y mapa de Cercanías.
* `files/backendAPI/src/test`: pruebas JUnit.
* `files/backendAPI/data`: base de datos local y horarios GTFS que descarga la app (`gtfs_descargado/`); no se suben al repositorio.
* `/docs`: Documentación adicional y memorias.

## Autores
* Íñigo Cueto Hernández
* Rodrigo Antequera Díaz
* Diego Bañares Díez
* Pedro Vicente Polo
* Sergio Vazquez Fernandez
  
