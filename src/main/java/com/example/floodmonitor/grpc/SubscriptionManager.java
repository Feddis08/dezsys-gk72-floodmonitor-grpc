package com.example.floodmonitor.grpc;

import com.example.floodmonitor.model.Measurement;
import com.example.floodmonitor.model.WarningLevel;
import io.grpc.Status;
import io.grpc.stub.ServerCallStreamObserver;
import io.grpc.stub.StreamObserver;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Registry of active server-streaming subscriptions.
 *
 * Opening a subscription only registers an observer; the single simulation loop keeps producing
 * measurements and publishes each stored measurement to all matching subscribers.
 *
 * Each subscription owns a bounded queue and one worker thread. OnNext calls for an observer are
 * therefore serialized, the simulation thread is never blocked by client speed, and a slow client
 * whose queue is full is terminated with RESOURCE_EXHAUSTED. Client cancellation (including an
 * expired deadline) removes the subscription and releases its worker.
 */
@Component
public class SubscriptionManager implements MeasurementBroadcaster, AutoCloseable {
    private static final Logger log = LoggerFactory.getLogger(SubscriptionManager.class);

    private final int queueCapacity;
    private final ExecutorService workers;
    private final Set<Subscription> active = ConcurrentHashMap.newKeySet();

    @Autowired
    public SubscriptionManager(@Value("${grpc.subscription.queue-capacity:64}") int queueCapacity) {
        if (queueCapacity < 1) {
            throw new IllegalArgumentException("grpc.subscription.queue-capacity must be at least 1");
        }
        this.queueCapacity = queueCapacity;
        AtomicInteger counter = new AtomicInteger();
        this.workers = Executors.newCachedThreadPool(runnable -> {
            Thread thread = new Thread(runnable, "grpc-subscription-" + counter.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        });
    }

    public record SubscribeFilter(String stationId, WarningLevel warningLevel) {
        public boolean matches(Measurement measurement) {
            if (measurement == null) {
                return false;
            }
            if (stationId != null && !stationId.equals(measurement.stationId())) {
                return false;
            }
            return warningLevel == null || warningLevel == measurement.warningLevel();
        }
    }

    public int activeCount() {
        return active.size();
    }

    @SuppressWarnings("unchecked")
    public void register(SubscribeFilter filter, StreamObserver<com.example.floodmonitor.grpc.proto.Measurement> responseObserver) {
        Subscription subscription = new Subscription(filter, responseObserver);
        active.add(subscription);
        if (responseObserver instanceof ServerCallStreamObserver<?> rawObserver) {
            ServerCallStreamObserver<com.example.floodmonitor.grpc.proto.Measurement> serverObserver =
                (ServerCallStreamObserver<com.example.floodmonitor.grpc.proto.Measurement>) rawObserver;
            try {
                serverObserver.setOnCancelHandler(subscription::cancel);
                if (serverObserver.isCancelled()) {
                    subscription.cancel();
                    return;
                }
            } catch (RuntimeException alreadyClosed) {
                subscription.cancel();
                return;
            }
        }
        subscription.start();
    }

    @Override
    public void publish(Measurement measurement) {
        for (Subscription subscription : active) {
            if (subscription.filter.matches(measurement)) {
                subscription.offer(measurement);
            }
        }
    }

    /** Terminates every open stream, e.g. on server shutdown, with the given status. */
    public void shutdown(Status status) {
        for (Subscription subscription : new ArrayList<>(active)) {
            subscription.finish(status, true);
        }
    }

    @PreDestroy
    @Override
    public void close() {
        shutdown(Status.UNAVAILABLE.withDescription("Server shutting down"));
        workers.shutdownNow();
    }

    private final class Subscription {
        private final SubscribeFilter filter;
        private final StreamObserver<com.example.floodmonitor.grpc.proto.Measurement> observer;
        private final BlockingQueue<Measurement> queue;
        private final Object sendLock = new Object();
        private final AtomicBoolean terminated = new AtomicBoolean();
        private volatile Future<?> workerFuture;

        private Subscription(SubscribeFilter filter,
                             StreamObserver<com.example.floodmonitor.grpc.proto.Measurement> observer) {
            this.filter = filter;
            this.observer = observer;
            this.queue = new ArrayBlockingQueue<>(queueCapacity);
        }

        private void start() {
            workerFuture = workers.submit(this::deliverLoop);
        }

        private void offer(Measurement measurement) {
            if (terminated.get()) {
                return;
            }
            if (!queue.offer(measurement)) {
                finish(Status.RESOURCE_EXHAUSTED.withDescription(
                    "Subscriber too slow: bounded queue capacity " + queueCapacity + " exceeded"), true);
            }
        }

        private void deliverLoop() {
            try {
                while (!terminated.get()) {
                    Measurement next = queue.take();
                    synchronized (sendLock) {
                        if (terminated.get()) {
                            break;
                        }
                        observer.onNext(GrpcMapper.toProto(next));
                    }
                }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            } catch (RuntimeException observerFailure) {
                finish(Status.INTERNAL.withDescription("Stream delivery failed"), false);
            }
        }

        /** Called by gRPC when the client cancels or the deadline expires; no terminal callback needed. */
        private void cancel() {
            if (!terminated.compareAndSet(false, true)) {
                return;
            }
            active.remove(this);
            queue.clear();
            Future<?> future = workerFuture;
            if (future != null) {
                future.cancel(true);
            }
        }

        private void finish(Status status, boolean sendError) {
            if (terminated.get()) {
                return;
            }
            synchronized (sendLock) {
                if (!terminated.compareAndSet(false, true)) {
                    return;
                }
                active.remove(this);
                queue.clear();
                if (sendError) {
                    try {
                        observer.onError(status.asRuntimeException());
                    } catch (RuntimeException ignored) {
                        // The call was already closed or cancelled by the client.
                    }
                }
                Future<?> future = workerFuture;
                if (future != null) {
                    future.cancel(true);
                }
            }
        }
    }
}
