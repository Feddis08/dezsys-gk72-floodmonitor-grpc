package com.example.floodmonitor.grpc;

import io.grpc.Status;

/** Domain-level exception carrying the gRPC status that should be returned to the client. */
public class GrpcServiceException extends RuntimeException {
    private final Status status;

    public GrpcServiceException(Status status) {
        super(status.getDescription());
        this.status = status;
    }

    public Status getStatus() {
        return status;
    }

    public static GrpcServiceException invalidArgument(String message) {
        return new GrpcServiceException(Status.INVALID_ARGUMENT.withDescription(message));
    }

    public static GrpcServiceException notFound(String message) {
        return new GrpcServiceException(Status.NOT_FOUND.withDescription(message));
    }
}
