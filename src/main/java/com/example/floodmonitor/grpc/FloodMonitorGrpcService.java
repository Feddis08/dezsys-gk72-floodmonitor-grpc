package com.example.floodmonitor.grpc;

import com.example.floodmonitor.grpc.proto.FloodMonitorServiceGrpc;
import com.example.floodmonitor.grpc.proto.GetLatestMeasurementRequest;
import com.example.floodmonitor.grpc.proto.GetStationRequest;
import com.example.floodmonitor.grpc.proto.ListAlertsRequest;
import com.example.floodmonitor.grpc.proto.ListAlertsResponse;
import com.example.floodmonitor.grpc.proto.ListMeasurementsRequest;
import com.example.floodmonitor.grpc.proto.ListMeasurementsResponse;
import com.example.floodmonitor.grpc.proto.ListStationsRequest;
import com.example.floodmonitor.grpc.proto.ListStationsResponse;
import com.example.floodmonitor.grpc.proto.SubscribeMeasurementsRequest;
import com.example.floodmonitor.service.FloodService;
import io.grpc.stub.StreamObserver;

import java.time.Instant;
import java.util.List;

/**
 * gRPC transport layer. Request validation and mapping live here; all business operations are
 * delegated to the existing FloodService so REST and gRPC share simulation, repository and rules.
 */
public class FloodMonitorGrpcService extends FloodMonitorServiceGrpc.FloodMonitorServiceImplBase {
    private final FloodService service;
    private final SubscriptionManager subscriptions;

    public FloodMonitorGrpcService(FloodService service, SubscriptionManager subscriptions) {
        this.service = service;
        this.subscriptions = subscriptions;
    }

    @Override
    public void listStations(ListStationsRequest request, StreamObserver<ListStationsResponse> responseObserver) {
        String river = optionalFilter(request.hasRiver(), request.getRiver(), "river");
        Boolean isActive = request.hasIsActive() ? request.getIsActive() : null;
        com.example.floodmonitor.model.WarningLevel warning =
            GrpcMapper.warningFilter(request.hasWarningLevel(), request.getWarningLevel());
        String nameContains = optionalFilter(
            request.hasNameContains(), request.getNameContains(), "nameContains");

        List<com.example.floodmonitor.model.Station> stations =
            service.stations(river, isActive, warning, nameContains);
        responseObserver.onNext(GrpcMapper.stationsResponse(stations));
        responseObserver.onCompleted();
    }

    @Override
    public void getStation(GetStationRequest request, StreamObserver<com.example.floodmonitor.grpc.proto.Station> responseObserver) {
        String stationId = requiredStationId(request.getStationId());
        com.example.floodmonitor.model.Station station = service.station(stationId);
        responseObserver.onNext(GrpcMapper.toProto(station));
        responseObserver.onCompleted();
    }

    @Override
    public void getLatestMeasurement(GetLatestMeasurementRequest request,
            StreamObserver<com.example.floodmonitor.grpc.proto.Measurement> responseObserver) {
        String stationId = requiredStationId(request.getStationId());
        com.example.floodmonitor.model.Measurement measurement = service.latest(stationId);
        responseObserver.onNext(GrpcMapper.toProto(measurement));
        responseObserver.onCompleted();
    }

    @Override
    public void listMeasurements(ListMeasurementsRequest request,
            StreamObserver<ListMeasurementsResponse> responseObserver) {
        String stationId = requiredStationId(request.getStationId());
        Instant from = request.hasFrom() ? GrpcMapper.fromProto(request.getFrom(), "from") : null;
        Instant to = request.hasTo() ? GrpcMapper.fromProto(request.getTo(), "to") : null;
        int limit = request.hasLimit() ? request.getLimit() : 100;
        if (limit < 1 || limit > 1000) {
            throw GrpcServiceException.invalidArgument("limit must be between 1 and 1000");
        }
        com.example.floodmonitor.model.WarningLevel warning =
            GrpcMapper.warningFilter(request.hasWarningLevel(), request.getWarningLevel());

        List<com.example.floodmonitor.model.Measurement> history =
            service.history(stationId, from, to, limit, warning);
        responseObserver.onNext(GrpcMapper.measurementsResponse(history));
        responseObserver.onCompleted();
    }

    @Override
    public void listAlerts(ListAlertsRequest request, StreamObserver<ListAlertsResponse> responseObserver) {
        String river = optionalFilter(request.hasRiver(), request.getRiver(), "river");
        com.example.floodmonitor.model.WarningLevel warning =
            GrpcMapper.warningFilter(request.hasWarningLevel(), request.getWarningLevel());

        responseObserver.onNext(GrpcMapper.alertsResponse(service.alerts(river, warning)));
        responseObserver.onCompleted();
    }

    @Override
    public void subscribeMeasurements(SubscribeMeasurementsRequest request,
            StreamObserver<com.example.floodmonitor.grpc.proto.Measurement> responseObserver) {
        String stationId = null;
        if (request.hasStationId()) {
            stationId = request.getStationId();
            if (stationId.isBlank()) {
                throw GrpcServiceException.invalidArgument(
                    "stationId filter must not be blank; omit it to subscribe to all stations");
            }
            // Validate before registering the stream; unknown station returns NOT_FOUND.
            service.station(stationId);
        }
        com.example.floodmonitor.model.WarningLevel warning =
            GrpcMapper.warningFilter(request.hasWarningLevel(), request.getWarningLevel());

        // Registering does not start another simulator: the scheduler keeps the only generation loop.
        subscriptions.register(new SubscriptionManager.SubscribeFilter(stationId, warning), responseObserver);
    }

    private static String requiredStationId(String stationId) {
        if (stationId == null || stationId.isBlank()) {
            throw GrpcServiceException.invalidArgument("stationId is required");
        }
        return stationId;
    }

    private static String optionalFilter(boolean present, String value, String field) {
        if (!present) {
            return null;
        }
        if (value == null || value.isBlank()) {
            throw GrpcServiceException.invalidArgument(field + " filter must not be blank");
        }
        return value;
    }
}
