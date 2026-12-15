package com.example.floodmonitor.grpc;

import com.example.floodmonitor.grpc.proto.FloodMonitorServiceGrpc;
import com.example.floodmonitor.model.Location;
import com.example.floodmonitor.model.Measurement;
import com.example.floodmonitor.model.Station;
import com.example.floodmonitor.model.StationStatus;
import com.example.floodmonitor.model.WarningLevel;
import com.example.floodmonitor.repository.FloodRepository;
import com.example.floodmonitor.service.FloodService;
import com.example.floodmonitor.service.SimulationService;
import com.example.floodmonitor.service.WarningService;
import io.grpc.ForwardingServerCallListener;
import io.grpc.ManagedChannel;
import io.grpc.Metadata;
import io.grpc.Server;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;
import io.grpc.ServerInterceptors;
import io.grpc.inprocess.InProcessChannelBuilder;
import io.grpc.inprocess.InProcessServerBuilder;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

/** Shared fixture: deterministic clock, in-memory repository and in-process gRPC server/channel. */
final class GrpcTestSupport {
    static final Instant START = Instant.parse("2026-05-01T12:00:00Z");
    static final Metadata.Key<String> DELAY_HEADER =
        Metadata.Key.of("x-test-delay-ms", Metadata.ASCII_STRING_MARSHALLER);

    private GrpcTestSupport() { }

    static final class TestClock extends Clock {
        private volatile Instant current;

        TestClock(Instant start) {
            this.current = start;
        }

        void advance(Duration duration) {
            current = current.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return current;
        }
    }

    static final class DelayedCallInterceptor implements ServerInterceptor {
        @Override
        public <ReqT, RespT> ServerCall.Listener<ReqT> interceptCall(
                ServerCall<ReqT, RespT> call, Metadata headers, ServerCallHandler<ReqT, RespT> next) {
            String delayValue = headers.get(DELAY_HEADER);
            ServerCall.Listener<ReqT> delegate = next.startCall(call, headers);
            if (delayValue == null) {
                return delegate;
            }
            long delayMillis;
            try {
                delayMillis = Long.parseLong(delayValue);
            } catch (NumberFormatException invalid) {
                delayMillis = 0;
            }
            long millis = Math.max(0, delayMillis);
            return new ForwardingServerCallListener.SimpleForwardingServerCallListener<>(delegate) {
                @Override
                public void onHalfClose() {
                    try {
                        Thread.sleep(millis);
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                    }
                    super.onHalfClose();
                }
            };
        }
    }

    static final class Harness implements AutoCloseable {
        final TestClock clock = new TestClock(START);
        final FloodRepository repository;
        final WarningService warnings;
        final FloodService service;
        final SubscriptionManager subscriptions;
        final SimulationService simulation;
        final Server server;
        final ManagedChannel channel;
        final FloodMonitorServiceGrpc.FloodMonitorServiceBlockingStub blocking;
        final FloodMonitorServiceGrpc.FloodMonitorServiceStub async;

        Harness(List<Station> stations, int historyCapacity, int queueCapacity) {
            this.repository = new FloodRepository(stations, historyCapacity);
            this.warnings = new WarningService(clock, 60_000);
            this.service = new FloodService(repository, warnings);
            this.subscriptions = new SubscriptionManager(queueCapacity);
            this.simulation = new SimulationService(repository, warnings, clock, subscriptions);
            String serverName = InProcessServerBuilder.generateName();
            try {
                this.server = InProcessServerBuilder.forName(serverName)
                    .addService(ServerInterceptors.intercept(
                        new FloodMonitorGrpcService(service, subscriptions),
                        new DelayedCallInterceptor(),
                        new GrpcExceptionInterceptor()))
                    .build()
                    .start();
            } catch (java.io.IOException failure) {
                throw new IllegalStateException("Cannot start in-process server", failure);
            }
            this.channel = InProcessChannelBuilder.forName(serverName).build();
            this.blocking = FloodMonitorServiceGrpc.newBlockingStub(channel)
                .withDeadlineAfter(5, TimeUnit.SECONDS);
            this.async = FloodMonitorServiceGrpc.newStub(channel);
        }

        void seed(String stationId, Instant timestamp, double waterLevel) {
            repository.save(measurement(stationId, timestamp, waterLevel,
                StationStatus.ONLINE, WarningLevel.UNKNOWN));
        }

        @Override
        public void close() {
            subscriptions.close();
            channel.shutdownNow();
            server.shutdownNow();
            try {
                channel.awaitTermination(2, TimeUnit.SECONDS);
                server.awaitTermination(2, TimeUnit.SECONDS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    static Measurement measurement(String stationId, Instant timestamp, double waterLevel,
                                   StationStatus status, WarningLevel warning) {
        return new Measurement(stationId, timestamp, waterLevel, roundOne(waterLevel * 2.2),
            2.0, 14.0, 95.0, status, warning);
    }

    private static double roundOne(double value) {
        return Math.round(value * 10.0) / 10.0;
    }

    static Station station(String id, String name, String river,
                           double normal, double warning, double critical, boolean active) {
        return new Station(id, name, river, new Location(48.0, 16.0), normal, warning, critical, active);
    }

    static boolean awaitCondition(BooleanSupplier condition, Duration timeout) throws InterruptedException {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (System.nanoTime() < deadline) {
            if (condition.getAsBoolean()) {
                return true;
            }
            Thread.sleep(10);
        }
        return condition.getAsBoolean();
    }
}
