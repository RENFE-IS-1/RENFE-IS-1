package servicio;

import consultas.BuscadorEstaciones;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import modelo.CoberturaTitulo;
import modelo.ParadaIntermedia;
import modelo.Ruta;
import modelo.TipoTituloTransporte;
import modelo.Tramo;

/**
 * US-027: compara cada ruta con el título de transporte que el viajero tiene guardado y ajusta el
 * precio que pagaría.
 *
 * <ul>
 *   <li>Abono Transportes: cubre la ruta si ninguna estación del viaje está más allá de su zona
 *       (el abono A cubre también la zona 0) y no usa la C9, que tiene billete propio de Zona Verde.</li>
 *   <li>Bonotren e Ida y Regreso: cubren la ruta si su origen y su destino coinciden con los del
 *       título, en cualquier sentido.</li>
 *   <li>Un título caducado en la fecha del viaje, un abono sin zona, un Bonotren o ida y vuelta sin
 *       trayecto o una ruta sin precio nunca se dan por cubiertos (criterio 8).</li>
 * </ul>
 *
 * El precio con el título (0 € con abono, precio por viaje del Bonotren) solo se aplica si la ruta
 * está cubierta. Si no, se deja el del billete sencillo, que es lo que el viajero tendría que pagar
 * (criterio 6).
 */
public class ComprobadorTituloTransporte {

    /** Título guardado por el viajero, tal como lo manda la web. */
    public record TituloViajero(TipoTituloTransporte tipo, String zonaAbono,
                                String trayectoOrigen, String trayectoDestino, LocalDate caducidad) {}

    private final TarifasCercanias tarifas;

    public ComprobadorTituloTransporte(TarifasCercanias tarifas) {
        this.tarifas = tarifas;
    }

    public ComprobadorTituloTransporte() {
        this(TarifasCercanias.porDefecto());
    }

    /** Aplica el título a todas las rutas. Con Billete Sencillo (o sin título) no cambia nada. */
    public void aplicar(List<Ruta> rutas, TituloViajero titulo) {
        if (titulo == null || titulo.tipo() == null || titulo.tipo() == TipoTituloTransporte.BILLETE_SENCILLO) return;
        for (Ruta ruta : rutas) aplicar(ruta, titulo);
    }

    void aplicar(Ruta ruta, TituloViajero titulo) {
        TipoTituloTransporte tipo = titulo.tipo();
        Double precioSencillo = ruta.isPrecioDisponible() ? ruta.getPrecioTotal() : null;

        LocalDate diaViaje = ruta.getFechaHoraSalida() != null ? ruta.getFechaHoraSalida().toLocalDate() : null;
        if (titulo.caducidad() != null && diaViaje != null && diaViaje.isAfter(titulo.caducidad())) {
            ruta.aplicarTitulo(tipo, CoberturaTitulo.CADUCADO, precioSencillo,
                    "Tu título caducó el " + titulo.caducidad() + " y no vale para la fecha del viaje.", null);
            return;
        }

        switch (tipo) {
            case ABONO_TRANSPORTES -> aplicarAbono(ruta, titulo, precioSencillo);
            case BONOTREN, IDA_REGRESO -> aplicarTrayecto(ruta, titulo, precioSencillo);
            default -> { }
        }
    }

