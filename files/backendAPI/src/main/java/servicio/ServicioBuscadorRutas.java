package servicio;

import modelo.Estacion;
import modelo.Linea;
import modelo.MotivoSinRuta;
import modelo.ParadaHorario;
import modelo.Ruta;
import modelo.TipoTituloTransporte;
import modelo.Tramo;
import modelo.Transbordo;
import modelo.Viaje;
import repositorio.RedTransporte;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.*;

/**
 * Búsqueda de rutas entre dos estaciones sobre los recorridos reales de los trenes.
 */
public class ServicioBuscadorRutas {
    /** Espera de reserva cuando GTFS no proporciona una regla para ese cambio concreto. */
    private static final int TIEMPO_TRANSBORDO_PREDETERMINADO_SEGUNDOS = 120;
    /** Una ruta con un transbordo más solo se ofrece si ahorra al menos estos minutos. */
    private static final int AHORRO_MINIMO = 5;
    /** Número máximo de opciones devueltas. */
    private static final int MAX_OPCIONES = 5;
    /** Combinaciones de líneas con trenes reales entre las que se eligen las mejores. */
    private static final int MAX_CANDIDATAS = 15;
    /** Máximo de combinaciones a las que se intenta asignar trenes. */
    private static final int MAX_INTENTOS = 60;
    /** Se descartan las opciones que llegan más de esto después de la mejor. */
    private static final int MAX_RETRASO_MINUTOS = 60;
    /** Margen para la búsqueda binaria: un tren puede llegar a la estación hasta 1 h antes de salir. */
    private static final long MARGEN_PARADA_SEG = 3600;
    private static final ZoneId ZONA_MADRID = ZoneId.of("Europe/Madrid");
    /**
     * Espera máxima razonable en un transbordo. Tras la pasada hacia atrás, una espera mayor solo
     * aparece cuando el servicio cierra por la noche: entonces se propone salir más tarde.
     */
    public static final int MAX_ESPERA_MINUTOS = 120;
    /** Veces que se puede retrasar la salida para evitar una espera nocturna. */
    private static final int MAX_REINTENTOS = 5;
    /** Horizonte máximo para sugerir una próxima salida si no se encuentra ruta en la fecha pedida. */
    private static final int DIAS_HORIZONTE_PRIMERA_SALIDA = 7;
    /** Máximo de trenes por ruta. En la red actual bastan 4 (3 transbordos). */
    private static final int MAX_TRENES = 6;
    /** Límite de pasos de la búsqueda en profundidad, para acotar el tiempo de respuesta. */
    private static final int MAX_PASOS_BUSQUEDA = 500_000;
    private static final int SIN_CAMINO = Integer.MAX_VALUE / 2;

    private static final Linea A_PIE = new Linea("TRANS", "A pie", "Transbordo a pie", "000000");

    private final RedTransporte red;
    private final int tiempoTransbordoPredeterminadoSegundos;
    private List<Recorrido> recorridos;                      // se construyen en la primera búsqueda
    private Map<String, List<int[]>> recorridosPorEstacion;  // estación -> {recorrido, posición}
    /** estación -> línea comercial -> horarios de esa línea en la estación, ordenados por llegada. */
    private final Map<String, Map<String, List<ParadaHorario>>> horariosPorEstacionYLinea = new HashMap<>();
    /**
     * block_id -> viajes del bloque ordenados por hora de salida. Dos viajes seguidos del mismo
     * bloque los hace el mismo tren sin que el viajero se baje.
     */
    private final Map<String, List<String>> viajesPorBloque = new HashMap<>();

    /** Secuencia de estaciones de una línea, con los minutos desde la salida de la primera. */
    private static final class Recorrido {
        final Linea linea;
        final String[] estaciones;
        final int[] llegada;
        final int[] salida;
        /** service_id de los viajes de este recorrido: dicen qué días circula. */
        final Set<String> servicios = new HashSet<>();

        Recorrido(Linea linea, String[] estaciones, int[] llegada, int[] salida) {
            this.linea = linea;
            this.estaciones = estaciones;
            this.llegada = llegada;
            this.salida = salida;
        }
    }

    /** Tramo de una ruta en construcción: en tren (recorrido >= 0) o a pie (recorrido = -1). */
    private record Paso(int recorrido, String desde, String hasta, int minutos, int segundos) {}

    /** Estado de una búsqueda concreta. */
    private final class Busqueda {
        final String destino;
        final Map<String, Integer> trenesHasta;
        final int limiteTrenes;
        final boolean[] activo;
        final Map<String, List<Paso>> mejorPorLineas = new HashMap<>();
        final Map<String, Integer> tiempoPorLineas = new HashMap<>();
        final Map<String, Integer> trenesPorLineas = new HashMap<>();
        final Deque<Paso> camino = new ArrayDeque<>();
        final Set<String> visitadas = new HashSet<>();
        /** Mejor tiempo con que se ha llegado a (estación, tramos usados, última línea). */
        final Map<String, Integer> mejorEstado = new HashMap<>();
        int pasos = 0;

        Busqueda(String destino, Map<String, Integer> trenesHasta, int limiteTrenes, boolean[] activo) {
            this.activo = activo;
            this.destino = destino;
            this.trenesHasta = trenesHasta;
            this.limiteTrenes = limiteTrenes;
        }

