#!/usr/bin/env python3
"""Command-line client for the FloodMonitor gRPC service (floodmonitor.v1).

Unary calls use the generated blocking stub. The live subscription uses the generated
stub on a grpc.aio channel with either a configurable deadline or explicit cancellation.
A single channel is reused for all requests of one invocation (and across the interactive
shell) and is shut down cleanly when the program exits.
"""
from __future__ import annotations

import argparse
import asyncio
import os
import shlex
import sys
from datetime import datetime, timezone
from pathlib import Path

import grpc

GENERATED_DIR = Path(__file__).resolve().parent / "generated"
if str(GENERATED_DIR) not in sys.path:
    sys.path.insert(0, str(GENERATED_DIR))

import flood_monitor_pb2 as pb  # noqa: E402
import flood_monitor_pb2_grpc as pb_grpc  # noqa: E402
from google.protobuf.timestamp_pb2 import Timestamp  # noqa: E402

DEFAULT_TARGET = os.environ.get("FLOOD_GRPC_TARGET", "localhost:9090")

WARNING_LEVELS = {
    "NORMAL": pb.WARNING_LEVEL_NORMAL,
    "WARNING": pb.WARNING_LEVEL_WARNING,
    "CRITICAL": pb.WARNING_LEVEL_CRITICAL,
    "UNKNOWN": pb.WARNING_LEVEL_UNKNOWN,
}


def warning_level_name(value: int) -> str:
    name = pb.WarningLevel.Name(value)
    return name.removeprefix("WARNING_LEVEL_")


def station_status_name(value: int) -> str:
    name = pb.StationStatus.Name(value)
    return name.removeprefix("STATION_STATUS_")


def timestamp_text(timestamp: Timestamp) -> str:
    if timestamp is None or (timestamp.seconds == 0 and timestamp.nanos == 0):
        return "-"
    base = datetime.fromtimestamp(timestamp.seconds, tz=timezone.utc)
    return base.strftime("%Y-%m-%dT%H:%M:%S") + f".{timestamp.nanos:09d}Z"


def parse_timestamp(text: str) -> Timestamp:
    try:
        raw = text.strip()
        if raw.endswith("Z") or raw.endswith("z"):
            raw = raw[:-1] + "+00:00"
        parsed = datetime.fromisoformat(raw)
    except ValueError as error:
        raise argparse.ArgumentTypeError(f"invalid ISO-8601 timestamp: {text!r}") from error
    if parsed.tzinfo is None:
        parsed = parsed.replace(tzinfo=timezone.utc)
    timestamp = Timestamp()
    timestamp.FromDatetime(parsed)
    return timestamp


def format_station(station: pb.Station) -> str:
    active = "true" if station.is_active else "false"
    return (
        f"{station.id} | {station.name} | river={station.river} | "
        f"lat={station.location.latitude:.3f} lon={station.location.longitude:.3f} | "
        f"normal={station.normal_water_level:g} cm warning={station.warning_water_level:g} cm "
        f"critical={station.critical_water_level:g} cm | active={active}"
    )


def format_measurement_compact(measurement: pb.Measurement) -> str:
    return (
        f"{measurement.station_id} | {timestamp_text(measurement.timestamp)} | "
        f"water={measurement.water_level:g} cm | flow={measurement.flow_rate:g} m3/s | "
        f"rain={measurement.rainfall:g} mm/h | temp={measurement.temperature:g} C | "
        f"battery={measurement.battery_level:g}% | "
        f"status={station_status_name(measurement.status)} | "
        f"warning={warning_level_name(measurement.warning_level)}"
    )


def format_measurement_detailed(measurement: pb.Measurement) -> str:
    return "\n".join([
        f"Station:       {measurement.station_id}",
        f"Timestamp:     {timestamp_text(measurement.timestamp)}",
        f"Water level:   {measurement.water_level:g} cm",
        f"Discharge:     {measurement.flow_rate:g} m3/s",
        f"Precipitation: {measurement.rainfall:g} mm/h",
        f"Temperature:   {measurement.temperature:g} °C",
        f"Battery level: {measurement.battery_level:g} %",
        f"Status:        {station_status_name(measurement.status)}",
        f"Warning level: {warning_level_name(measurement.warning_level)}",
    ])


def rpc_error_text(error: grpc.RpcError, context: str = "request") -> str:
    try:
        code = error.code().name
        details = error.details() or "no details"
    except Exception:  # pragma: no cover - defensive formatting only
        code, details = "UNKNOWN", str(error)
    return f"gRPC error during {context}: [{code}] {details}"


def build_stations_request(args: argparse.Namespace) -> pb.ListStationsRequest:
    request = pb.ListStationsRequest()
    if args.river is not None:
        request.river = args.river
    if args.is_active is not None:
        request.is_active = args.is_active == "true"
    if args.warning_level is not None:
        request.warning_level = WARNING_LEVELS[args.warning_level]
    if args.name_contains is not None:
        request.name_contains = args.name_contains
    return request


