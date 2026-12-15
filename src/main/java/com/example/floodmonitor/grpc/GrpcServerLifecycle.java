package com.example.floodmonitor.grpc;

import com.example.floodmonitor.service.FloodService;
import io.grpc.Server;
import io.grpc.ServerBuilder;
import io.grpc.ServerInterceptors;
import io.grpc.Status;
import io.grpc.protobuf.services.ProtoReflectionService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.concurrent.TimeUnit;

/**
 * Starts the gRPC server together with the Spring Boot application.
 * Port is configurable with grpc.server.port (default 9090); grpc.server.enabled can switch it off.
 */
@Component
@ConditionalOnProperty(name = "grpc.server.enabled", havingValue = "true", matchIfMissing = true)
public class GrpcServerLifecycle implements SmartLifecycle {
    private static final Logger log = LoggerFactory.getLogger(GrpcServerLifecycle.class);

    private final FloodService service;
    private final SubscriptionManager subscriptions;
    private final int configuredPort;
    private volatile Server server;
    private volatile boolean running;

    public GrpcServerLifecycle(FloodService service, SubscriptionManager subscriptions,
                               @Value("${grpc.server.port:9090}") int port) {
        this.service = service;
        this.subscriptions = subscriptions;
        this.configuredPort = port;
    }

    @Override
    public void start() {
        if (running) {
            return;
        }
        try {
            server = ServerBuilder.forPort(configuredPort)
                .addService(ServerInterceptors.intercept(
                    new FloodMonitorGrpcService(service, subscriptions),
                    new GrpcExceptionInterceptor()))
                .addService(ProtoReflectionService.newInstance())
                .build()
                .start();
        } catch (IOException failure) {
            throw new IllegalStateException("Failed to start gRPC server on port " + configuredPort, failure);
        }
        running = true;
        log.info("gRPC FloodMonitor server listening on port {}", server.getPort());
    }

    @Override
    public void stop() {
        running = false;
        subscriptions.shutdown(Status.UNAVAILABLE.withDescription("Server shutting down"));
        Server current = server;
        if (current != null) {
            current.shutdown();
            try {
                if (!current.awaitTermination(5, TimeUnit.SECONDS)) {
                    current.shutdownNow();
                }
            } catch (InterruptedException interrupted) {
                current.shutdownNow();
                Thread.currentThread().interrupt();
            }
            server = null;
        }
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    public int getPort() {
        Server current = server;
        return current != null ? current.getPort() : configuredPort;
    }
}
