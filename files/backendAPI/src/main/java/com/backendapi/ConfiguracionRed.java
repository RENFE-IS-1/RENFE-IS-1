package com.backendapi;

import consultas.BuscadorEstaciones;
import consultas.ConsultaLlegadas;
import loader.AlmacenGTFS;
import loader.DescargadorGTFS;
import modelo.Estacion;
import repositorio.RedTransporte;
import servicio.ServicioBuscadorRutas;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Crea los objetos del programa una sola vez, al arrancar el servidor, y Spring se los pasa
 * a los controladores que los necesiten.
 */
@Configuration
public class ConfiguracionRed {

    /**
     * US-033: dónde están los horarios en disco. renfe.datos es la copia del repositorio y
     * renfe.gtfs.directorio la carpeta donde la app guarda los que descarga de Renfe.
     */
    @Bean
    public AlmacenGTFS almacenGTFS(@Value("${renfe.datos}") String directorio,
                                   @Value("${renfe.gtfs.directorio:data/gtfs_descargado}") String descargas) {
        return new AlmacenGTFS(directorio, descargas);
    }

    /** Descarga el ZIP de Renfe con un tiempo de espera y unos tamaños máximos (US-033). */
    @Bean
    public DescargadorGTFS descargadorGTFS(@Value("${renfe.gtfs.timeout-ms:60000}") long timeoutMs,
                                           @Value("${renfe.gtfs.max-mb-zip:100}") long maxMbZip,
                                           @Value("${renfe.gtfs.max-mb-descomprimido:1024}") long maxMbDescomprimido) {
        return new DescargadorGTFS(timeoutMs, maxMbZip * 1024 * 1024, maxMbDescomprimido * 1024 * 1024);
    }

    /**
     * Horarios con los que arranca la app: la última copia descargada o, si no hay, la del
     * repositorio. Si no hay ninguna, la app arranca sin horarios (con un aviso) y
     * ActualizadorHorarios los descarga en cuanto puede.
     */
    @Bean
    public RedTransporte redTransporte(AlmacenGTFS almacen) {
        return almacen.cargarAlArrancar();
    }

    @Bean
    public BuscadorEstaciones buscadorEstaciones(RedTransporte red) {
        return new BuscadorEstaciones(red);
    }

    @Bean
    public ConsultaLlegadas consultaLlegadas(RedTransporte red) {
        return new ConsultaLlegadas(red);
    }

    @Bean
    public ServicioBuscadorRutas buscadorRutas(
            RedTransporte red,
            @Value("${rutas.transbordo-minimo-segundos:120}") int transbordoMinimoSegundos) {
        ServicioBuscadorRutas buscador = new ServicioBuscadorRutas(red, transbordoMinimoSegundos);
        // Una primera búsqueda al arrancar construye los índices del buscador. Así no se hace en la
        // primera petición y, después, varias peticiones a la vez solo leen esos índices.
        List<Estacion> estaciones = red.getAllEstaciones();
        if (estaciones.size() >= 2) {
            buscador.buscarRutas(estaciones.get(0), estaciones.get(1), LocalDateTime.now());
        }
        return buscador;
    }
}