        void explorar(String x, int trenes, int minutos, int ultimoRecorrido, boolean vieneAPie) {
            if (++pasos > MAX_PASOS_BUSQUEDA) return;

            for (int[] rp : recorridosPorEstacion.getOrDefault(x, List.of())) {
                if (rp[0] == ultimoRecorrido) continue;
                if (!activo[rp[0]]) continue;
                Recorrido r = recorridos.get(rp[0]);
                int espera = 0;
                if (trenes > 0 && !vieneAPie) {
                    Recorrido anterior = ultimoRecorrido >= 0 ? recorridos.get(ultimoRecorrido) : null;
                    int segundos = anterior == null ? tiempoTransbordoPredeterminadoSegundos
                            : tiempoEstimadoTransbordo(anterior, r, x);
                    if (segundos < 0) continue;
                    espera = (int) Math.ceil(segundos / 60.0);
                }
                int i = rp[1];
                for (int j = i + 1; j < r.estaciones.length; j++) {
                    String y = r.estaciones[j];
                    if (visitadas.contains(y)) continue;
                    if (trenes + 1 + trenesHasta.getOrDefault(y, SIN_CAMINO) > limiteTrenes) continue;
                    int t = minutos + espera + r.llegada[j] - r.salida[i];
                    avanzar(new Paso(rp[0], x, y, r.llegada[j] - r.salida[i], 0), y, trenes + 1, t, rp[0], false);
                }
            }

            if (!vieneAPie) {
                for (Transbordo tb : red.getTransbordosDesde(x)) {
                    if (tb.getTransferType() < 0 || tb.getTransferType() > 2) continue;
                    String y = tb.getToStopId();
                    if (y.equals(x) || visitadas.contains(y) || red.getEstacion(y) == null) continue;
                    if (trenes + 1 + trenesHasta.getOrDefault(y, SIN_CAMINO) > limiteTrenes) continue;
                    int segundosAndando = tb.getMinTransferTime() > 0
                            ? tb.getMinTransferTime() : tiempoTransbordoPredeterminadoSegundos;
                    int andando = (int) Math.ceil(segundosAndando / 60.0);
                    avanzar(new Paso(-1, x, y, andando, segundosAndando), y, trenes + 1,
                            minutos + andando, -1, true);
                }
            }
        }

        private void avanzar(Paso paso, String y, int trenes, int minutos, int recorrido, boolean aPie) {
            String linea = aPie ? "a pie" : recorridos.get(recorrido).linea.getShortName();
            String estado = y + "|" + trenes + "|" + linea;
            Integer mejor = mejorEstado.get(estado);
            if (mejor != null && mejor <= minutos && !y.equals(destino)) return;
            mejorEstado.put(estado, mejor == null ? minutos : Math.min(mejor, minutos));

            camino.addLast(paso);
            visitadas.add(y);
            if (y.equals(destino)) {
                registrar(trenes, minutos);
            } else {
                explorar(y, trenes, minutos, recorrido, aPie);
            }
            visitadas.remove(y);
            camino.removeLast();
        }

        private void registrar(int trenes, int minutos) {
            StringBuilder clave = new StringBuilder();
            for (Paso p : camino) {
                clave.append(p.recorrido() < 0 ? "a pie" : recorridos.get(p.recorrido()).linea.getShortName()).append('>');
            }
            String k = clave.toString();
            Integer previo = tiempoPorLineas.get(k);
            if (previo == null || minutos < previo) {
                tiempoPorLineas.put(k, minutos);
                trenesPorLineas.put(k, trenes);
                mejorPorLineas.put(k, new ArrayList<>(camino));
            }
        }
    }

    public ServicioBuscadorRutas(RedTransporte red) {
        this(red, TIEMPO_TRANSBORDO_PREDETERMINADO_SEGUNDOS);
    }

    public ServicioBuscadorRutas(RedTransporte red, int tiempoTransbordoPredeterminadoSegundos) {
        if (tiempoTransbordoPredeterminadoSegundos < 0) {
            throw new IllegalArgumentException("El tiempo predeterminado de transbordo no puede ser negativo.");
        }
        this.red = red;
        this.tiempoTransbordoPredeterminadoSegundos = tiempoTransbordoPredeterminadoSegundos;
        red.alCambiarHorarios(this::reiniciarIndices);
    }

    /** Borra los índices hechos con los horarios anteriores (se llama al cambiar los horarios). */
    private synchronized void reiniciarIndices() {
        recorridos = null;
        recorridosPorEstacion = null;
        horariosPorEstacionYLinea.clear();
        viajesPorBloque.clear();
    }

    /** Rutas saliendo ahora (hora de Madrid). */
    public List<Ruta> buscarRutas(Estacion origen, Estacion destino) {
        return buscarRutas(origen, destino, LocalDateTime.now(ZONA_MADRID));
    }

    /** Rutas saliendo hoy a la hora indicada. */
    public List<Ruta> buscarRutas(Estacion origen, Estacion destino, LocalTime horaSalida) {
        return buscarRutas(origen, destino, LocalDateTime.of(LocalDate.now(ZONA_MADRID), horaSalida));
    }

    /** Rutas saliendo a partir de la fecha y hora indicadas (Billete Sencillo por defecto). */
    public List<Ruta> buscarRutas(Estacion origen, Estacion destino, LocalDateTime salida) {
        return buscarRutas(origen, destino, salida, TipoTituloTransporte.BILLETE_SENCILLO);
    }

    /** Rutas saliendo a partir de la fecha y hora indicadas con el título de transporte elegido (US-027). */
    public List<Ruta> buscarRutas(Estacion origen, Estacion destino, LocalDateTime salida, TipoTituloTransporte titulo) {
        return red.leerHorarios(() -> buscarRutasConHorarios(origen, destino, salida, titulo));
    }

    /** Rutas que llegan como máximo a la fecha y hora indicadas (Billete Sencillo por defecto). */

    /**
     * Busca la primera salida real que se pueda ofrecer a partir del instante indicado. La consulta
     * de rutas cubre como máximo dos días, así que se avanza día a día para encontrar servicios con
     * calendarios semanales o excepciones GTFS posteriores. Devuelve null si no hay una ruta en el
     * horizonte de siete días.
     */
    public LocalDateTime buscarPrimeraSalidaDisponible(Estacion origen, Estacion destino, LocalDateTime desde) {
        if (origen == null || destino == null || desde == null || origen.getId().equals(destino.getId())) {
            return null;
        }

        LocalDateTime limite = desde.withSecond(0).withNano(0);
        for (int dia = 0; dia <= DIAS_HORIZONTE_PRIMERA_SALIDA; dia++) {
            LocalDateTime consulta = dia == 0
                    ? limite
                    : limite.toLocalDate().plusDays(dia).atStartOfDay();
            LocalDateTime primera = buscarRutas(origen, destino, consulta).stream()
                    .map(Ruta::getFechaHoraSalida)
                    .filter(Objects::nonNull)
                    .filter(salida -> !salida.isBefore(limite))
                    .min(Comparator.naturalOrder())
                    .orElse(null);
            if (primera != null) return primera;
        }
        return null;
    }

