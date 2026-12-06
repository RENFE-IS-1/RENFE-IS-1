package consultas;

import modelo.Estacion;
import repositorio.RedTransporte;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Pattern;

public class BuscadorEstaciones {
    private static final Pattern DIACRITICOS = Pattern.compile("\\p{M}");
    private final RedTransporte red;

    public BuscadorEstaciones(RedTransporte red) {
        this.red = red;
    }

    public List<Estacion> buscar(String texto) {
        List<Estacion> resultado = new ArrayList<>();
        if (texto == null || texto.isBlank()) return resultado;

        // 1. Busqueda por ID exacto
        Estacion porId = red.getEstacion(texto.trim());
        if (porId != null) {
            resultado.add(porId);
            return resultado;
        }

        String buscado = normalizar(texto);

        // 2. Busqueda por nombre exacto (normalizado sin tildes ni mayúsculas)
        for (Estacion e : red.getAllEstaciones()) {
            if (normalizar(e.getNombre()).equals(buscado)) {
                resultado.add(e);
                return resultado; // Devuelve solo 1 si es coincidencia exacta
            }
        }

        // 3. Busqueda parcial (contiene la palabra)
        for (Estacion e : red.getAllEstaciones()) {
            if (normalizar(e.getNombre()).contains(buscado)) {
                resultado.add(e);
            }
        }

        // 4. Si no encontro nada por contención, busca coincidencias aproximadas (tolerancia a erratas)
        if (resultado.isEmpty() && buscado.length() >= 3) {
            for (Estacion e : red.getAllEstaciones()) {
                String norm = normalizar(e.getNombre());
                if (esSimilar(buscado, norm) || contienePalabraSimilar(buscado, norm)) {
                    resultado.add(e);
                }
            }
        }

        resultado.sort(Comparator.comparing(Estacion::getNombre));
        return resultado;
    }

    public static String normalizar(String texto) {
        if (texto == null) return "";
        String descompuesto = Normalizer.normalize(texto, Normalizer.Form.NFD);
        return DIACRITICOS.matcher(descompuesto).replaceAll("").toLowerCase().trim();
    }

    private static boolean esSimilar(String s1, String s2) {
        // Distancia Levenshtein real: permite inserciones, borrados y sustituciones.
        int maxDist = Math.max(1, s1.length() / 4);
        if (Math.abs(s1.length() - s2.length()) > maxDist) return false;

        int[] anterior = new int[s2.length() + 1];
        int[] actual = new int[s2.length() + 1];
        for (int j = 0; j <= s2.length(); j++) anterior[j] = j;

        for (int i = 1; i <= s1.length(); i++) {
            actual[0] = i;
            for (int j = 1; j <= s2.length(); j++) {
                int coste = s1.charAt(i - 1) == s2.charAt(j - 1) ? 0 : 1;
                actual[j] = Math.min(Math.min(actual[j - 1] + 1, anterior[j] + 1), anterior[j - 1] + coste);
            }
            int[] temporal = anterior;
            anterior = actual;
            actual = temporal;
        }
        return anterior[s2.length()] <= maxDist;
    }

    /**
     * Los nombres GTFS pueden incluir municipio y tipo de estación (por ejemplo,
     * "Madrid-Atocha Cercanías"). Compara también cada palabra para que una errata
     * en el nombre principal no falle por la longitud de los calificadores.
     */
    private static boolean contienePalabraSimilar(String buscado, String nombre) {
        String[] palabrasNombre = nombre.split("[^\\p{L}\\p{N}]+");
        String[] palabrasBuscadas = buscado.split("[^\\p{L}\\p{N}]+");

        if (palabrasBuscadas.length <= 1) {
            for (String palabra : palabrasNombre) {
                if (esSimilar(buscado, palabra)) return true;
            }
            return false;
        }

        for (String pb : palabrasBuscadas) {
            if (pb.length() < 3) continue;
            boolean coincide = false;
            for (String pn : palabrasNombre) {
                if (pn.contains(pb) || esSimilar(pb, pn)) {
                    coincide = true;
                    break;
                }
            }
            if (!coincide) return false;
        }
        return true;
    }
}