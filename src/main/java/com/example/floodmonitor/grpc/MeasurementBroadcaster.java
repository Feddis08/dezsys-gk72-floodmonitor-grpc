package com.example.floodmonitor.grpc;

import com.example.floodmonitor.model.Measurement;

/** Receives measurements after the simulator stored them. */
@FunctionalInterface
public interface MeasurementBroadcaster {
    void publish(Measurement measurement);
}
