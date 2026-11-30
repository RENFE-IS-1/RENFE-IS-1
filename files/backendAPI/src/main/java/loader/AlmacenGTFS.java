package loader;

import repositorio.RedTransporte;

import java.io.File;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.Comparator;
import java.util.Properties;
import java.util.stream.Stream;

/**
 * US-033: guarda en disco los horarios GTFS descargados y elige qué copia se carga al arrancar.
 *
 * Hay dos sitios con horarios:
 * - la carpeta del repositorio (renfe.datos, data/): la copia que se sube a Git;
 * - la carpeta de descargas (renfe.gtfs.directorio, data/gtfs_descargado/): la última copia buena
 *   que ha descargado la app. Está en .gitignore, así que no gasta cuota de Git LFS.
 *
 * Al arrancar se usa la descargada si existe y se lee bien; si no, la del repositorio. Así, si Renfe
 * no responde al arrancar, la app sigue con la última copia que tenía en disco.
 */
public class AlmacenGTFS {

    /** De dónde salen los horarios que se están usando. */
    public enum Origen { DESCARGA, REPOSITORIO, NINGUNO }

    static final String ACTUAL = "actual";
    private static final String ANTERIOR = "anterior";
    private static final String METADATOS = "descarga.properties";

    private final Path directorioRepositorio;
    private final Path directorioDescargas;

    private volatile Origen origen = Origen.NINGUNO;
    private volatile Instant fechaCopia;

    public AlmacenGTFS(String directorioRepositorio, String directorioDescargas) {
        this.directorioRepositorio = Path.of(directorioRepositorio);
        this.directorioDescargas = Path.of(directorioDescargas);
    }

    /** Copia que se está usando: descargada, del repositorio o ninguna. */
    public Origen getOrigen() { return origen; }

    /** Cuándo se descargó la copia en uso (o, si es la del repositorio, la fecha de sus archivos). */
    public Instant getFechaCopia() { return fechaCopia; }

    /**
     * Carga en {@code red} la mejor copia que haya en disco: primero la descargada y, si no hay o
     * no se puede leer, la del repositorio. Si no hay ninguna, deja la red vacía y lo avisa por
     * consola (la app arranca igual y el actualizador intentará descargar los horarios).
     */
    public RedTransporte cargarAlArrancar() {
        Path descargada = directorioDescargas.resolve(ACTUAL);
        if (tieneHorarios(descargada)) {
            RedTransporte red = cargar(descargada);
            if (red != null) {
                origen = Origen.DESCARGA;
                fechaCopia = leerFechaDescarga(descargada);
                System.out.println("Horarios GTFS cargados de la última descarga (" + descargada.toAbsolutePath() + ").");
                return red;
            }
            System.err.println("No se pudo leer la copia descargada en " + descargada.toAbsolutePath()
                    + "; se usa la del repositorio.");
        }
        File stopTimes = directorioRepositorio.resolve("stop_times.txt").toFile();
        if (esPunteroLfs(stopTimes)) {
            System.err.println("AVISO: stop_times.txt pesa " + stopTimes.length() + " bytes: es un puntero de"
                    + " Git LFS de una versión antigua del repositorio, no los datos. Se ignora: la app descargará los horarios.");
        } else if (tieneHorarios(directorioRepositorio)) {
            RedTransporte red = cargar(directorioRepositorio);
            if (red != null) {
                origen = Origen.REPOSITORIO;
                fechaCopia = red.getFechaDatos();
                return red;
            }
        }
        System.err.println("AVISO: no hay horarios en " + directorioRepositorio.toAbsolutePath()
                + " ni una copia descargada. La app arranca sin horarios hasta que se descarguen.");
        origen = Origen.NINGUNO;
        fechaCopia = null;
        return new RedTransporte();
    }

    /** Crea una carpeta vacía dentro de la de descargas para descomprimir un ZIP nuevo. */
    public Path crearDirectorioTemporal() throws IOException {
        Files.createDirectories(directorioDescargas);
        return Files.createTempDirectory(directorioDescargas, "nuevo-");
    }

    /**
     * Convierte una carpeta temporal ya validada en la copia en uso: guarda la fecha de descarga y
     * cambia las carpetas (la actual pasa a "anterior", la nueva a "actual" y se borra la anterior).
     * Si algo falla a mitad, se recupera la copia anterior.
     */
    public void instalar(Path temporal, Instant fechaDescarga, String url) throws IOException {
        Properties p = new Properties();
        p.setProperty("fecha", fechaDescarga.toString());
        p.setProperty("url", url);
        try (Writer w = Files.newBufferedWriter(temporal.resolve(METADATOS), StandardCharsets.UTF_8)) {
            p.store(w, "Descarga automática de horarios GTFS (US-033)");
        }
        Path actual = directorioDescargas.resolve(ACTUAL);
        Path anterior = directorioDescargas.resolve(ANTERIOR);
        borrar(anterior);
        boolean habiaActual = Files.exists(actual);
        if (habiaActual) Files.move(actual, anterior, StandardCopyOption.ATOMIC_MOVE);
        try {
            Files.move(temporal, actual, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            if (habiaActual) Files.move(anterior, actual, StandardCopyOption.ATOMIC_MOVE);
            throw e;
        }
        borrar(anterior);
        origen = Origen.DESCARGA;
        fechaCopia = fechaDescarga;
    }

    /** Borra una carpeta con todo su contenido (no hace nada si es null o no existe). */
    public static void borrar(Path carpeta) {
        if (carpeta == null || !Files.exists(carpeta)) return;
        try (Stream<Path> rutas = Files.walk(carpeta)) {
            rutas.sorted(Comparator.reverseOrder()).forEach(r -> r.toFile().delete());
        } catch (IOException e) {
            System.err.println("No se pudo borrar " + carpeta + ": " + e.getMessage());
        }
    }

    /** Un stop_times.txt que empieza por "version https://git-lfs" es el "ticket" de Git LFS, no el archivo de verdad. */
    static boolean esPunteroLfs(File stopTimes) {
        if (!stopTimes.isFile() || stopTimes.length() > 1024) return false;
        try {
            return Files.readString(stopTimes.toPath(), StandardCharsets.UTF_8).startsWith("version https://git-lfs");
        } catch (IOException e) {
            return false;
        }
    }

    private static boolean tieneHorarios(Path carpeta) {
        return Files.isRegularFile(carpeta.resolve("stops.txt")) && Files.isRegularFile(carpeta.resolve("stop_times.txt"));
    }

    private static RedTransporte cargar(Path carpeta) {
        try {
            RedTransporte red = new RedTransporte();
            new GTFSLoader().cargarDesdeDirectorio(carpeta.toString(), red);
            return red.getAllEstaciones().isEmpty() ? null : red;
        } catch (RuntimeException e) {
            System.err.println("Error al leer los horarios de " + carpeta + ": " + e.getMessage());
            return null;
        }
    }

    private static Instant leerFechaDescarga(Path carpeta) {
        try (Reader r = Files.newBufferedReader(carpeta.resolve(METADATOS), StandardCharsets.UTF_8)) {
            Properties p = new Properties();
            p.load(r);
            return Instant.parse(p.getProperty("fecha"));
        } catch (IOException | RuntimeException e) {
            // Sin fecha se considera antigua y se volverá a descargar en la próxima comprobación
            return null;
        }
    }
}
