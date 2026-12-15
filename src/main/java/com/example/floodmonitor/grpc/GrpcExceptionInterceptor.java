package com.example.floodmonitor.grpc;

import io.grpc.ForwardingServerCallListener;
import io.grpc.Metadata;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;
import io.grpc.Status;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Converts exceptions thrown while handling a call into the corresponding gRPC status.
 * This keeps error handling out of every service method and guarantees a clean terminal callback.
 */
public class GrpcExceptionInterceptor implements ServerInterceptor {
    private static final Logger log = LoggerFactory.getLogger(GrpcExceptionInterceptor.class);

    @Override
    public <ReqT, RespT> ServerCall.Listener<ReqT> interceptCall(
            ServerCall<ReqT, RespT> call, Metadata headers, ServerCallHandler<ReqT, RespT> next) {
        ServerCall.Listener<ReqT> delegate;
        try {
            delegate = next.startCall(call, headers);
        } catch (RuntimeException failure) {
            closeWithStatus(call, failure);
            return new ServerCall.Listener<>() { };
        }
        return new ForwardingServerCallListener.SimpleForwardingServerCallListener<>(delegate) {
            @Override
            public void onMessage(ReqT message) {
                guard(call, () -> super.onMessage(message));
            }

            @Override
            public void onHalfClose() {
                guard(call, super::onHalfClose);
            }

            @Override
            public void onReady() {
                guard(call, super::onReady);
            }

            @Override
            public void onCancel() {
                guard(call, super::onCancel);
            }

            @Override
            public void onComplete() {
                guard(call, super::onComplete);
            }
        };
    }

    private void guard(ServerCall<?, ?> call, Runnable action) {
        try {
            action.run();
        } catch (RuntimeException failure) {
            closeWithStatus(call, failure);
        }
    }

    private void closeWithStatus(ServerCall<?, ?> call, Throwable failure) {
        Status status = GrpcStatusMapper.toStatus(failure);
        if (status.getCode() == Status.Code.INTERNAL) {
            log.error("Unhandled gRPC failure", failure);
        }
        if (call.isCancelled()) {
            return;
        }
        try {
            call.close(status, new Metadata());
        } catch (IllegalStateException alreadyClosed) {
            // A service method may have closed the call before the exception surfaced.
        }
    }
}