    /** Rutas que llegan como máximo a la fecha y hora indicadas, con GTFS y retrasos Renfe activos. */
    public List<Ruta> buscarRutasLlegadaAntes(Estacion origen, Estacion destino, LocalDateTime limiteLlegada) {
        return buscarRutasLlegadaAntes(origen, destino, limiteLlegada, TipoTituloTransporte.BILLETE_SENCILLO);
    }

    /** Rutas que llegan como máximo a la fecha y hora indicadas con el título de transporte elegido (US-027). */
    public List<Ruta> buscarRutasLlegadaAntes(Estacion origen, Estacion destino, LocalDateTime limiteLlegada, TipoTituloTransporte titulo) {
        return red.leerHorarios(() -> buscarRutasLlegadaAntesConHorarios(origen, destino, limiteLlegada, titulo));
    }

    /** US-022, criterio 7: explica por qué una búsqueda entre dos estaciones no ha dado rutas. */
    public MotivoSinRuta motivoSinRuta(Estacion origen, Estacion destino, LocalDateTime fechaHora) {
        if (origen == null || destino == null || origen.getId().equals(destino.getId())) {
            return MotivoSinRuta.MISMA_ESTACION;
        }
        LocalDateTime hora = fechaHora != null ? fechaHora : LocalDateTime.now(ZONA_MADRID);
        return red.leerHorarios(() -> {
            construirRecorridos();
            boolean[] todos = new boolean[recorridos.size()];
            Arrays.fill(todos, true);
            if (!calcularTrenesHasta(destino.getId(), todos).containsKey(origen.getId())) {
                return MotivoSinRuta.SIN_CONEXION;
            }
            LocalDate dia = hora.toLocalDate();
            // El día siguiente al último de los horarios tampoco está cubierto, aunque la víspera sí haya trenes
            LocalDate inicio = red.getInicioValidez(), fin = red.getFinValidez();
            if ((fin != null && dia.isAfter(fin)) || (inicio != null && dia.isBefore(inicio))) {
                return MotivoSinRuta.HORARIOS_NO_VIGENTES;
            }
            boolean[] activos = recorridosActivos(dia.minusDays(1), dia.plusDays(1));
            boolean alguno = false;
            for (boolean a : activos) alguno |= a;
            if (!alguno) return MotivoSinRuta.HORARIOS_NO_VIGENTES;
            if (!calcularTrenesHasta(destino.getId(), recorridosActivos(dia, dia)).containsKey(origen.getId())) {
                return MotivoSinRuta.SIN_SERVICIO_ESE_DIA;
            }
            return MotivoSinRuta.SIN_TRENES_A_ESA_HORA;
        });
    }

    private List<Ruta> buscarRutasConHorarios(Estacion origen, Estacion destino, LocalDateTime salida, TipoTituloTransporte titulo) {
        List<Ruta> opciones = new ArrayList<>();
        if (origen == null || destino == null || salida == null
                || origen.getId().equals(destino.getId())) return opciones;
        construirRecorridos();

        LocalDate dia = salida.toLocalDate();
        List<RutaProgramada> elegidas = buscarEnDias(origen, destino, salida, dia.minusDays(1), dia.plusDays(1), false, titulo);
        if (elegidas.isEmpty()) {
            elegidas = buscarEnDias(origen, destino, salida, dia.plusDays(1), dia.plusDays(1), false, titulo);
        }
        for (RutaProgramada rp : elegidas) opciones.add(rp.ruta());
        return opciones;
    }

    private List<Ruta> buscarRutasLlegadaAntesConHorarios(Estacion origen, Estacion destino,
                                                           LocalDateTime limiteLlegada, TipoTituloTransporte titulo) {
        List<Ruta> opciones = new ArrayList<>();
        if (origen == null || destino == null || limiteLlegada == null
                || origen.getId().equals(destino.getId())) return opciones;
        construirRecorridos();

        LocalDate dia = limiteLlegada.toLocalDate();
        List<RutaProgramada> elegidas = buscarEnDias(origen, destino, limiteLlegada,
                dia.minusDays(2), dia, true, titulo);
        for (RutaProgramada ruta : elegidas) opciones.add(ruta.ruta());
        return opciones;
    }

    private List<RutaProgramada> buscarEnDias(Estacion origen, Estacion destino, LocalDateTime referencia,
                                              LocalDate desdeDia, LocalDate hastaDia, boolean llegarAntes,
                                              TipoTituloTransporte titulo) {
        boolean[] activo = recorridosActivos(desdeDia, hastaDia);
        Map<String, Integer> trenesHasta = calcularTrenesHasta(destino.getId(), activo);
        Integer minimoTrenes = trenesHasta.get(origen.getId());
        if (minimoTrenes == null) return List.of();
        int minimo = minimoTrenes;

        Busqueda b = new Busqueda(destino.getId(), trenesHasta, Math.min(minimo + 1, MAX_TRENES), activo);
        b.visitadas.add(origen.getId());
        b.explorar(origen.getId(), 0, 0, -1, false);

        List<String> candidatas = new ArrayList<>(b.mejorPorLineas.keySet());
        candidatas.sort(Comparator.comparingInt((String k) -> b.tiempoPorLineas.get(k))
                .thenComparingInt(k -> b.trenesPorLineas.get(k))
                .thenComparing(k -> k));

        List<RutaProgramada> programadas = new ArrayList<>();
        for (int i = 0; i < candidatas.size() && i < MAX_INTENTOS && programadas.size() < MAX_CANDIDATAS; i++) {
            String k = candidatas.get(i);
            RutaProgramada rp = llegarAntes
                    ? programarAntes(b.mejorPorLineas.get(k), referencia, b.trenesPorLineas.get(k), k, titulo)
                    : programar(b.mejorPorLineas.get(k), referencia, b.trenesPorLineas.get(k), k, MAX_REINTENTOS, titulo);
            if (rp != null) programadas.add(rp);
        }
        if (programadas.isEmpty()) return List.of();
        if (llegarAntes) return elegirSalidasMasTardias(programadas, minimo);

        LocalDateTime mejorLlegadaMinimo = LocalDateTime.MAX;
        LocalDateTime mejorLlegada = LocalDateTime.MAX;
        for (RutaProgramada rp : programadas) {
            if (rp.tramos() == minimo && rp.llegada().isBefore(mejorLlegadaMinimo)) mejorLlegadaMinimo = rp.llegada();
            if (rp.llegada().isBefore(mejorLlegada)) mejorLlegada = rp.llegada();
        }
        List<RutaProgramada> elegidas = new ArrayList<>();
        for (RutaProgramada rp : programadas) {
            boolean aceptable = rp.tramos() == minimo || mejorLlegadaMinimo == LocalDateTime.MAX
                    || !rp.llegada().isAfter(mejorLlegadaMinimo.minusMinutes(AHORRO_MINIMO));
            boolean cercana = !rp.llegada().isAfter(mejorLlegada.plusMinutes(MAX_RETRASO_MINUTOS));
            if (aceptable && cercana) elegidas.add(rp);
        }
        elegidas.sort(Comparator.comparing(RutaProgramada::llegada)
                .thenComparingInt(RutaProgramada::tramos)
                .thenComparing(RutaProgramada::clave));
        return elegidas.subList(0, Math.min(MAX_OPCIONES, elegidas.size()));
    }