def cmd_stations(args: argparse.Namespace, stub: pb_grpc.FloodMonitorServiceStub) -> int:
    try:
        response = stub.ListStations(build_stations_request(args), timeout=args.deadline)
    except grpc.RpcError as error:
        print(rpc_error_text(error, "ListStations"), file=sys.stderr)
        return 1
    if not response.stations:
        print("Keine Stationen gefunden.")
        return 0
    print("ID | Name | River | Location | Thresholds | Active")
    for station in response.stations:
        print(format_station(station))
    return 0


def cmd_station(args: argparse.Namespace, stub: pb_grpc.FloodMonitorServiceStub) -> int:
    try:
        station = stub.GetStation(
            pb.GetStationRequest(station_id=args.station_id), timeout=args.deadline)
    except grpc.RpcError as error:
        print(rpc_error_text(error, "GetStation"), file=sys.stderr)
        return 1
    print(format_station(station))
    return 0


def cmd_latest(args: argparse.Namespace, stub: pb_grpc.FloodMonitorServiceStub) -> int:
    try:
        measurement = stub.GetLatestMeasurement(
            pb.GetLatestMeasurementRequest(station_id=args.station_id), timeout=args.deadline)
    except grpc.RpcError as error:
        print(rpc_error_text(error, "GetLatestMeasurement"), file=sys.stderr)
        return 1
    print(format_measurement_detailed(measurement))
    return 0


def cmd_measurements(args: argparse.Namespace, stub: pb_grpc.FloodMonitorServiceStub) -> int:
    request = pb.ListMeasurementsRequest(station_id=args.station_id)
    if args.from_iso is not None:
        getattr(request, "from").CopyFrom(args.from_iso)
    if args.to_iso is not None:
        request.to.CopyFrom(args.to_iso)
    if args.limit is not None:
        request.limit = args.limit
    if args.warning_level is not None:
        request.warning_level = WARNING_LEVELS[args.warning_level]
    try:
        response = stub.ListMeasurements(request, timeout=args.deadline)
    except grpc.RpcError as error:
        print(rpc_error_text(error, "ListMeasurements"), file=sys.stderr)
        return 1
    if not response.measurements:
        print("Keine Messungen für diese Filter.")
        return 0
    for measurement in response.measurements:
        print(format_measurement_compact(measurement))
    return 0


def cmd_alerts(args: argparse.Namespace, stub: pb_grpc.FloodMonitorServiceStub) -> int:
    request = pb.ListAlertsRequest()
    if args.river is not None:
        request.river = args.river
    if args.warning_level is not None:
        request.warning_level = WARNING_LEVELS[args.warning_level]
    try:
        response = stub.ListAlerts(request, timeout=args.deadline)
    except grpc.RpcError as error:
        print(rpc_error_text(error, "ListAlerts"), file=sys.stderr)
        return 1
    if not response.alerts:
        print("Keine aktuellen Warnmeldungen.")
        return 0
    for measurement in response.alerts:
        print(format_measurement_compact(measurement))
    return 0


def build_subscribe_request(args: argparse.Namespace) -> pb.SubscribeMeasurementsRequest:
    request = pb.SubscribeMeasurementsRequest()
    if args.station is not None:
        request.station_id = args.station
    if args.warning_level is not None:
        request.warning_level = WARNING_LEVELS[args.warning_level]
    return request


async def subscribe_async(args: argparse.Namespace) -> int:
    async with grpc.aio.insecure_channel(args.target) as channel:
        # The generated stub creates grpc.aio callables on an async channel.
        stub = pb_grpc.FloodMonitorServiceStub(channel)
        timeout = args.duration if args.duration and args.duration > 0 else None
        call = stub.SubscribeMeasurements(build_subscribe_request(args), timeout=timeout)
        count = 0
        try:
            async for measurement in call:
                print(format_measurement_compact(measurement), flush=True)
                count += 1
                if args.max_messages is not None and count >= args.max_messages:
                    call.cancel()
                    print(f"Subskription nach {count} Messung(en) vom Client beendet.", flush=True)
                    break
        except asyncio.CancelledError:
            call.cancel()
            print("Subskription durch Benutzer abgebrochen; Stream geschlossen.", flush=True)
            return 0
        except grpc.aio.AioRpcError as error:
            if error.code() == grpc.StatusCode.DEADLINE_EXCEEDED:
                print(f"Subskriptions-Deadline nach {args.duration:g}s erreicht (DEADLINE_EXCEEDED); "
                      "Stream sauber beendet.", flush=True)
                return 0
            if error.code() == grpc.StatusCode.CANCELLED:
                print("Subskription abgebrochen; Stream geschlossen.", flush=True)
                return 0
            print(rpc_error_text(error, "SubscribeMeasurements"), file=sys.stderr)
            return 1
    return 0


