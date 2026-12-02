package modelo;

public class Transbordo {
    private String fromStopId;
    private String toStopId;
    private String fromRouteId;
    private String toRouteId;
    private String fromTripId;
    private String toTripId;
    private int transferType;
    private int minTransferTime;

    public Transbordo(String fromStopId, String toStopId, int transferType, int minTransferTime) {
        this(fromStopId, toStopId, null, null, null, null, transferType, minTransferTime);
    }

    public Transbordo(String fromStopId, String toStopId, String fromRouteId, String toRouteId,
                      String fromTripId, String toTripId, int transferType, int minTransferTime) {
        this.fromStopId = fromStopId;
        this.toStopId = toStopId;
        this.fromRouteId = fromRouteId;
        this.toRouteId = toRouteId;
        this.fromTripId = fromTripId;
        this.toTripId = toTripId;
        this.transferType = transferType;
        this.minTransferTime = minTransferTime;
    }

    public String getFromStopId() { return fromStopId; }
    public String getToStopId() { return toStopId; }
    public String getFromRouteId() { return fromRouteId; }
    public String getToRouteId() { return toRouteId; }
    public String getFromTripId() { return fromTripId; }
    public String getToTripId() { return toTripId; }
    public int getTransferType() { return transferType; }
    public int getMinTransferTime() { return minTransferTime; }

    /** Prioridad GTFS: reglas más específicas (viaje/ruta) prevalecen sobre reglas generales. */
    public int getSpecificity() {
        boolean fromTrip = hasValue(fromTripId);
        boolean toTrip = hasValue(toTripId);
        boolean fromRoute = hasValue(fromRouteId);
        boolean toRoute = hasValue(toRouteId);
        if (fromTrip && toTrip) return 6;
        if ((fromTrip && toRoute) || (fromRoute && toTrip)) return 5;
        if (fromTrip || toTrip) return 4;
        if (fromRoute && toRoute) return 3;
        if (fromRoute || toRoute) return 2;
        return 1;
    }

    public boolean aplicaA(String fromTrip, String toTrip, String fromRoute, String toRoute) {
        return (!hasValue(fromTripId) || fromTripId.equals(fromTrip))
                && (!hasValue(toTripId) || toTripId.equals(toTrip))
                && (!hasValue(fromRouteId) || fromRouteId.equals(fromRoute))
                && (!hasValue(toRouteId) || toRouteId.equals(toRoute));
    }

    private static boolean hasValue(String value) {
        return value != null && !value.isBlank();
    }
}