    private void aplicarAbono(Ruta ruta, TituloViajero titulo, Double precioSencillo) {
        TipoTituloTransporte tipo = titulo.tipo();
        int zonaUsuario = TarifasCercanias.indiceZona(titulo.zonaAbono());
        if (zonaUsuario < 0) {
            ruta.aplicarTitulo(tipo, CoberturaTitulo.NO_COMPROBABLE, precioSencillo,
                    "Tu abono no tiene zona guardada: indícala en «Mi cuenta» para comprobar si cubre el viaje.", null);
            return;
        }
        if (precioSencillo == null) {
            ruta.aplicarTitulo(tipo, CoberturaTitulo.NO_COMPROBABLE, null,
                    "No se conoce la zona de alguna estación del viaje, así que no se puede comprobar tu abono.", null);
            return;
        }
        // El abono de zona A cubre también la zona 0 (en el Consorcio la zona 0 forma parte de la A).
        int alcance = Math.max(zonaUsuario, TarifasCercanias.indiceZona("A"));
        String zonaAbono = TarifasCercanias.zonaEn(zonaUsuario == 0 ? alcance : zonaUsuario);

        List<Tramo> tramos = ruta.getTramos();
        int masLejana = -1;
        Integer primerTramoFuera = null;
        String motivoTramo = null;
        for (int i = 0; i < tramos.size(); i++) {
            Tramo tramo = tramos.get(i);
            if (tramo.isTramoAPie()) continue;
            if (esZonaVerde(tramo)) {
                if (primerTramoFuera == null) {
                    primerTramoFuera = i;
                    motivoTramo = "la C9 tiene billete propio de Zona Verde";
                }
                continue;
            }
            for (String estacion : estacionesDe(tramo)) {
                int zona = TarifasCercanias.indiceZona(tarifas.zonaDe(estacion));
                if (zona > masLejana) masLejana = zona;
                if (zona > alcance && primerTramoFuera == null) {
                    primerTramoFuera = i;
                    motivoTramo = "en este tramo el tren sale de tu zona";
                }
            }
        }

        if (primerTramoFuera == null) {
            ruta.aplicarTitulo(tipo, CoberturaTitulo.CUBIERTA,
                    TarifasCercanias.precio(ruta.getZonas(), false, tipo),
                    "Tu Abono Transportes de zona " + zonaAbono + " cubre todo el viaje.", null);
            return;
        }
        String hasta = masLejana >= 0 ? " El viaje llega hasta la zona " + TarifasCercanias.zonaEn(masLejana)
                + (ruta.isZonaVerde() ? " y la Zona Verde" : "") + "." : " El viaje usa la Zona Verde.";
        ruta.aplicarTitulo(tipo, CoberturaTitulo.NO_CUBIERTA, precioSencillo,
                "Tu Abono Transportes es de zona " + zonaAbono + "." + hasta
                        + " Queda fuera desde el tramo " + (primerTramoFuera + 1) + ": " + motivoTramo + ".",
                primerTramoFuera);
    }

    private void aplicarTrayecto(Ruta ruta, TituloViajero titulo, Double precioSencillo) {
        TipoTituloTransporte tipo = titulo.tipo();
        if (vacio(titulo.trayectoOrigen()) || vacio(titulo.trayectoDestino())) {
            ruta.aplicarTitulo(tipo, CoberturaTitulo.NO_COMPROBABLE, precioSencillo,
                    "No se puede comprobar tu título: guarda en «Mi cuenta» su estación de origen y de destino.", null);
            return;
        }
        if (ruta.getTramos().isEmpty()) return;
        String origenRuta = BuscadorEstaciones.normalizar(ruta.getTramos().get(0).getOrigen().getNombre());
        String destinoRuta = BuscadorEstaciones.normalizar(
                ruta.getTramos().get(ruta.getTramos().size() - 1).getDestino().getNombre());
        String origenTitulo = BuscadorEstaciones.normalizar(titulo.trayectoOrigen());
        String destinoTitulo = BuscadorEstaciones.normalizar(titulo.trayectoDestino());
        boolean coincide = (origenRuta.contains(origenTitulo) && destinoRuta.contains(destinoTitulo))
                || (origenRuta.contains(destinoTitulo) && destinoRuta.contains(origenTitulo));
        String trayecto = titulo.trayectoOrigen().trim() + " ↔ " + titulo.trayectoDestino().trim();

        if (!coincide) {
            ruta.aplicarTitulo(tipo, CoberturaTitulo.NO_CUBIERTA, precioSencillo,
                    "Tu " + tipo.getNombre() + " vale para " + trayecto + " y esta ruta va entre otras estaciones.", null);
            return;
        }
        if (precioSencillo == null) {
            ruta.aplicarTitulo(tipo, CoberturaTitulo.NO_COMPROBABLE, null,
                    "No se conoce la zona de alguna estación del viaje, así que no se puede calcular el precio con tu título.", null);
            return;
        }
        ruta.aplicarTitulo(tipo, CoberturaTitulo.CUBIERTA,
                TarifasCercanias.precio(ruta.getZonas(), ruta.isZonaVerde(), tipo),
                "Tu " + tipo.getNombre() + " vale para " + trayecto + ".", null);
    }

    private static boolean esZonaVerde(Tramo tramo) {
        return tramo.getLinea() != null
                && TarifasCercanias.LINEA_ZONA_VERDE.equalsIgnoreCase(tramo.getLinea().getShortName());
    }

    /** Estaciones por las que pasa un tramo de tren: subida, paradas intermedias y bajada. */
    private static List<String> estacionesDe(Tramo tramo) {
        List<String> ids = new ArrayList<>();
        ids.add(tramo.getOrigen().getId());
        for (ParadaIntermedia p : tramo.getParadasIntermedias()) ids.add(p.id());
        ids.add(tramo.getDestino().getId());
        return ids;
    }

    private static boolean vacio(String texto) {
        return texto == null || texto.isBlank();
    }
}
