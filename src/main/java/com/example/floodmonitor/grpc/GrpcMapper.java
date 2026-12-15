package com.example.floodmonitor.grpc;

import com.example.floodmonitor.grpc.proto.ListAlertsResponse;
import com.example.floodmonitor.grpc.proto.ListMeasurementsResponse;
import com.example.floodmonitor.grpc.proto.ListStationsResponse;
import com.example.floodmonitor.grpc.proto.Location;
import com.example.floodmonitor.grpc.proto.Measurement;
import com.example.floodmonitor.grpc.proto.Station;
import com.example.floodmonitor.grpc.proto.StationStatus;
import com.example.floodmonitor.grpc.proto.WarningLevel;
import com.google.protobuf.Timestamp;
import com.google.protobuf.util.Timestamps;

import java.time.Instant;

/** Converts between domain records and generated Protocol Buffer messages. */
public final class GrpcMapper {
    private GrpcMapper() { }

    public static Location toProto(com.example.floodmonitor.model.Location location) {
        return Location.newBuilder()
            .setLatitude(location.latitude())
            .setLongitude(location.longitude())
            .build();
    }

    public static Station toProto(com.example.floodmonitor.model.Station station) {
        return Station.newBuilder()
            .setId(station.id())
            .setName(station.name())
            .setRiver(station.river())
            .setLocation(toProto(station.location()))
            .setNormalWaterLevel(station.normalWaterLevel())
            .setWarningWaterLevel(station.warningWaterLevel())
            .setCriticalWaterLevel(station.criticalWaterLevel())
            .setIsActive(station.isActive())
            .build();
    }

    public static Measurement toProto(com.example.floodmonitor.model.Measurement measurement) {
        return Measurement.newBuilder()
            .setStationId(measurement.stationId())
            .setTimestamp(toProto(measurement.timestamp()))
            .setWaterLevel(measurement.waterLevel())
            .setFlowRate(measurement.flowRate())
            .setRainfall(measurement.rainfall())
            .setTemperature(measurement.temperature())
            .setBatteryLevel(measurement.batteryLevel())
            .setStatus(toProto(measurement.status()))
            .setWarningLevel(toProto(measurement.warningLevel()))
            .build();
    }

    public static Timestamp toProto(Instant instant) {
        return Timestamp.newBuilder()
            .setSeconds(instant.getEpochSecond())
            .setNanos(instant.getNano())
            .build();
    }

    public static Instant fromProto(Timestamp timestamp, String field) {
        if (timestamp == null || !Timestamps.isValid(timestamp)) {
            throw GrpcServiceException.invalidArgument(field + " is not a valid timestamp");
        }
        return Instant.ofEpochSecond(timestamp.getSeconds(), timestamp.getNanos());
    }

    public static WarningLevel toProto(com.example.floodmonitor.model.WarningLevel level) {
        if (level == null) {
            throw new IllegalArgumentException("WarningLevel must not be null");
        }
        return switch (level) {
            case NORMAL -> WarningLevel.WARNING_LEVEL_NORMAL;
            case WARNING -> WarningLevel.WARNING_LEVEL_WARNING;
            case CRITICAL -> WarningLevel.WARNING_LEVEL_CRITICAL;
            case UNKNOWN -> WarningLevel.WARNING_LEVEL_UNKNOWN;
        };
    }

    public static com.example.floodmonitor.model.WarningLevel toDomain(WarningLevel level) {
        if (level == null) {
            throw new IllegalArgumentException("WarningLevel must not be null");
        }
        return switch (level.getNumber()) {
            case 1 -> com.example.floodmonitor.model.WarningLevel.NORMAL;
            case 2 -> com.example.floodmonitor.model.WarningLevel.WARNING;
            case 3 -> com.example.floodmonitor.model.WarningLevel.CRITICAL;
            case 4 -> com.example.floodmonitor.model.WarningLevel.UNKNOWN;
            default -> throw new IllegalArgumentException("Unsupported WarningLevel: " + level);
        };
    }

    public static StationStatus toProto(com.example.floodmonitor.model.StationStatus status) {
        if (status == null) {
            throw new IllegalArgumentException("StationStatus must not be null");
        }
        return switch (status) {
            case ONLINE -> StationStatus.STATION_STATUS_ONLINE;
            case MAINTENANCE -> StationStatus.STATION_STATUS_MAINTENANCE;
            case OFFLINE -> StationStatus.STATION_STATUS_OFFLINE;
        };
    }

    public static com.example.floodmonitor.model.StationStatus toDomain(StationStatus status) {
        if (status == null) {
            throw new IllegalArgumentException("StationStatus must not be null");
        }
        return switch (status.getNumber()) {
            case 1 -> com.example.floodmonitor.model.StationStatus.ONLINE;
            case 2 -> com.example.floodmonitor.model.StationStatus.MAINTENANCE;
            case 3 -> com.example.floodmonitor.model.StationStatus.OFFLINE;
            default -> throw new IllegalArgumentException("Unsupported StationStatus: " + status);
        };
    }

    /**
     * Parses an optional warning-level filter. Omitted means "no filter"; an explicitly
     * supplied WARNING_LEVEL_UNSPECIFIED or UNRECOGNIZED value is an invalid filter.
     */
    public static com.example.floodmonitor.model.WarningLevel warningFilter(boolean hasValue, WarningLevel value) {
        if (!hasValue) {
            return null;
        }
        try {
            return toDomain(value);
        } catch (IllegalArgumentException invalid) {
            throw GrpcServiceException.invalidArgument(
                "warningLevel must be NORMAL, WARNING, CRITICAL or UNKNOWN");
        }
    }

    public static ListStationsResponse stationsResponse(
            Iterable<com.example.floodmonitor.model.Station> stations) {
        ListStationsResponse.Builder builder = ListStationsResponse.newBuilder();
        for (com.example.floodmonitor.model.Station station : stations) {
            builder.addStations(toProto(station));
        }
        return builder.build();
    }

    public static ListMeasurementsResponse measurementsResponse(
            Iterable<com.example.floodmonitor.model.Measurement> measurements) {
        ListMeasurementsResponse.Builder builder = ListMeasurementsResponse.newBuilder();
        for (com.example.floodmonitor.model.Measurement measurement : measurements) {
            builder.addMeasurements(toProto(measurement));
        }
        return builder.build();
    }

    public static ListAlertsResponse alertsResponse(
            Iterable<com.example.floodmonitor.model.Measurement> alerts) {
        ListAlertsResponse.Builder builder = ListAlertsResponse.newBuilder();
        for (com.example.floodmonitor.model.Measurement alert : alerts) {
            builder.addAlerts(toProto(alert));
        }
        return builder.build();
    }
}