    /**
     * US-011, criterio 4: entre las rutas que llegan a tiempo, elige las que salen más tarde. Lo
     * necesitamos porque al pedir «Llegar antes de» la mejor opción es la más cercana a la hora pedida:
     * antes se elegían las que llegaban más pronto y podía salir solo un tren de madrugada.
     * Como al buscar por salida, un transbordo de más solo se acepta si ahorra AHORRO_MINIMO minutos y
     * se descartan las que salen más de MAX_RETRASO_MINUTOS antes que la mejor.
     */
    private static List<RutaProgramada> elegirSalidasMasTardias(List<RutaProgramada> programadas, int minimo) {
        LocalDateTime mejorSalida = LocalDateTime.MIN;
        LocalDateTime mejorSalidaMinimo = LocalDateTime.MIN;
        for (RutaProgramada rp : programadas) {
            LocalDateTime salida = rp.ruta().getFechaHoraSalida();
            if (salida.isAfter(mejorSalida)) mejorSalida = salida;
            if (rp.tramos() == minimo && salida.isAfter(mejorSalidaMinimo)) mejorSalidaMinimo = salida;
        }
        List<RutaProgramada> elegidas = new ArrayList<>();
        for (RutaProgramada rp : programadas) {
            LocalDateTime salida = rp.ruta().getFechaHoraSalida();
            boolean aceptable = rp.tramos() == minimo || !salida.isBefore(mejorSalidaMinimo.plusMinutes(AHORRO_MINIMO));
            boolean cercana = !salida.isBefore(mejorSalida.minusMinutes(MAX_RETRASO_MINUTOS));
            if (aceptable && cercana) elegidas.add(rp);
        }
        elegidas.sort(Comparator.comparing((RutaProgramada rp) -> rp.ruta().getFechaHoraSalida()).reversed()
                .thenComparingInt(RutaProgramada::tramos)
                .thenComparing(RutaProgramada::clave));
        return elegidas.subList(0, Math.min(MAX_OPCIONES, elegidas.size()));
    }

    /** Qué recorridos tienen algún tren entre las dos fechas (incluidas). */
    private boolean[] recorridosActivos(LocalDate desde, LocalDate hasta) {
        boolean[] activo = new boolean[recorridos.size()];
        for (int i = 0; i < recorridos.size(); i++) {
            buscar:
            for (String servicio : recorridos.get(i).servicios) {
                for (LocalDate d = desde; !d.isAfter(hasta); d = d.plusDays(1)) {
                    if (red.isServicioActivo(servicio, d)) { activo[i] = true; break buscar; }
                }
            }
        }
        return activo;
    }

    /** Ruta con trenes concretos, más los datos necesarios para ordenarla. */
    private record RutaProgramada(Ruta ruta, LocalDateTime llegada, int tramos, String clave) {}

    private record TrenElegido(LocalDateTime salida, LocalDateTime llegada, Linea linea,
                               String viaje, LocalDateTime inicioDia) {
        TrenElegido(LocalDateTime salida, LocalDateTime llegada, Linea linea) {
            this(salida, llegada, linea, null, null);
        }
    }

    private RutaProgramada programar(List<Paso> pasos, LocalDateTime salida, int tramos, String clave,
                                     int reintentos, TipoTituloTransporte titulo) {
        int n = pasos.size();
        TrenElegido[] ida = new TrenElegido[n];
        LocalDateTime t = salida.withSecond(0).withNano(0);
        for (int i = 0; i < n; i++) {
            Paso p = pasos.get(i);
            if (p.recorrido() < 0) {
                ida[i] = new TrenElegido(t, t.plusSeconds(p.segundos()), A_PIE);
            } else {
                TrenElegido trenAnterior = i > 0 && pasos.get(i - 1).recorrido() >= 0 ? ida[i - 1] : null;
                ida[i] = siguienteTren(lineaDe(p), p.desde(), p.hasta(), t, trenAnterior, p.desde());
                TrenElegido mismo = (i > 0) ? continuacion(ida[i - 1], lineaDe(p), p.desde(), p.hasta()) : null;
                if (mismo != null && !mismoTren(ida[i - 1], mismo, p.desde())) mismo = null;
                if (mismo != null && (ida[i] == null || !mismo.llegada().isAfter(ida[i].llegada()))) ida[i] = mismo;
                if (ida[i] == null) return null;
            }
            t = ida[i].llegada();
        }
        LocalDateTime llegadaFinal = t;

        TrenElegido[] elegidos = new TrenElegido[n];
        LocalDateTime limite = llegadaFinal;
        for (int i = n - 1; i >= 0; i--) {
            Paso p = pasos.get(i);
            if (p.recorrido() < 0) {
                elegidos[i] = new TrenElegido(limite.minusSeconds(p.segundos()), limite, A_PIE);
            } else {
                TrenElegido mismo = (i < n - 1) ? anterior(elegidos[i + 1], lineaDe(p), p.desde(), p.hasta()) : null;
                if (mismo != null && !mismoTren(mismo, elegidos[i + 1], p.hasta())) mismo = null;
                if (mismo != null && !mismo.salida().isBefore(ida[i].salida())) {
                    elegidos[i] = mismo;
                } else {
                    TrenElegido trenSiguiente = i + 1 < n && pasos.get(i + 1).recorrido() >= 0
                            ? elegidos[i + 1] : null;
                    TrenElegido tarde = ultimoTren(lineaDe(p), p.desde(), p.hasta(), ida[i].salida(), limite,
                            trenSiguiente, p.hasta());
                    elegidos[i] = (tarde != null) ? tarde : ida[i];
                }
            }
            limite = elegidos[i].salida();
        }

        for (int i = 1; i < n; i++) {
            long espera = Duration.between(elegidos[i - 1].llegada(), elegidos[i].salida()).toMinutes();
            if (espera > MAX_ESPERA_MINUTOS) {
                if (reintentos == 0) return null;
                Duration hastaElHueco = Duration.between(elegidos[0].salida(), elegidos[i - 1].llegada());
                int minimoTransbordo = pasos.get(i - 1).recorrido() >= 0 && pasos.get(i).recorrido() >= 0
                        ? Math.max(0, tiempoMinimoTransbordo(elegidos[i - 1], elegidos[i], pasos.get(i).desde()))
                        : 0;
                LocalDateTime nuevaSalida = elegidos[i].salida().minus(hastaElHueco).minusSeconds(minimoTransbordo);
                if (!nuevaSalida.isAfter(elegidos[0].salida())) nuevaSalida = elegidos[0].salida().plusMinutes(1);
                return programar(pasos, nuevaSalida, tramos, clave, reintentos - 1, titulo);
            }
        }

        Ruta ruta = construirRuta(pasos, elegidos, titulo);
        return new RutaProgramada(ruta, llegadaFinal, tramos, clave);
    }