def cmd_subscribe(args: argparse.Namespace) -> int:
    try:
        return asyncio.run(subscribe_async(args))
    except KeyboardInterrupt:
        print("Subskription durch Benutzer abgebrochen (Ctrl+C); Stream geschlossen.")
        return 0


def build_parser(include_shell: bool = True) -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(
        prog="flood_client.py",
        description="Python CLI client for the FloodMonitor gRPC service (unary and server streaming).")
    parser.add_argument("--target", default=DEFAULT_TARGET,
                        help=f"gRPC server address (default: {DEFAULT_TARGET}, env FLOOD_GRPC_TARGET)")
    parser.add_argument("--deadline", type=float, default=5.0,
                        help="deadline in seconds for unary calls (default: 5)")
    sub = parser.add_subparsers(dest="command", required=True)

    stations = sub.add_parser("stations", help="list stations with optional filters")
    stations.add_argument("--river")
    stations.add_argument("--is-active", choices=["true", "false"])
    stations.add_argument("--warning-level", choices=list(WARNING_LEVELS))
    stations.add_argument("--name-contains")
    stations.set_defaults(func=cmd_stations)

    station = sub.add_parser("station", help="show one station")
    station.add_argument("station_id")
    station.set_defaults(func=cmd_station)

    latest = sub.add_parser("latest", help="show the latest measurement of a station")
    latest.add_argument("station_id")
    latest.set_defaults(func=cmd_latest)

    measurements = sub.add_parser("measurements", help="list historical measurements")
    measurements.add_argument("station_id")
    measurements.add_argument("--from", dest="from_iso", type=parse_timestamp,
                              help="inclusive ISO-8601 start timestamp")
    measurements.add_argument("--to", dest="to_iso", type=parse_timestamp,
                              help="inclusive ISO-8601 end timestamp")
    measurements.add_argument("--limit", type=int)
    measurements.add_argument("--warning-level", choices=list(WARNING_LEVELS))
    measurements.set_defaults(func=cmd_measurements)

    alerts = sub.add_parser("alerts", help="show current WARNING/CRITICAL alerts")
    alerts.add_argument("--river")
    alerts.add_argument("--warning-level", choices=list(WARNING_LEVELS))
    alerts.set_defaults(func=cmd_alerts)

    subscribe = sub.add_parser("subscribe", help="stream live measurements")
    subscribe.add_argument("--station", help="filter by station id (omit for all stations)")
    subscribe.add_argument("--warning-level", choices=list(WARNING_LEVELS))
    subscribe.add_argument("--duration", type=float, default=30.0,
                           help="stream deadline in seconds, 0 disables the deadline (default: 30)")
    subscribe.add_argument("--max-messages", type=int, default=None,
                           help="cancel cleanly after this many messages")
    subscribe.set_defaults(func=cmd_subscribe, needs_channel=False)

    if include_shell:
        shell = sub.add_parser("shell", help="interactive mode reusing one gRPC channel")
        shell.set_defaults(func=None, needs_channel=True)
    return parser


def run_shell(args: argparse.Namespace, parser: argparse.ArgumentParser) -> int:
    channel = grpc.insecure_channel(args.target)
    stub = pb_grpc.FloodMonitorServiceStub(channel)
    print(f"FloodMonitor gRPC shell ({args.target}). Befehle: stations, station <id>, latest <id>, "
          "measurements <id> [--limit N], alerts, subscribe ...; 'quit' beendet.")
    try:
        while True:
            try:
                line = input("flood> ").strip()
            except EOFError:
                print()
                break
            if not line:
                continue
            if line in {"quit", "exit"}:
                break
            try:
                tokens = shlex.split(line)
            except ValueError as error:
                print(f"Ungültige Eingabe: {error}")
                continue
            if tokens and tokens[0] == "shell":
                print("shell ist bereits aktiv.")
                continue
            shell_args = parser.parse_args(
                ["--target", args.target, "--deadline", str(args.deadline), *tokens])
            if shell_args.command == "shell":
                continue
            if shell_args.command == "subscribe":
                cmd_subscribe(shell_args)
            else:
                shell_args.func(shell_args, stub)
    finally:
        channel.close()
        print("Kanal geschlossen.")
    return 0


def main(argv: list[str] | None = None) -> int:
    parser = build_parser()
    args = parser.parse_args(argv)
    if args.command == "shell":
        return run_shell(args, parser)
    if args.command == "subscribe":
        return cmd_subscribe(args)
    channel = grpc.insecure_channel(args.target)
    try:
        stub = pb_grpc.FloodMonitorServiceStub(channel)
        return args.func(args, stub)
    finally:
        channel.close()


if __name__ == "__main__":
    raise SystemExit(main())
