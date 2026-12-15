package com.example.floodmonitor.grpc;

import com.example.floodmonitor.grpc.proto.FloodMonitorServiceGrpc;
import com.example.floodmonitor.grpc.proto.GetLatestMeasurementRequest;
import com.example.floodmonitor.grpc.proto.GetStationRequest;
import com.example.floodmonitor.grpc.proto.ListAlertsRequest;
import com.example.floodmonitor.grpc.proto.ListMeasurementsRequest;
import com.example.floodmonitor.grpc.proto.ListStationsRequest;
import com.example.floodmonitor.grpc.proto.Measurement;
import com.example.floodmonitor.grpc.proto.Station;
import com.example.floodmonitor.grpc.proto.StationStatus;
import com.example.floodmonitor.grpc.proto.SubscribeMeasurementsRequest;
import com.example.floodmonitor.grpc.proto.WarningLevel;
import com.google.protobuf.Timestamp;
import io.grpc.Metadata;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.ClientCallStreamObserver;
import io.grpc.stub.ClientResponseObserver;
import io.grpc.stub.MetadataUtils;
import io.grpc.stub.StreamObserver;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static com.example.floodmonitor.grpc.GrpcTestSupport.awaitCondition;
import static com.example.floodmonitor.grpc.GrpcTestSupport.measurement;
import static com.example.floodmonitor.grpc.GrpcTestSupport.station;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FloodMonitorGrpcIntegrationTest {
    private static List<com.example.floodmonitor.model.Station> standardStations() {
        return List.of(
            station("ST-001", "Wien Reichsbrücke", "Donau", 200, 300, 400, true),
            station("ST-002", "Linz", "Donau", 100, 200, 300, true),
            station("ST-003", "Salzburg", "Salzach", 150, 250, 350, false));
    }

    private static StatusRuntimeException rpcFailure(org.junit.jupiter.api.function.Executable call) {
        return assertThrows(StatusRuntimeException.class, call);
    }

    private static void assertCode(Status.Code expected, org.junit.jupiter.api.function.Executable call) {
        StatusRuntimeException failure = rpcFailure(call);
        assertEquals(expected, failure.getStatus().getCode(), () -> "Unexpected status: " + failure.getStatus());
        String description = failure.getStatus().getDescription();
        if (description != null) {
            assertFalse(description.contains("java."), "Description must not leak internal details: " + description);
            assertFalse(description.contains("Exception"), "Description must not leak exception types: " + description);
        }
    }

    @Test
    void listStationsReturnsAllStationsAndPreservesFields() {
        try (GrpcTestSupport.Harness h = new GrpcTestSupport.Harness(standardStations(), 100, 8)) {
            var response = h.blocking.listStations(ListStationsRequest.getDefaultInstance());
            assertEquals(3, response.getStationsCount());
            Station first = response.getStations(0);
            assertEquals("ST-001", first.getId());
            assertEquals("Wien Reichsbrücke", first.getName());
            assertEquals("Donau", first.getRiver());
            assertEquals(48.0, first.getLocation().getLatitude());
            assertEquals(16.0, first.getLocation().getLongitude());
            assertEquals(200.0, first.getNormalWaterLevel());
            assertEquals(300.0, first.getWarningWaterLevel());
            assertEquals(400.0, first.getCriticalWaterLevel());
            assertTrue(first.getIsActive());
            assertFalse(response.getStations(2).getIsActive());
        }
    }

    @Test
    void getStationReturnsExistingStationAndUnknownStationIsNotFound() {
        try (GrpcTestSupport.Harness h = new GrpcTestSupport.Harness(standardStations(), 100, 8)) {
            Station station = h.blocking.getStation(
                GetStationRequest.newBuilder().setStationId("ST-002").build());
            assertEquals("Linz", station.getName());
            assertEquals(100.0, station.getNormalWaterLevel());

            assertCode(Status.Code.NOT_FOUND, () -> h.blocking.getStation(
                GetStationRequest.newBuilder().setStationId("ST-999").build()));
            assertCode(Status.Code.INVALID_ARGUMENT, () -> h.blocking.getStation(
                GetStationRequest.getDefaultInstance()));
        }
    }

    @Test
    void getLatestMeasurementPreservesTimestampStatusAndCalculatedWarning() {
        try (GrpcTestSupport.Harness h = new GrpcTestSupport.Harness(standardStations(), 100, 8)) {
            Instant timestamp = Instant.parse("2026-05-01T11:59:56.123456789Z");
            h.repository.save(measurement("ST-001", timestamp, 350,
                com.example.floodmonitor.model.StationStatus.MAINTENANCE,
                com.example.floodmonitor.model.WarningLevel.UNKNOWN));

            Measurement latest = h.blocking.getLatestMeasurement(
                GetLatestMeasurementRequest.newBuilder().setStationId("ST-001").build());
            assertEquals("ST-001", latest.getStationId());
            assertEquals(timestamp.getEpochSecond(), latest.getTimestamp().getSeconds());
            assertEquals(timestamp.getNano(), latest.getTimestamp().getNanos());
            assertEquals(350.0, latest.getWaterLevel());
            assertEquals(StationStatus.STATION_STATUS_MAINTENANCE, latest.getStatus());
            assertEquals(WarningLevel.WARNING_LEVEL_WARNING, latest.getWarningLevel());

            assertCode(Status.Code.NOT_FOUND, () -> h.blocking.getLatestMeasurement(
                GetLatestMeasurementRequest.newBuilder().setStationId("ST-999").build()));
            assertCode(Status.Code.NOT_FOUND, () -> h.blocking.getLatestMeasurement(
                GetLatestMeasurementRequest.newBuilder().setStationId("ST-002").build()));
            assertCode(Status.Code.INVALID_ARGUMENT, () -> h.blocking.getLatestMeasurement(
                GetLatestMeasurementRequest.getDefaultInstance()));
        }
    }

    @Test
    void listMeasurementsFiltersByInclusivePeriodLimitWarningAndReturnsEmptyList() {
        try (GrpcTestSupport.Harness h = new GrpcTestSupport.Harness(standardStations(), 100, 8)) {
            Instant base = GrpcTestSupport.START;
            h.seed("ST-001", base.minusSeconds(30), 250);
            h.seed("ST-001", base.minusSeconds(20), 350);
            h.seed("ST-001", base.minusSeconds(10), 450);

            var windowed = h.blocking.listMeasurements(ListMeasurementsRequest.newBuilder()
                .setStationId("ST-001")
                .setFrom(com.google.protobuf.util.Timestamps.fromMillis(base.minusSeconds(20).toEpochMilli()))
                .setTo(com.google.protobuf.util.Timestamps.fromMillis(base.minusSeconds(10).toEpochMilli()))
                .build());
            assertEquals(2, windowed.getMeasurementsCount());
            assertEquals(WarningLevel.WARNING_LEVEL_CRITICAL, windowed.getMeasurements(0).getWarningLevel());
            assertEquals(WarningLevel.WARNING_LEVEL_WARNING, windowed.getMeasurements(1).getWarningLevel());

            var newest = h.blocking.listMeasurements(ListMeasurementsRequest.newBuilder()
                .setStationId("ST-001").setLimit(1).build());
            assertEquals(1, newest.getMeasurementsCount());
            assertEquals(450.0, newest.getMeasurements(0).getWaterLevel());

            var warnings = h.blocking.listMeasurements(ListMeasurementsRequest.newBuilder()
                .setStationId("ST-001").setWarningLevel(WarningLevel.WARNING_LEVEL_WARNING).build());
            assertEquals(1, warnings.getMeasurementsCount());
            assertEquals(350.0, warnings.getMeasurements(0).getWaterLevel());

            var empty = h.blocking.listMeasurements(ListMeasurementsRequest.newBuilder()
                .setStationId("ST-001")
                .setFrom(com.google.protobuf.util.Timestamps.fromMillis(base.minusSeconds(120).toEpochMilli()))
                .setTo(com.google.protobuf.util.Timestamps.fromMillis(base.minusSeconds(100).toEpochMilli()))
                .build());
            assertEquals(0, empty.getMeasurementsCount());
        }
    }

    @Test
    void listMeasurementsAppliesDefaultLimitAndRejectsInvalidLimitsPeriodsAndIds() {
        try (GrpcTestSupport.Harness h = new GrpcTestSupport.Harness(standardStations(), 2000, 8)) {
            for (int i = 0; i < 120; i++) {
                h.seed("ST-001", GrpcTestSupport.START.minusSeconds(i), 250);
            }
            var defaultLimit = h.blocking.listMeasurements(ListMeasurementsRequest.newBuilder()
                .setStationId("ST-001").build());
            assertEquals(100, defaultLimit.getMeasurementsCount());

            var maximum = h.blocking.listMeasurements(ListMeasurementsRequest.newBuilder()
                .setStationId("ST-001").setLimit(1000).build());
            assertEquals(120, maximum.getMeasurementsCount());

            for (int invalidLimit : new int[] {0, -1, 1001}) {
                assertCode(Status.Code.INVALID_ARGUMENT, () -> h.blocking.listMeasurements(
                    ListMeasurementsRequest.newBuilder().setStationId("ST-001").setLimit(invalidLimit).build()));
            }

            assertCode(Status.Code.INVALID_ARGUMENT, () -> h.blocking.listMeasurements(
                ListMeasurementsRequest.newBuilder().setStationId("ST-001")
                    .setFrom(com.google.protobuf.util.Timestamps.fromMillis(
                        GrpcTestSupport.START.minusSeconds(10).toEpochMilli()))
                    .setTo(com.google.protobuf.util.Timestamps.fromMillis(
                        GrpcTestSupport.START.minusSeconds(20).toEpochMilli()))
                    .build()));

            Timestamp invalidNanos = Timestamp.newBuilder()
                .setSeconds(GrpcTestSupport.START.getEpochSecond()).setNanos(1_000_000_000).build();
            assertCode(Status.Code.INVALID_ARGUMENT, () -> h.blocking.listMeasurements(
                ListMeasurementsRequest.newBuilder().setStationId("ST-001").setFrom(invalidNanos).build()));

            assertCode(Status.Code.INVALID_ARGUMENT, () -> h.blocking.listMeasurements(
                ListMeasurementsRequest.getDefaultInstance()));
            assertCode(Status.Code.INVALID_ARGUMENT, () -> h.blocking.listMeasurements(
                ListMeasurementsRequest.newBuilder().setStationId("  ").build()));
            assertCode(Status.Code.NOT_FOUND, () -> h.blocking.listMeasurements(
                ListMeasurementsRequest.newBuilder().setStationId("ST-999").build()));
        }
    }

    @Test
    void listStationsDistinguishesOmittedIsActiveFromFalseAndFiltersCorrectly() {
        try (GrpcTestSupport.Harness h = new GrpcTestSupport.Harness(standardStations(), 100, 8)) {
            assertEquals(3, h.blocking.listStations(ListStationsRequest.getDefaultInstance()).getStationsCount());

            var inactive = h.blocking.listStations(ListStationsRequest.newBuilder()
                .setIsActive(false).build());
            assertEquals(1, inactive.getStationsCount());
            assertEquals("ST-003", inactive.getStations(0).getId());

            var active = h.blocking.listStations(ListStationsRequest.newBuilder()
                .setIsActive(true).build());
            assertEquals(2, active.getStationsCount());

            assertEquals(2, h.blocking.listStations(ListStationsRequest.newBuilder()
                .setRiver("donau").build()).getStationsCount());
            assertEquals(1, h.blocking.listStations(ListStationsRequest.newBuilder()
                .setRiver("Salzach").build()).getStationsCount());

            // New optional field from the documented backward-compatible contract evolution.
            var named = h.blocking.listStations(ListStationsRequest.newBuilder()
                .setNameContains("wien").build());
            assertEquals(1, named.getStationsCount());
            assertEquals("ST-001", named.getStations(0).getId());

            h.seed("ST-001", GrpcTestSupport.START.minusSeconds(1), 250);
            h.seed("ST-002", GrpcTestSupport.START.minusSeconds(1), 250);
            var normal = h.blocking.listStations(ListStationsRequest.newBuilder()
                .setWarningLevel(WarningLevel.WARNING_LEVEL_NORMAL).build());
            assertEquals(1, normal.getStationsCount());
            assertEquals("ST-001", normal.getStations(0).getId());

            var warning = h.blocking.listStations(ListStationsRequest.newBuilder()
                .setRiver("Donau").setIsActive(true)
                .setWarningLevel(WarningLevel.WARNING_LEVEL_WARNING).build());
            assertEquals(1, warning.getStationsCount());
            assertEquals("ST-002", warning.getStations(0).getId());

            var unknown = h.blocking.listStations(ListStationsRequest.newBuilder()
                .setWarningLevel(WarningLevel.WARNING_LEVEL_UNKNOWN).build());
            assertEquals(1, unknown.getStationsCount());
            assertEquals("ST-003", unknown.getStations(0).getId());

            assertCode(Status.Code.INVALID_ARGUMENT, () -> h.blocking.listStations(
                ListStationsRequest.newBuilder().setRiver("  ").build()));
            assertCode(Status.Code.INVALID_ARGUMENT, () -> h.blocking.listStations(
                ListStationsRequest.newBuilder()
                    .setWarningLevel(WarningLevel.WARNING_LEVEL_UNSPECIFIED).build()));
        }
    }

    @Test
    void warningThresholdBoundariesAndStalenessAreCalculatedServerSide() {
        try (GrpcTestSupport.Harness h = new GrpcTestSupport.Harness(standardStations(), 100, 8)) {
            Instant base = GrpcTestSupport.START;
            // Explicit assertions keep the boundary values readable.
            h.seed("ST-001", base.minusSeconds(4), 299.9);
            assertEquals(WarningLevel.WARNING_LEVEL_NORMAL, h.blocking.getLatestMeasurement(
                GetLatestMeasurementRequest.newBuilder().setStationId("ST-001").build()).getWarningLevel());
            h.seed("ST-001", base.minusSeconds(3), 300.0);
            assertEquals(WarningLevel.WARNING_LEVEL_WARNING, h.blocking.getLatestMeasurement(
                GetLatestMeasurementRequest.newBuilder().setStationId("ST-001").build()).getWarningLevel());
            h.seed("ST-001", base.minusSeconds(2), 399.9);
            assertEquals(WarningLevel.WARNING_LEVEL_WARNING, h.blocking.getLatestMeasurement(
                GetLatestMeasurementRequest.newBuilder().setStationId("ST-001").build()).getWarningLevel());
            h.seed("ST-001", base.minusSeconds(1), 400.0);
            assertEquals(WarningLevel.WARNING_LEVEL_CRITICAL, h.blocking.getLatestMeasurement(
                GetLatestMeasurementRequest.newBuilder().setStationId("ST-001").build()).getWarningLevel());
        }
        try (GrpcTestSupport.Harness h = new GrpcTestSupport.Harness(standardStations(), 100, 8)) {
            h.seed("ST-001", GrpcTestSupport.START.minusSeconds(61), 500);
            assertEquals(WarningLevel.WARNING_LEVEL_UNKNOWN, h.blocking.getLatestMeasurement(
                GetLatestMeasurementRequest.newBuilder().setStationId("ST-001").build()).getWarningLevel());
        }
    }

    @Test
    void listAlertsReturnsOnlyCurrentWarningsAndFiltersByRiverAndWarningLevel() {
        List<com.example.floodmonitor.model.Station> stations = List.of(
            station("ST-001", "Wien", "Donau", 200, 300, 400, true),
            station("ST-002", "Linz", "Donau", 100, 200, 300, true),
            station("ST-003", "Salzburg", "Salzach", 150, 250, 350, true),
            station("ST-004", "Stale", "Donau", 200, 300, 400, true),
            station("ST-005", "Inactive", "Donau", 100, 200, 300, false));
        try (GrpcTestSupport.Harness h = new GrpcTestSupport.Harness(stations, 100, 8)) {
            Instant base = GrpcTestSupport.START;
            h.seed("ST-001", base.minusSeconds(1), 350);   // WARNING
            h.seed("ST-002", base.minusSeconds(1), 350);   // CRITICAL
            h.seed("ST-003", base.minusSeconds(1), 200);   // NORMAL -> not an alert
            h.seed("ST-004", base.minusSeconds(120), 500); // stale -> UNKNOWN -> not an alert
            h.seed("ST-005", base.minusSeconds(1), 350);   // inactive -> UNKNOWN -> not an alert

            var all = h.blocking.listAlerts(ListAlertsRequest.getDefaultInstance());
            assertEquals(2, all.getAlertsCount());
            assertEquals("ST-001", all.getAlerts(0).getStationId());
            assertEquals(WarningLevel.WARNING_LEVEL_WARNING, all.getAlerts(0).getWarningLevel());
            assertEquals("ST-002", all.getAlerts(1).getStationId());
            assertEquals(WarningLevel.WARNING_LEVEL_CRITICAL, all.getAlerts(1).getWarningLevel());

            assertEquals(2, h.blocking.listAlerts(ListAlertsRequest.newBuilder()
                .setRiver("Donau").build()).getAlertsCount());
            assertCode(Status.Code.INVALID_ARGUMENT, () -> h.blocking.listAlerts(
                ListAlertsRequest.newBuilder().setWarningLevel(WarningLevel.WARNING_LEVEL_UNSPECIFIED).build()));

            var critical = h.blocking.listAlerts(ListAlertsRequest.newBuilder()
                .setWarningLevel(WarningLevel.WARNING_LEVEL_CRITICAL).build());
            assertEquals(1, critical.getAlertsCount());
            assertEquals("ST-002", critical.getAlerts(0).getStationId());

            var warning = h.blocking.listAlerts(ListAlertsRequest.newBuilder()
                .setRiver("Donau").setWarningLevel(WarningLevel.WARNING_LEVEL_WARNING).build());
            assertEquals(1, warning.getAlertsCount());
            assertEquals("ST-001", warning.getAlerts(0).getStationId());
        }
    }

    @Test
    void subscribeDeliversOnlyNewMeasurementsAndDoesNotStartAnotherSimulator() throws Exception {
        List<com.example.floodmonitor.model.Station> stations = List.of(
            station("ST-001", "Quiet", "Donau", 200, 300, 400, true),
            station("ST-002", "Loud", "Donau", 0, 1, 2, true));
        try (GrpcTestSupport.Harness h = new GrpcTestSupport.Harness(stations, 100, 16)) {
            h.seed("ST-001", GrpcTestSupport.START.minusSeconds(1), 100);
            h.seed("ST-002", GrpcTestSupport.START.minusSeconds(1), 100);

            BlockingQueue<Measurement> received = new LinkedBlockingQueue<>();
            AtomicReference<Throwable> error = new AtomicReference<>();
            var observer = new StreamObserver<Measurement>() {
                @Override public void onNext(Measurement value) { received.add(value); }
                @Override public void onError(Throwable failure) { error.set(failure); }
                @Override public void onCompleted() { }
            };
            h.async.subscribeMeasurements(SubscribeMeasurementsRequest.newBuilder()
                .setStationId("ST-001").build(), observer);
            assertTrue(awaitCondition(() -> h.subscriptions.activeCount() == 1, Duration.ofSeconds(2)));

            // Registering the subscription must not generate measurements by itself.
            Thread.sleep(200);
            assertTrue(received.isEmpty());
            assertEquals(1, h.repository.history("ST-001").size());

            for (int i = 0; i < 3; i++) {
                h.clock.advance(Duration.ofSeconds(1));
                h.simulation.tick();
            }

            java.util.List<Measurement> streamed = new java.util.ArrayList<>();
            for (int i = 0; i < 3; i++) {
                Measurement value = received.poll(2, TimeUnit.SECONDS);
                assertNotNull(value, "Expected streamed measurement " + i);
                streamed.add(value);
            }
            Measurement first = streamed.get(0);
            assertEquals("ST-001", first.getStationId());
            assertEquals(GrpcTestSupport.START.plusSeconds(1).getEpochSecond(),
                first.getTimestamp().getSeconds());
            assertEquals(WarningLevel.WARNING_LEVEL_NORMAL, first.getWarningLevel());
            assertEquals(StationStatus.STATION_STATUS_ONLINE, first.getStatus());
            assertEquals(GrpcTestSupport.START.plusSeconds(2).getEpochSecond(),
                streamed.get(1).getTimestamp().getSeconds());
            assertEquals(GrpcTestSupport.START.plusSeconds(3).getEpochSecond(),
                streamed.get(2).getTimestamp().getSeconds());
            assertTrue(received.isEmpty() || received.peek().getTimestamp().getSeconds()
                >= first.getTimestamp().getSeconds());
            assertTrue(error.get() == null);
        }
    }

    @Test
    void subscribeExcludesOtherStationsAndOtherWarningLevels() throws Exception {
        List<com.example.floodmonitor.model.Station> stations = List.of(
            station("ST-001", "Quiet", "Donau", 200, 300, 400, true),
            station("ST-002", "Loud", "Donau", 0, 1, 2, true));
        try (GrpcTestSupport.Harness h = new GrpcTestSupport.Harness(stations, 100, 16)) {
            h.seed("ST-001", GrpcTestSupport.START.minusSeconds(1), 100);
            h.seed("ST-002", GrpcTestSupport.START.minusSeconds(1), 100);

            BlockingQueue<Measurement> quietOnlyCritical = new LinkedBlockingQueue<>();
            BlockingQueue<Measurement> loudCritical = new LinkedBlockingQueue<>();
            BlockingQueue<Measurement> allStationsCritical = new LinkedBlockingQueue<>();
            h.async.subscribeMeasurements(SubscribeMeasurementsRequest.newBuilder()
                .setStationId("ST-001").setWarningLevel(WarningLevel.WARNING_LEVEL_CRITICAL).build(),
                collector(quietOnlyCritical));
            h.async.subscribeMeasurements(SubscribeMeasurementsRequest.newBuilder()
                .setStationId("ST-002").setWarningLevel(WarningLevel.WARNING_LEVEL_CRITICAL).build(),
                collector(loudCritical));
            h.async.subscribeMeasurements(SubscribeMeasurementsRequest.newBuilder()
                .setWarningLevel(WarningLevel.WARNING_LEVEL_CRITICAL).build(),
                collector(allStationsCritical));
            assertTrue(awaitCondition(() -> h.subscriptions.activeCount() == 3, Duration.ofSeconds(2)));

            for (int i = 0; i < 2; i++) {
                h.clock.advance(Duration.ofSeconds(1));
                h.simulation.tick();
            }

            Measurement loud = loudCritical.poll(2, TimeUnit.SECONDS);
            assertNotNull(loud, "Loud station should receive CRITICAL measurements");
            assertEquals("ST-002", loud.getStationId());
            assertEquals(WarningLevel.WARNING_LEVEL_CRITICAL, loud.getWarningLevel());
            assertNotNull(loudCritical.poll(2, TimeUnit.SECONDS));

            for (int i = 0; i < 2; i++) {
                Measurement alert = allStationsCritical.poll(2, TimeUnit.SECONDS);
                assertNotNull(alert);
                assertEquals("ST-002", alert.getStationId());
            }
            Thread.sleep(200);
            assertTrue(quietOnlyCritical.isEmpty(), "Filters must exclude other station and warning level");
        }
    }

    @Test
    void clientCancellationRemovesSubscriptionAndServerStaysAvailable() throws Exception {
        List<com.example.floodmonitor.model.Station> stations = List.of(
            station("ST-001", "Quiet", "Donau", 200, 300, 400, true));
        try (GrpcTestSupport.Harness h = new GrpcTestSupport.Harness(stations, 100, 16)) {
            h.seed("ST-001", GrpcTestSupport.START.minusSeconds(1), 100);
            BlockingQueue<Measurement> received = new LinkedBlockingQueue<>();
            AtomicReference<ClientCallStreamObserver<SubscribeMeasurementsRequest>> streamRef = new AtomicReference<>();
            ClientResponseObserver<SubscribeMeasurementsRequest, Measurement> observer =
                new ClientResponseObserver<>() {
                    @Override
                    public void beforeStart(ClientCallStreamObserver<SubscribeMeasurementsRequest> requestStream) {
                        streamRef.set(requestStream);
                    }
                    @Override public void onNext(Measurement value) { received.add(value); }
                    @Override public void onError(Throwable failure) { }
                    @Override public void onCompleted() { }
                };
            h.async.subscribeMeasurements(SubscribeMeasurementsRequest.newBuilder()
                .setStationId("ST-001").build(), observer);
            assertTrue(awaitCondition(() -> h.subscriptions.activeCount() == 1, Duration.ofSeconds(2)));

            h.clock.advance(Duration.ofSeconds(1));
            h.simulation.tick();
            assertNotNull(received.poll(2, TimeUnit.SECONDS));

            ClientCallStreamObserver<SubscribeMeasurementsRequest> stream = streamRef.get();
            assertNotNull(stream);
            stream.cancel("test cancellation", null);
            assertTrue(awaitCondition(() -> h.subscriptions.activeCount() == 0, Duration.ofSeconds(2)),
                "Cancellation must remove the subscription");

            h.clock.advance(Duration.ofSeconds(1));
            h.simulation.tick();
            Thread.sleep(200);
            assertTrue(received.isEmpty());

            assertEquals(1, h.blocking.listStations(ListStationsRequest.getDefaultInstance()).getStationsCount());
        }
    }

    @Test
    void deadlineExceededForDelayedRequestAndExpiredSubscription() throws Exception {
        List<com.example.floodmonitor.model.Station> stations = List.of(
            station("ST-001", "Quiet", "Donau", 200, 300, 400, true));
        try (GrpcTestSupport.Harness h = new GrpcTestSupport.Harness(stations, 100, 16)) {
            Metadata headers = new Metadata();
            headers.put(GrpcTestSupport.DELAY_HEADER, "1200");
            var delayedStub = h.blocking
                .withInterceptors(MetadataUtils.newAttachHeadersInterceptor(headers))
                .withDeadlineAfter(200, TimeUnit.MILLISECONDS);
            StatusRuntimeException failure = rpcFailure(() -> delayedStub.getStation(
                GetStationRequest.newBuilder().setStationId("ST-001").build()));
            assertEquals(Status.Code.DEADLINE_EXCEEDED, failure.getStatus().getCode());

            // Server remains healthy after the expired call.
            assertEquals("Quiet", h.blocking.getStation(
                GetStationRequest.newBuilder().setStationId("ST-001").build()).getName());

            AtomicReference<Throwable> streamError = new AtomicReference<>();
            CountDownLatch closed = new CountDownLatch(1);
            h.async.withDeadlineAfter(200, TimeUnit.MILLISECONDS)
                .subscribeMeasurements(SubscribeMeasurementsRequest.newBuilder()
                    .setStationId("ST-001").build(), new StreamObserver<>() {
                    @Override public void onNext(Measurement value) { }
                    @Override public void onError(Throwable t) { streamError.set(t); closed.countDown(); }
                    @Override public void onCompleted() { closed.countDown(); }
                });
            assertTrue(closed.await(3, TimeUnit.SECONDS), "Stream deadline must terminate the call");
            assertNotNull(streamError.get());
            assertEquals(Status.Code.DEADLINE_EXCEEDED,
                Status.fromThrowable(streamError.get()).getCode());
            assertTrue(awaitCondition(() -> h.subscriptions.activeCount() == 0, Duration.ofSeconds(2)),
                "Expired deadline must remove the subscription");
        }
    }

    @Test
    void subscribeRejectsInvalidFiltersWithGrpcStatusCodes() throws Exception {
        try (GrpcTestSupport.Harness h = new GrpcTestSupport.Harness(standardStations(), 100, 8)) {
            AtomicReference<Throwable> blank = new AtomicReference<>();
            CountDownLatch blankClosed = new CountDownLatch(1);
            h.async.subscribeMeasurements(SubscribeMeasurementsRequest.newBuilder()
                .setStationId(" ").build(), failingObserver(blank, blankClosed));
            assertTrue(blankClosed.await(2, TimeUnit.SECONDS));
            assertEquals(Status.Code.INVALID_ARGUMENT, Status.fromThrowable(blank.get()).getCode());

            AtomicReference<Throwable> unknown = new AtomicReference<>();
            CountDownLatch unknownClosed = new CountDownLatch(1);
            h.async.subscribeMeasurements(SubscribeMeasurementsRequest.newBuilder()
                .setStationId("ST-999").build(), failingObserver(unknown, unknownClosed));
            assertTrue(unknownClosed.await(2, TimeUnit.SECONDS));
            assertEquals(Status.Code.NOT_FOUND, Status.fromThrowable(unknown.get()).getCode());

            AtomicReference<Throwable> badEnum = new AtomicReference<>();
            CountDownLatch enumClosed = new CountDownLatch(1);
            h.async.subscribeMeasurements(SubscribeMeasurementsRequest.newBuilder()
                .setWarningLevel(WarningLevel.WARNING_LEVEL_UNSPECIFIED).build(),
                failingObserver(badEnum, enumClosed));
            assertTrue(enumClosed.await(2, TimeUnit.SECONDS));
            assertEquals(Status.Code.INVALID_ARGUMENT, Status.fromThrowable(badEnum.get()).getCode());
            assertEquals(0, h.subscriptions.activeCount());
        }
    }

    private static StreamObserver<Measurement> collector(BlockingQueue<Measurement> queue) {
        return new StreamObserver<>() {
            @Override public void onNext(Measurement value) { queue.add(value); }
            @Override public void onError(Throwable failure) { }
            @Override public void onCompleted() { }
        };
    }

    private static StreamObserver<Measurement> failingObserver(AtomicReference<Throwable> error, CountDownLatch closed) {
        return new StreamObserver<>() {
            @Override public void onNext(Measurement value) { }
            @Override public void onError(Throwable failure) { error.set(failure); closed.countDown(); }
            @Override public void onCompleted() { closed.countDown(); }
        };
    }

    @Test
    void slowSubscriberIsTerminatedWithResourceExhausted() throws Exception {
        SubscriptionManager manager = new SubscriptionManager(1);
        CountDownLatch inFirstOnNext = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);
        AtomicReference<Throwable> terminalError = new AtomicReference<>();
        CountDownLatch errorReceived = new CountDownLatch(1);
        StreamObserver<Measurement> observer = new StreamObserver<>() {
            @Override
            public void onNext(Measurement value) {
                inFirstOnNext.countDown();
                try {
                    releaseFirst.await(2, TimeUnit.SECONDS);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
            }
            @Override public void onError(Throwable failure) { terminalError.set(failure); errorReceived.countDown(); }
            @Override public void onCompleted() { }
        };
        ExecutorService publisher = Executors.newSingleThreadExecutor();
        try {
            manager.register(new SubscriptionManager.SubscribeFilter(null, null), observer);
            manager.publish(measurement("ST-001", GrpcTestSupport.START, 250,
                com.example.floodmonitor.model.StationStatus.ONLINE,
                com.example.floodmonitor.model.WarningLevel.NORMAL));
            assertTrue(inFirstOnNext.await(2, TimeUnit.SECONDS));
            manager.publish(measurement("ST-001", GrpcTestSupport.START.plusSeconds(1), 251,
                com.example.floodmonitor.model.StationStatus.ONLINE,
                com.example.floodmonitor.model.WarningLevel.NORMAL));
            Future<?> overflow = publisher.submit(() ->
                manager.publish(measurement("ST-001", GrpcTestSupport.START.plusSeconds(2), 252,
                    com.example.floodmonitor.model.StationStatus.ONLINE,
                    com.example.floodmonitor.model.WarningLevel.NORMAL)));
            Thread.sleep(100);
            releaseFirst.countDown();
            assertTrue(errorReceived.await(2, TimeUnit.SECONDS), "Overflow must terminate the subscription");
            assertEquals(Status.Code.RESOURCE_EXHAUSTED,
                Status.fromThrowable(terminalError.get()).getCode());
            overflow.get(2, TimeUnit.SECONDS);
            assertTrue(awaitCondition(() -> manager.activeCount() == 0, Duration.ofSeconds(2)));
        } finally {
            publisher.shutdownNow();
            manager.close();
        }
    }

    @Test
    void backwardCompatibleContractEvolutionAddsOptionalNameContainsField() {
        try (GrpcTestSupport.Harness h = new GrpcTestSupport.Harness(standardStations(), 100, 8)) {
            // Field tag 4 was added as an optional filter; requests without it behave as before.
            var oldClientRequest = ListStationsRequest.newBuilder().setIsActive(true).build();
            assertEquals(2, h.blocking.listStations(oldClientRequest).getStationsCount());

            var evolved = ListStationsRequest.newBuilder()
                .setNameContains("linz").setIsActive(true).build();
            var response = h.blocking.listStations(evolved);
            assertEquals(1, response.getStationsCount());
            assertEquals("ST-002", response.getStations(0).getId());
            assertEquals("name_contains",
                ListStationsRequest.getDescriptor().findFieldByNumber(4).getName());
        }
    }
}