    /** Elige hacia atrás los trenes más tardíos que permiten llegar antes del límite. */
    private RutaProgramada programarAntes(List<Paso> pasos, LocalDateTime limiteLlegada, int tramos,
                                          String clave, TipoTituloTransporte titulo) {
        int n = pasos.size();
        if (n == 0) return null;
        TrenElegido[] elegidos = new TrenElegido[n];
        LocalDateTime noAntes = limiteLlegada.minusDays(1);
        LocalDateTime limite = limiteLlegada;

        for (int i = n - 1; i >= 0; i--) {
            Paso p = pasos.get(i);
            if (p.recorrido() < 0) {
                elegidos[i] = new TrenElegido(limite.minusSeconds(p.segundos()), limite, A_PIE);
            } else {
                TrenElegido mismo = i < n - 1 && pasos.get(i + 1).recorrido() >= 0
                        ? anterior(elegidos[i + 1], lineaDe(p), p.desde(), p.hasta()) : null;
                if (mismo != null && !mismoTren(mismo, elegidos[i + 1], p.hasta())) mismo = null;
                if (mismo != null && !mismo.salida().isBefore(noAntes)) {
                    elegidos[i] = mismo;
                } else {
                    TrenElegido trenSiguiente = i + 1 < n && pasos.get(i + 1).recorrido() >= 0
                            ? elegidos[i + 1] : null;
                    elegidos[i] = ultimoTren(lineaDe(p), p.desde(), p.hasta(), noAntes, limite,
                            trenSiguiente, p.hasta());
                    if (elegidos[i] == null) return null;
                }
            }
            limite = elegidos[i].salida();
        }

        for (int i = 1; i < n; i++) {
            long esperaSegundos = Duration.between(elegidos[i - 1].llegada(), elegidos[i].salida()).getSeconds();
            if (esperaSegundos < 0 || esperaSegundos > MAX_ESPERA_MINUTOS * 60L) return null;
        }
        LocalDateTime llegada = elegidos[n - 1].llegada();
        if (llegada.isAfter(limiteLlegada)) return null;

        Ruta ruta = construirRuta(pasos, elegidos, titulo);
        return new RutaProgramada(ruta, llegada, tramos, clave);
    }

    private Ruta construirRuta(List<Paso> pasos, TrenElegido[] elegidos, TipoTituloTransporte titulo) {
        Ruta ruta = new Ruta();
        int n = pasos.size();
        // US-034 + US-027: estaciones por las que pasa el viaje, para el precio y ámbito zonal
        java.util.Set<String> estacionesEnZonas = new java.util.LinkedHashSet<>();
        boolean usaZonaVerde = false;
        for (Paso paso : pasos) {
            if (paso.recorrido() < 0) continue; // a pie: no cambia las zonas
            Recorrido r = recorridos.get(paso.recorrido());
            if (TarifasCercanias.LINEA_ZONA_VERDE.equalsIgnoreCase(r.linea.getShortName())) {
                usaZonaVerde = true;
            } else {
                estacionesEnZonas.addAll(estacionesEntre(r, paso.desde(), paso.hasta()));
            }
        }
        TarifasCercanias.Tarifa tarifa = TarifasCercanias.porDefecto().calcular(estacionesEnZonas, usaZonaVerde, titulo);
        if (tarifa != null) {
            ruta.setTarifa(
                    tarifa.precio(),
                    tarifa.zonas(),
                    tarifa.zonaVerde(),
                    tarifa.tituloTransporte(),
                    tarifa.soporteTarjeta(),
                    tarifa.ambitoZonal(),
                    tarifa.coronaAbonoRequerida()
            );
        }
        for (int i = 0; i < n; i++) {
            Paso p = pasos.get(i);
            Estacion desde = red.getEstacion(p.desde());
            Estacion hasta = red.getEstacion(p.hasta());
            LocalDateTime sal = elegidos[i].salida();
            Linea linea = elegidos[i].linea();
            int primero = i;
            while (i + 1 < n && pasos.get(i + 1).recorrido() >= 0 && p.recorrido() >= 0
                    && mismoTren(elegidos[i], elegidos[i + 1], pasos.get(i + 1).desde())) {
                linea = lineaComercial(linea, elegidos[i + 1].linea());
                i++;
                p = pasos.get(i);
                hasta = red.getEstacion(p.hasta());
            }
            Tramo tramo = new Tramo(desde, hasta, linea, sal, elegidos[i].llegada(), 0);
            if (p.recorrido() >= 0) completarDatosTren(tramo, pasos, elegidos, primero, i);
            ruta.agregarTramo(tramo);
        }
        return ruta;
    }

