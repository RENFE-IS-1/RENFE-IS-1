package modelo;

public enum TipoTituloTransporte {
    BILLETE_SENCILLO("Billete Sencillo", "Tarjeta Renfe & Tú"),
    IDA_REGRESO("Billete Ida y Regreso", "Tarjeta Renfe & Tú"),
    ABONO_TRANSPORTES("Abono Transportes", "Tarjeta Transporte Público (CRTM)"),
    BONOTREN("Bonotren (10 viajes)", "Tarjeta Renfe & Tú");

    private final String nombre;
    private final String tarjetaSoporte;

    TipoTituloTransporte(String nombre, String tarjetaSoporte) {
        this.nombre = nombre;
        this.tarjetaSoporte = tarjetaSoporte;
    }

    public String getNombre() {
        return nombre;
    }

    public String getTarjetaSoporte() {
        return tarjetaSoporte;
    }

    public static TipoTituloTransporte desdeTexto(String texto) {
        if (texto == null || texto.isBlank()) {
            return BILLETE_SENCILLO;
        }
        try {
            return TipoTituloTransporte.valueOf(texto.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            return BILLETE_SENCILLO;
        }
    }
}