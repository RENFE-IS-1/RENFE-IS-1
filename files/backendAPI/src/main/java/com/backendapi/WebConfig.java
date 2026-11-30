package com.backendapi;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class WebConfig implements WebMvcConfigurer {

    private final ActualizadorHorarios actualizadorHorarios;

    public WebConfig(ActualizadorHorarios actualizadorHorarios) {
        this.actualizadorHorarios = actualizadorHorarios;
    }

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        registry.addMapping("/**").allowedOrigins("*")
                // Para que la web pueda leer el aviso de horarios caducados también desde otro origen
                .exposedHeaders(AvisoHorariosInterceptor.CABECERA_ESTADO, AvisoHorariosInterceptor.CABECERA_VALIDOS_HASTA);
    }

    /** US-033: las rutas y las llegadas dicen en sus cabeceras si los horarios están caducados. */
    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new AvisoHorariosInterceptor(actualizadorHorarios))
                .addPathPatterns("/api/rutas", "/api/estaciones/*/llegadas");
    }
}