    private void completarDatosTren(Tramo tramo, List<Paso> pasos, TrenElegido[] elegidos, int primero, int ultimo) {
        boolean tiempoReal = false;
        List<modelo.ParadaIntermedia> paradas = new ArrayList<>();
        for (int j = primero; j <= ultimo; j++) {
            TrenElegido tren = elegidos[j];
            if (tren.viaje() == null || tren.inicioDia() == null) continue;
            if (red.tieneTiempoReal(tren.viaje(), tren.inicioDia().toLocalDate())) tiempoReal = true;
            List<ParadaHorario> delViaje = paradasOrdenadas(tren.viaje());
            int subida = indiceDeParada(delViaje, pasos.get(j).desde(), -1);
            int bajada = subida < 0 ? -1 : indiceDeParada(delViaje, pasos.get(j).hasta(), subida);
            if (bajada < 0) continue;
            int hasta = (j < ultimo) ? bajada : bajada - 1;
            for (int k = subida + 1; k <= hasta; k++) {
                ParadaHorario ph = delViaje.get(k);
                Estacion e = red.getEstacion(ph.getStopId());
                paradas.add(new modelo.ParadaIntermedia(ph.getStopId(), e == null ? ph.getStopId() : e.getNombre(),
                        llegadaReal(tren.viaje(), ph, tren.inicioDia())));
            }
        }
        tramo.setDatosTren(sentidoDeViaje(elegidos[ultimo].viaje()), tiempoReal, paradas);
    }

    private String sentidoDeViaje(String viaje) {
        if (viaje == null) return null;
        List<ParadaHorario> paradas = paradasOrdenadas(viaje);
        if (paradas.isEmpty()) return null;
        String id = paradas.get(paradas.size() - 1).getStopId();
        Estacion e = red.getEstacion(id);
        return e == null ? id : e.getNombre();
    }

    private List<ParadaHorario> paradasOrdenadas(String viaje) {
        List<ParadaHorario> paradas = new ArrayList<>(red.getRutaDeViaje(viaje));
        paradas.sort(Comparator.comparingInt(ParadaHorario::getStopSequence));
        return paradas;
    }

    private static int indiceDeParada(List<ParadaHorario> paradas, String estacion, int despuesDe) {
        for (int k = despuesDe + 1; k < paradas.size(); k++) {
            if (paradas.get(k).getStopId().equals(estacion)) return k;
        }
        return -1;
    }

    private String vecinoDeBloque(String viaje, int desplazamiento) {
        if (viaje == null) return null;
        Viaje v = red.getViaje(viaje);
        if (v == null || v.getBlockId() == null) return null;
        List<String> bloque = viajesPorBloque.get(v.getBlockId());
        if (bloque == null) return null;
        int i = bloque.indexOf(viaje) + desplazamiento;
        return (i >= 0 && i < bloque.size() && i - desplazamiento >= 0) ? bloque.get(i) : null;
    }

    private boolean mismoTren(TrenElegido a, TrenElegido b) {
        return mismoTren(a, b, null);
    }

    private boolean mismoTren(TrenElegido a, TrenElegido b, String parada) {
        if (a.viaje() == null || b.viaje() == null || !b.viaje().equals(vecinoDeBloque(a.viaje(), 1))
                || a.inicioDia() == null || !a.inicioDia().equals(b.inicioDia())) return false;
        if (parada == null) return true;
        Viaje anterior = red.getViaje(a.viaje());
        Viaje siguiente = red.getViaje(b.viaje());
        if (anterior == null || siguiente == null) return true;
        Transbordo regla = red.getReglaTransbordo(parada, parada, anterior.getId(), siguiente.getId(),
                anterior.getRouteId(), siguiente.getRouteId());
        return regla == null || (regla.getTransferType() != 3 && regla.getTransferType() != 5);
    }

    private TrenElegido continuacion(TrenElegido previo, String linea, String desde, String hasta) {
        String siguiente = vecinoDeBloque(previo.viaje(), 1);
        return siguiente == null ? null : tramoDeViaje(siguiente, linea, desde, hasta, previo.inicioDia(),
                previo.llegada(), null);
    }

    private TrenElegido anterior(TrenElegido posterior, String linea, String desde, String hasta) {
        String previo = vecinoDeBloque(posterior.viaje(), -1);
        return previo == null ? null : tramoDeViaje(previo, linea, desde, hasta, posterior.inicioDia(),
                null, posterior.salida());
    }

    private TrenElegido tramoDeViaje(String viaje, String linea, String desde, String hasta,
                                     LocalDateTime inicioDia, LocalDateTime saleNoAntes, LocalDateTime llegaNoDespues) {
        Viaje v = red.getViaje(viaje);
        Linea l = (v == null) ? null : red.getLinea(v.getRouteId());
        if (l == null || inicioDia == null || !l.getShortName().equals(linea)) return null;
        for (ParadaHorario ph : red.getRutaDeViaje(viaje)) {
            if (!ph.getStopId().equals(desde)) continue;
            ParadaHorario bajada = paradaPosterior(viaje, ph.getStopSequence(), hasta);
            if (bajada == null) continue;
            LocalDateTime sal = salidaReal(viaje, ph, inicioDia);
            LocalDateTime lleg = llegadaReal(viaje, bajada, inicioDia);
            if (saleNoAntes != null && sal.isBefore(saleNoAntes)) continue;
            if (llegaNoDespues != null && lleg.isAfter(llegaNoDespues)) continue;
            return new TrenElegido(sal, lleg, l, viaje, inicioDia);
        }
        return null;
    }

    private static Linea lineaComercial(Linea a, Linea b) {
        if (a.getShortName().equals("C2") && b.getShortName().startsWith("C8")) return b;
        return a;
    }

    private String lineaDe(Paso p) {
        return recorridos.get(p.recorrido()).linea.getShortName();
    }

    private static boolean hayTrenAntes(List<Paso> pasos, int i) {
        for (int j = 0; j < i; j++) if (pasos.get(j).recorrido() >= 0) return true;
        return false;
    }

