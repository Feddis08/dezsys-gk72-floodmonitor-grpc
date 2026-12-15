package com.example.floodmonitor.grpc;

import com.example.floodmonitor.exception.ApiException;
import io.grpc.Status;
import io.grpc.StatusException;
import io.grpc.StatusRuntimeException;
import org.springframework.http.HttpStatus;

/** Single place that maps Java exceptions to gRPC status codes. */
public final class GrpcStatusMapper {
    private GrpcStatusMapper() { }

    public static Status toStatus(Throwable throwable) {
        if (throwable instanceof StatusRuntimeException statusRuntime) {
            return statusRuntime.getStatus();
        }
        if (throwable instanceof StatusException statusException) {
            return statusException.getStatus();
        }
        if (throwable instanceof GrpcServiceException grpcException) {
            return grpcException.getStatus();
        }
        if (throwable instanceof ApiException apiException) {
            String message = apiException.getMessage();
            if (apiException.getStatus() == HttpStatus.NOT_FOUND) {
                return Status.NOT_FOUND.withDescription(message);
            }
            if (apiException.getStatus() == HttpStatus.BAD_REQUEST) {
                return Status.INVALID_ARGUMENT.withDescription(message);
            }
            return Status.INTERNAL.withDescription("Internal server error");
        }
        if (throwable instanceof IllegalArgumentException) {
            String message = throwable.getMessage();
            return Status.INVALID_ARGUMENT.withDescription(
                message == null || message.isBlank() ? "Invalid argument" : message);
        }
        // Unexpected failures never expose stack traces or implementation details.
        return Status.INTERNAL.withDescription("Internal server error");
    }
}
