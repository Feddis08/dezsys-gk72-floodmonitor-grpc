package com.example.floodmonitor.grpc;

import com.example.floodmonitor.grpc.proto.Measurement;
import com.example.floodmonitor.grpc.proto.StationStatus;
import com.example.floodmonitor.grpc.proto.WarningLevel;
import com.example.floodmonitor.model.Location;
import io.grpc.StatusRuntimeException;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class GrpcMapperTest {
    @Test
    void preservesTimestampIncludingNanoseconds() {
        Instant instant = Instant.parse("2026-05-01T12:00:00.123456789Z");
        Measurement mapped = GrpcMapper.toProto(new com.example.floodmonitor.model.Measurement(
            "ST-001", instant, 350.5, 771.1, 2.5, 14.2, 95.0,
            com.example.floodmonitor.model.StationStatus.ONLINE,
            com.example.floodmonitor.model.WarningLevel.WARNING));
        assertEquals(instant.getEpochSecond(), mapped.getTimestamp().getSeconds());
        assertEquals(instant.getNano(), mapped.getTimestamp().getNanos());
        assertEquals(instant, GrpcMapper.fromProto(mapped.getTimestamp(), "timestamp"));
    }

    @Test
    void preservesAllEnumsInBothDirections() {
        for (com.example.floodmonitor.model.WarningLevel level :
                com.example.floodmonitor.model.WarningLevel.values()) {
            WarningLevel proto = GrpcMapper.toProto(level);
            assertEquals(level, GrpcMapper.toDomain(proto));
        }
        assertEquals(WarningLevel.WARNING_LEVEL_NORMAL, GrpcMapper.toProto(com.example.floodmonitor.model.WarningLevel.NORMAL));
        assertEquals(WarningLevel.WARNING_LEVEL_WARNING, GrpcMapper.toProto(com.example.floodmonitor.model.WarningLevel.WARNING));
        assertEquals(WarningLevel.WARNING_LEVEL_CRITICAL, GrpcMapper.toProto(com.example.floodmonitor.model.WarningLevel.CRITICAL));
        assertEquals(WarningLevel.WARNING_LEVEL_UNKNOWN, GrpcMapper.toProto(com.example.floodmonitor.model.WarningLevel.UNKNOWN));

        for (com.example.floodmonitor.model.StationStatus status :
                com.example.floodmonitor.model.StationStatus.values()) {
            StationStatus proto = GrpcMapper.toProto(status);
            assertEquals(status, GrpcMapper.toDomain(proto));
        }
        assertEquals(StationStatus.STATION_STATUS_ONLINE,
            GrpcMapper.toProto(com.example.floodmonitor.model.StationStatus.ONLINE));
        assertEquals(StationStatus.STATION_STATUS_MAINTENANCE,
            GrpcMapper.toProto(com.example.floodmonitor.model.StationStatus.MAINTENANCE));
        assertEquals(StationStatus.STATION_STATUS_OFFLINE,
            GrpcMapper.toProto(com.example.floodmonitor.model.StationStatus.OFFLINE));
    }

    @Test
    void mapsStationAndLocationFields() {
        com.example.floodmonitor.grpc.proto.Station station = GrpcMapper.toProto(
            new com.example.floodmonitor.model.Station(
            "ST-001", "Wien", "Donau", new Location(48.228, 16.413), 250, 350, 450, true));
        assertEquals("ST-001", station.getId());
        assertEquals("Wien", station.getName());
        assertEquals("Donau", station.getRiver());
        assertEquals(48.228, station.getLocation().getLatitude());
        assertEquals(16.413, station.getLocation().getLongitude());
        assertEquals(250, station.getNormalWaterLevel());
        assertEquals(350, station.getWarningWaterLevel());
        assertEquals(450, station.getCriticalWaterLevel());
        assertEquals(true, station.getIsActive());
    }

    @Test
    void omittedWarningFilterIsNullAndExplicitUnspecifiedIsRejected() {
        assertNull(GrpcMapper.warningFilter(false, WarningLevel.WARNING_LEVEL_UNSPECIFIED));
        assertEquals(com.example.floodmonitor.model.WarningLevel.NORMAL,
            GrpcMapper.warningFilter(true, WarningLevel.WARNING_LEVEL_NORMAL));
        assertEquals(com.example.floodmonitor.model.WarningLevel.UNKNOWN,
            GrpcMapper.warningFilter(true, WarningLevel.WARNING_LEVEL_UNKNOWN));

        GrpcServiceException unspecified = assertThrows(GrpcServiceException.class,
            () -> GrpcMapper.warningFilter(true, WarningLevel.WARNING_LEVEL_UNSPECIFIED));
        assertEquals(io.grpc.Status.Code.INVALID_ARGUMENT, unspecified.getStatus().getCode());
    }

    @Test
    void invalidTimestampIsRejected() {
        com.google.protobuf.Timestamp invalid = com.google.protobuf.Timestamp.newBuilder()
            .setSeconds(0).setNanos(1_000_000_000).build();
        GrpcServiceException failure = assertThrows(GrpcServiceException.class,
            () -> GrpcMapper.fromProto(invalid, "from"));
        assertEquals(io.grpc.Status.Code.INVALID_ARGUMENT, failure.getStatus().getCode());
    }
}