    private TrenElegido ultimoTren(String linea, String desde, String hasta, LocalDateTime noAntes,
                                   LocalDateTime limite, TrenElegido trenSiguiente, String paradaTransbordo) {
        List<ParadaHorario> horarios = horariosPorEstacionYLinea
                .getOrDefault(desde, Map.of()).getOrDefault(linea, List.of());
        TrenElegido mejor = null;
        for (LocalDate dia = noAntes.toLocalDate().minusDays(1); !dia.isAfter(limite.toLocalDate()); dia = dia.plusDays(1)) {
            LocalDateTime inicioDia = dia.atStartOfDay();
            boolean tiempoReal = red.hayRetrasosTiempoReal(dia);
            long desdeSeg = Duration.between(inicioDia, noAntes).getSeconds();
            long hastaSeg = Duration.between(inicioDia, limite).getSeconds();
            int inicio = tiempoReal ? horarios.size() - 1 : primeraLlegadaDesde(horarios, hastaSeg + 1) - 1;
            for (int i = inicio; i >= 0; i--) {
                ParadaHorario ph = horarios.get(i);
                if (!tiempoReal && ph.getArrivalTime() < desdeSeg - MARGEN_PARADA_SEG) break;
                if (!tiempoReal && mejor != null
                        && inicioDia.plusSeconds(ph.getArrivalTime() + MARGEN_PARADA_SEG).isBefore(mejor.salida())) break;
                if (!tiempoReal && (ph.getDepartureTime() < desdeSeg || ph.getDepartureTime() > hastaSeg)) continue;

                Viaje v = red.getViaje(ph.getTripId());
                if (v == null) continue;
                Linea l = red.getLinea(v.getRouteId());
                if (l == null || !l.getShortName().equals(linea)) continue;
                if (!red.isServicioActivo(v.getServiceId(), dia)) continue;
                ParadaHorario bajada = paradaPosterior(v.getId(), ph.getStopSequence(), hasta);
                if (bajada == null || (!tiempoReal && bajada.getArrivalTime() > hastaSeg)) continue;

                LocalDateTime sal = salidaReal(v.getId(), ph, inicioDia);
                LocalDateTime lleg = llegadaReal(v.getId(), bajada, inicioDia);
                if (tiempoReal && (sal.isBefore(noAntes) || sal.isAfter(limite) || lleg.isAfter(limite))) continue;
                if (trenSiguiente != null) {
                    int minimo = tiempoMinimoTransbordo(
                            new TrenElegido(sal, lleg, l, v.getId(), inicioDia), trenSiguiente, paradaTransbordo);
                    if (minimo < 0 || lleg.plusSeconds(minimo).isAfter(trenSiguiente.salida())) continue;
                }
                if (mejor == null || sal.isAfter(mejor.salida())
                        || (sal.equals(mejor.salida()) && lleg.isBefore(mejor.llegada()))) {
                    mejor = new TrenElegido(sal, lleg, l, v.getId(), inicioDia);
                }
            }
        }
        return mejor;
    }

    private TrenElegido siguienteTren(String linea, String desde, String hasta, LocalDateTime listo,
                                      TrenElegido trenAnterior, String paradaTransbordo) {
        List<ParadaHorario> horarios = horariosPorEstacionYLinea
                .getOrDefault(desde, Map.of()).getOrDefault(linea, List.of());
        TrenElegido mejor = null;
        for (int desfase = -1; desfase <= 1; desfase++) {
            LocalDate diaServicio = listo.toLocalDate().plusDays(desfase);
            LocalDateTime inicioDia = diaServicio.atStartOfDay();
            boolean tiempoReal = red.hayRetrasosTiempoReal(diaServicio);
            long umbral = Duration.between(inicioDia, listo).getSeconds();

            int inicio = tiempoReal ? 0 : primeraLlegadaDesde(horarios, umbral - MARGEN_PARADA_SEG);
            for (int i = inicio; i < horarios.size(); i++) {
                ParadaHorario ph = horarios.get(i);
                if (!tiempoReal && mejor != null
                        && !inicioDia.plusSeconds(ph.getArrivalTime()).isBefore(mejor.llegada())) break;
                if (!tiempoReal && ph.getDepartureTime() < umbral) continue;

                Viaje v = red.getViaje(ph.getTripId());
                if (v == null) continue;
                Linea l = red.getLinea(v.getRouteId());
                if (l == null || !l.getShortName().equals(linea)) continue;
                if (!red.isServicioActivo(v.getServiceId(), diaServicio)) continue;
                ParadaHorario bajada = paradaPosterior(v.getId(), ph.getStopSequence(), hasta);
                if (bajada == null) continue;

                LocalDateTime salida = salidaReal(v.getId(), ph, inicioDia);
                LocalDateTime llegada = llegadaReal(v.getId(), bajada, inicioDia);
                if (tiempoReal && salida.isBefore(listo)) continue;
                if (trenAnterior != null) {
                    TrenElegido candidato = new TrenElegido(salida, llegada, l, v.getId(), inicioDia);
                    int minimo = tiempoMinimoTransbordo(trenAnterior, candidato, paradaTransbordo);
                    if (minimo < 0 || salida.isBefore(trenAnterior.llegada().plusSeconds(minimo))) continue;
                }
                if (mejor == null || llegada.isBefore(mejor.llegada())) {
                    mejor = new TrenElegido(salida, llegada, l, v.getId(), inicioDia);
                }
            }
        }
        return mejor;
    }

    private LocalDateTime salidaReal(String viaje, ParadaHorario parada, LocalDateTime inicioDia) {
        int retraso = red.getRetrasoSalidaEnParada(viaje, parada.getStopId(), inicioDia.toLocalDate());
        return inicioDia.plusSeconds(parada.getDepartureTime() + retraso);
    }

    private LocalDateTime llegadaReal(String viaje, ParadaHorario parada, LocalDateTime inicioDia) {
        int retraso = red.getRetrasoLlegadaEnParada(viaje, parada.getStopId(), inicioDia.toLocalDate());
        return inicioDia.plusSeconds(parada.getArrivalTime() + retraso);
    }

