package modelo;

import java.util.List;
import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonProperty;

public class GtfsRtJsonDto {
    private Header header;
    private List<Entity> entity;

    public Header getHeader() { return header; }
    public void setHeader(Header header) { this.header = header; }
    public List<Entity> getEntity() { return entity; }
    public void setEntity(List<Entity> entity) { this.entity = entity; }

    /** Cabecera del feed: momento (segundos desde 1970) en que Renfe generó los datos (TT-003.6). */
    public static class Header {
        private Long timestamp;

        public Long getTimestamp() { return timestamp; }
        public void setTimestamp(Long timestamp) { this.timestamp = timestamp; }
    }

    public static class Entity {
        private String id;
        @JsonProperty("trip_update") @JsonAlias("tripUpdate")
        private TripUpdate tripUpdate;
        private VehiclePosition vehicle;
        private Alert alert;

        public String getId() { return id; }
        public void setId(String id) { this.id = id; }
        public TripUpdate getTripUpdate() { return tripUpdate; }
        public void setTripUpdate(TripUpdate tripUpdate) { this.tripUpdate = tripUpdate; }
        public VehiclePosition getVehicle() { return vehicle; }
        public void setVehicle(VehiclePosition vehicle) { this.vehicle = vehicle; }
        public Alert getAlert() { return alert; }
        public void setAlert(Alert alert) { this.alert = alert; }
    }

    public static class TripUpdate {
        private Trip trip;
        @JsonProperty("stop_time_update") @JsonAlias("stopTimeUpdate")
        private List<StopTimeUpdate> stopTimeUpdate;
        /** Retraso del viaje entero (campo opcional de GTFS-RT, por si no vienen paradas). */
        private Integer delay;

        public Integer getDelay() { return delay; }
        public void setDelay(Integer delay) { this.delay = delay; }

        public Trip getTrip() { return trip; }
        public void setTrip(Trip trip) { this.trip = trip; }
        public List<StopTimeUpdate> getStopTimeUpdate() { return stopTimeUpdate; }
        public void setStopTimeUpdate(List<StopTimeUpdate> stopTimeUpdate) { this.stopTimeUpdate = stopTimeUpdate; }
    }

    public static class VehiclePosition {
        private Trip trip;
        private Position position;
        /** Momento (segundos desde 1970) en que se tomó esta posición (TT-003.6). */
        private Long timestamp;

        public Long getTimestamp() { return timestamp; }
        public void setTimestamp(Long timestamp) { this.timestamp = timestamp; }

        public Trip getTrip() { return trip; }
        public void setTrip(Trip trip) { this.trip = trip; }
        public Position getPosition() { return position; }
        public void setPosition(Position position) { this.position = position; }
    }

    public static class Alert {
        @JsonProperty("header_text") @JsonAlias("headerText")
        private TranslatedString headerText;
        @JsonProperty("description_text") @JsonAlias("descriptionText")
        private TranslatedString descriptionText;
        /** Rutas o estaciones afectadas por el aviso (US-017: para saber a qué líneas afecta). */
        @JsonProperty("informed_entity") @JsonAlias("informedEntity")
        private List<EntitySelector> informedEntity;
        /** Periodos en los que el aviso está vigente (US-017: para guardar su hora de inicio). */
        @JsonProperty("active_period") @JsonAlias("activePeriod")
        private List<TimeRange> activePeriod;

        public TranslatedString getHeaderText() { return headerText; }
        public void setHeaderText(TranslatedString headerText) { this.headerText = headerText; }
        public TranslatedString getDescriptionText() { return descriptionText; }
        public void setDescriptionText(TranslatedString descriptionText) { this.descriptionText = descriptionText; }
        public List<EntitySelector> getInformedEntity() { return informedEntity; }
        public void setInformedEntity(List<EntitySelector> informedEntity) { this.informedEntity = informedEntity; }
        public List<TimeRange> getActivePeriod() { return activePeriod; }
        public void setActivePeriod(List<TimeRange> activePeriod) { this.activePeriod = activePeriod; }
    }

    /** Elemento afectado por un aviso: una ruta (route_id) o una estación (stop_id). */
    public static class EntitySelector {
        @JsonProperty("route_id") @JsonAlias("routeId")
        private String routeId;
        @JsonProperty("stop_id") @JsonAlias("stopId")
        private String stopId;

        public String getRouteId() { return routeId; }
        public void setRouteId(String routeId) { this.routeId = routeId; }
        public String getStopId() { return stopId; }
        public void setStopId(String stopId) { this.stopId = stopId; }
    }

    /** Periodo de vigencia de un aviso, en segundos desde 1970 (UTC). Renfe solo suele mandar start. */
    public static class TimeRange {
        private Long start;
        private Long end;

        public Long getStart() { return start; }
        public void setStart(Long start) { this.start = start; }
        public Long getEnd() { return end; }
        public void setEnd(Long end) { this.end = end; }
    }

    public static class TranslatedString {
        private List<Translation> translation;

        public List<Translation> getTranslation() { return translation; }
        public void setTranslation(List<Translation> translation) { this.translation = translation; }
    }

    public static class Translation {
        private String text;
        private String language;

        public String getText() { return text; }
        public void setText(String text) { this.text = text; }
        public String getLanguage() { return language; }
        public void setLanguage(String language) { this.language = language; }
    }

    public static class Trip {
        @JsonProperty("trip_id") @JsonAlias("tripId")
        private String tripId;
        @JsonProperty("start_date") @JsonAlias("startDate")
        private String startDate;

        public String getTripId() { return tripId; }
        public void setTripId(String tripId) { this.tripId = tripId; }
        public String getStartDate() { return startDate; }
        public void setStartDate(String startDate) { this.startDate = startDate; }
    }

    public static class StopTimeUpdate {
        @JsonProperty("stop_sequence") @JsonAlias("stopSequence")
        private Integer stopSequence;
        @JsonProperty("stop_id") @JsonAlias("stopId")
        private String stopId;
        /** SCHEDULED (o vacío), SKIPPED o NO_DATA; según el formato también puede llegar como 0, 1 o 2. */
        @JsonProperty("schedule_relationship") @JsonAlias("scheduleRelationship")
        private String scheduleRelationship;
        private Arrival arrival;
        private Arrival departure;

        public Integer getStopSequence() { return stopSequence; }
        public void setStopSequence(Integer stopSequence) { this.stopSequence = stopSequence; }
        public String getStopId() { return stopId; }
        public void setStopId(String stopId) { this.stopId = stopId; }
        public String getScheduleRelationship() { return scheduleRelationship; }
        public void setScheduleRelationship(String scheduleRelationship) { this.scheduleRelationship = scheduleRelationship; }

        public Arrival getArrival() { return arrival; }
        public void setArrival(Arrival arrival) { this.arrival = arrival; }
        public Arrival getDeparture() { return departure; }
        public void setDeparture(Arrival departure) { this.departure = departure; }
    }

    public static class Arrival {
        /** Retraso en segundos; null si Renfe solo da la hora (time) y no el retraso. */
        private Integer delay;

        public Integer getDelay() { return delay; }
        public void setDelay(Integer delay) { this.delay = delay; }
    }

    public static class Position {
        private Double latitude;
        private Double longitude;

        public Double getLatitude() { return latitude; }
        public void setLatitude(double latitude) { this.latitude = latitude; }
        public Double getLongitude() { return longitude; }
        public void setLongitude(double longitude) { this.longitude = longitude; }
    }
}
