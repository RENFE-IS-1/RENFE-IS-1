package loader;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * US-033: GTFS pequeño e inventado para los tests (nada sale a Internet). Tres estaciones (A, B y
 * C) y una línea de Madrid (route_id empieza por "10") con dos trenes: A→B a las 08:00 y B→C a las
 * 09:00, todos los días entre {@code inicio} y {@code fin}.
 */
public final class GtfsDePrueba {

    private static final DateTimeFormatter FECHA = DateTimeFormatter.BASIC_ISO_DATE;

    private GtfsDePrueba() {}

    /** Archivos del GTFS (nombre → contenido) con la línea {@code linea}. */
    public static Map<String, String> archivos(String linea, LocalDate inicio, LocalDate fin) {
        Map<String, String> a = new LinkedHashMap<>();
        a.put("agency.txt", "agency_id,agency_name,agency_url,agency_timezone\n1071VC,Renfe Cercanias,https://renfe.test,Europe/Madrid\n");
        a.put("stops.txt", "stop_id,stop_name,stop_lat,stop_lon\nA,Origen,40.40,-3.70\nB,Intermedia,40.45,-3.72\nC,Final,40.50,-3.74\n");
        a.put("routes.txt", "route_id,route_short_name,route_long_name,route_type,route_color,route_text_color\n"
                + "10T" + linea + "," + linea + ",Linea de prueba,2,75B6E0,FFFFFF\n");
        a.put("trips.txt", "route_id,service_id,trip_id,trip_headsign,wheelchair_accessible,block_id,shape_id\n"
                + "10T" + linea + ",SVC,T1" + linea + ",,1,,\n10T" + linea + ",SVC,T2" + linea + ",,1,,\n");
        a.put("stop_times.txt", "trip_id,arrival_time,departure_time,stop_id,stop_sequence\n"
                + "T1" + linea + ",08:00:00,08:00:00,A,1\nT1" + linea + ",08:30:00,08:30:00,B,2\n"
                + "T2" + linea + ",09:00:00,09:00:00,B,1\nT2" + linea + ",09:30:00,09:30:00,C,2\n");
        a.put("calendar.txt", "service_id,monday,tuesday,wednesday,thursday,friday,saturday,sunday,start_date,end_date\n"
                + "SVC,1,1,1,1,1,1,1," + inicio.format(FECHA) + "," + fin.format(FECHA) + "\n");
        a.put("transfers.txt", "from_stop_id,to_stop_id,from_route_id,to_route_id,from_trip_id,to_trip_id,transfer_type,min_transfer_time\n");
        return a;
    }

    /** Comprime los archivos en un ZIP (en memoria). */
    public static byte[] zip(Map<String, String> archivos) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            for (Map.Entry<String, String> e : archivos.entrySet()) {
                zip.putNextEntry(new ZipEntry(e.getKey()));
                zip.write(e.getValue().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return bytes.toByteArray();
    }
}