    private static int primeraLlegadaDesde(List<ParadaHorario> horarios, long segundos) {
        int lo = 0, hi = horarios.size();
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (horarios.get(mid).getArrivalTime() < segundos) lo = mid + 1;
            else hi = mid;
        }
        return lo;
    }

    private ParadaHorario paradaPosterior(String tripId, int secuencia, String estacion) {
        for (ParadaHorario ph : red.getRutaDeViaje(tripId)) {
            if (ph.getStopSequence() > secuencia && ph.getStopId().equals(estacion)) return ph;
        }
        return null;
    }

    private int tiempoMinimoTransbordo(TrenElegido anterior, TrenElegido siguiente, String parada) {
        if (anterior == null || siguiente == null) return 0;
        Viaje viajeAnterior = red.getViaje(anterior.viaje());
        Viaje viajeSiguiente = red.getViaje(siguiente.viaje());
        if (viajeAnterior == null || viajeSiguiente == null) return tiempoTransbordoPredeterminadoSegundos;

        Transbordo regla = red.getReglaTransbordo(parada, parada,
                viajeAnterior.getId(), viajeSiguiente.getId(),
                viajeAnterior.getRouteId(), viajeSiguiente.getRouteId());
        if (regla != null && regla.getTransferType() == 3) return -1;
        if ((regla != null && regla.getTransferType() == 4)
                || (mismoTren(anterior, siguiente, parada) && (regla == null || regla.getTransferType() != 5))) return 0;
        if (regla != null && regla.getMinTransferTime() > 0) return regla.getMinTransferTime();
        return tiempoTransbordoPredeterminadoSegundos;
    }

    private int tiempoEstimadoTransbordo(Recorrido anterior, Recorrido siguiente, String parada) {
        Transbordo regla = red.getReglaTransbordo(parada, parada, null, null,
                anterior.linea.getId(), siguiente.linea.getId());
        if (regla != null && regla.getTransferType() == 3) return -1;
        if (regla != null && regla.getTransferType() == 4) return 0;
        if (regla != null && regla.getMinTransferTime() > 0) return regla.getMinTransferTime();
        return tiempoTransbordoPredeterminadoSegundos;
    }

    private Map<String, Integer> calcularTrenesHasta(String destino, boolean[] activo) {
        Map<String, Integer> dist = new HashMap<>();
        dist.put(destino, 0);
        for (int k = 1; k <= MAX_TRENES; k++) {
            Map<String, Integer> nuevas = new HashMap<>();
            for (int ri = 0; ri < recorridos.size(); ri++) {
                if (!activo[ri]) continue;
                Recorrido r = recorridos.get(ri);
                boolean llegaAMarcada = false;
                for (int j = r.estaciones.length - 1; j >= 0; j--) {
                    String e = r.estaciones[j];
                    Integer d = dist.get(e);
                    if (llegaAMarcada && d == null) nuevas.put(e, k);
                    if (d != null && d <= k - 1) llegaAMarcada = true;
                }
            }
            for (Estacion e : red.getAllEstaciones()) {
                if (dist.containsKey(e.getId())) continue;
                for (Transbordo t : red.getTransbordosDesde(e.getId())) {
                    if (t.getTransferType() < 0 || t.getTransferType() > 2) continue;
                    Integer d = dist.get(t.getToStopId());
                    if (d != null && d <= k - 1) nuevas.put(e.getId(), k);
                }
            }
            if (nuevas.isEmpty()) break;
            dist.putAll(nuevas);
        }
        return dist;
    }

    private synchronized void construirRecorridos() {
        if (recorridos != null) return;
        Map<String, Recorrido> porClave = new LinkedHashMap<>();
        for (Viaje v : red.getAllViajes()) {
            Linea linea = red.getLinea(v.getRouteId());
            List<ParadaHorario> paradas = new ArrayList<>(red.getRutaDeViaje(v.getId()));
            if (linea == null || paradas.size() < 2) continue;
            paradas.sort(Comparator.comparingInt(ParadaHorario::getStopSequence));

            String[] estaciones = new String[paradas.size()];
            for (int i = 0; i < estaciones.length; i++) estaciones[i] = paradas.get(i).getStopId();
            String clave = linea.getShortName() + "|" + String.join(",", estaciones);
            for (ParadaHorario ph : paradas) {
                horariosPorEstacionYLinea.computeIfAbsent(ph.getStopId(), k -> new HashMap<>())
                        .computeIfAbsent(linea.getShortName(), k -> new ArrayList<>()).add(ph);
            }
            Recorrido existente = porClave.get(clave);
            if (existente != null) {
                existente.servicios.add(v.getServiceId());
                continue;
            }

            int inicio = paradas.get(0).getDepartureTime();
            int[] llegada = new int[estaciones.length];
            int[] salida = new int[estaciones.length];
            for (int i = 0; i < estaciones.length; i++) {
                llegada[i] = (paradas.get(i).getArrivalTime() - inicio) / 60;
                salida[i] = (paradas.get(i).getDepartureTime() - inicio) / 60;
            }
            Recorrido nuevo = new Recorrido(linea, estaciones, llegada, salida);
            nuevo.servicios.add(v.getServiceId());
            porClave.put(clave, nuevo);
        }

        recorridos = new ArrayList<>(porClave.values());

        Map<String, Integer> salidaDeViaje = new HashMap<>();
        for (Viaje v : red.getAllViajes()) {
            if (v.getBlockId() == null) continue;
            int primera = Integer.MAX_VALUE;
            for (ParadaHorario ph : red.getRutaDeViaje(v.getId())) primera = Math.min(primera, ph.getDepartureTime());
            if (primera == Integer.MAX_VALUE) continue;
            salidaDeViaje.put(v.getId(), primera);
            viajesPorBloque.computeIfAbsent(v.getBlockId(), k -> new ArrayList<>()).add(v.getId());
        }
        for (List<String> bloque : viajesPorBloque.values()) bloque.sort(Comparator.comparingInt(salidaDeViaje::get));
        for (Map<String, List<ParadaHorario>> porLinea : horariosPorEstacionYLinea.values()) {
            for (List<ParadaHorario> lista : porLinea.values()) lista.sort(Comparator.comparingInt(ParadaHorario::getArrivalTime));
        }

        recorridosPorEstacion = new HashMap<>();
        for (int r = 0; r < recorridos.size(); r++) {
            String[] est = recorridos.get(r).estaciones;
            for (int i = 0; i < est.length - 1; i++) {
                recorridosPorEstacion.computeIfAbsent(est[i], k -> new ArrayList<>()).add(new int[]{r, i});
            }
        }
    }

    private static List<String> estacionesEntre(Recorrido r, String desde, String hasta) {
        int i = -1;
        for (int k = 0; k < r.estaciones.length; k++) {
            if (i < 0 && r.estaciones[k].equals(desde)) i = k;
            if (i >= 0 && r.estaciones[k].equals(hasta)) return Arrays.asList(r.estaciones).subList(i, k + 1);
        }
        return List.of(desde, hasta);
    }
}
