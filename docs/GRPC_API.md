# gRPC-API – floodmonitor.v1

Vollständige Beschreibung des Vertrags in `src/main/proto/flood_monitor.proto`. Die REST-API bleibt unter `/api/v1` verfügbar und nutzt dieselbe Fachlogik.

## Service

| RPC | Typ | Request | Response | Filter |
|---|---|---|---|---|
| `ListStations` | Unary | `ListStationsRequest` | `ListStationsResponse` | `river`, `is_active`, `warning_level`, `name_contains` |
| `GetStation` | Unary | `GetStationRequest` | `Station` | `station_id` (Pflicht) |
| `GetLatestMeasurement` | Unary | `GetLatestMeasurementRequest` | `Measurement` | `station_id` (Pflicht) |
| `ListMeasurements` | Unary | `ListMeasurementsRequest` | `ListMeasurementsResponse` | `station_id` (Pflicht), `from`, `to`, `limit`, `warning_level` |
| `ListAlerts` | Unary | `ListAlertsRequest` | `ListAlertsResponse` | `river`, `warning_level` |
| `SubscribeMeasurements` | Server-Streaming | `SubscribeMeasurementsRequest` | `stream Measurement` | `station_id` (optional), `warning_level` (optional) |

Standardport: **9090** (`grpc.server.port`). Server Reflection ist aktiv; `grpcurl -plaintext localhost:9090 list` funktioniert.

## Nachrichten

### Station

| Feld | Typ | Bedeutung |
|---|---|---|
| `id` | `string` | Stations-ID, z. B. `ST-001` |
| `name` | `string` | Anzeigename |
| `river` | `string` | Flussname |
| `location` | `Location` | `latitude`, `longitude` in Grad |
| `normal_water_level` | `double` | normaler Wasserstand in cm |
| `warning_water_level` | `double` | Warnschwelle in cm |
| `critical_water_level` | `double` | kritische Schwelle in cm |
| `is_active` | `bool` | Station aktiv |

### Measurement

| Feld | Typ | Bedeutung |
|---|---|---|
| `station_id` | `string` | zugehörige Station |
| `timestamp` | `google.protobuf.Timestamp` | Messzeitpunkt (UTC, Nanosekunden erhalten) |
| `water_level` | `double` | Wasserstand in cm |
| `flow_rate` | `double` | Durchfluss in m³/s |
| `rainfall` | `double` | Niederschlagsrate der letzten Stunde in mm/h |
| `temperature` | `double` | Lufttemperatur in °C |
| `battery_level` | `double` | Akkustand in % |
| `status` | `StationStatus` | technischer Stationsstatus |
| `warning_level` | `WarningLevel` | serverseitig berechnete Warnstufe |

### Enums

```text
StationStatus:  STATION_STATUS_UNSPECIFIED=0, STATION_STATUS_ONLINE=1,
                STATION_STATUS_MAINTENANCE=2, STATION_STATUS_OFFLINE=3
WarningLevel:   WARNING_LEVEL_UNSPECIFIED=0, WARNING_LEVEL_NORMAL=1,
                WARNING_LEVEL_WARNING=2, WARNING_LEVEL_CRITICAL=3,
                WARNING_LEVEL_UNKNOWN=4
```

`WARNING_LEVEL_UNSPECIFIED` bedeutet „kein konkreter Enum-Wert geliefert“ und ist als Filter ungültig. `WARNING_LEVEL_UNKNOWN` ist ein gültiger Domänenzustand (keine ausreichend aktuelle, gültige Messung vorhanden) und kann gefiltert werden.

## Presence-Semantik der Filter

Alle Filter sind im Proto `optional` (bzw. `Timestamp`-Message-Felder), damit „weggelassen“ und „auf Standardwert gesetzt“ unterscheidbar sind:

| Filter | weggelassen | gesetzt |
|---|---|---|
| `river` | kein Flussfilter | exakter Vergleich ohne Groß-/Kleinschreibung; leer/Blank → `INVALID_ARGUMENT` |
| `is_active` | alle Stationen | `true` nur aktive, `false` nur inaktive |
| `warning_level` | kein Warnfilter | konkreter Enum-Wert; `WARNING_LEVEL_UNSPECIFIED` → `INVALID_ARGUMENT` |
| `name_contains` | kein Namensfilter | Teilstring ohne Groß-/Kleinschreibung; leer/Blank → `INVALID_ARGUMENT` |
| `limit` | Standard 100 | 1–1000, sonst `INVALID_ARGUMENT` |
| `from` / `to` | offene Grenze | inklusiv; `from > to` oder ungültiger Timestamp → `INVALID_ARGUMENT` |
| `station_id` (Subscribe) | alle Stationen | existierende Station erforderlich; leer/Blank → `INVALID_ARGUMENT`, unbekannt → `NOT_FOUND` |
| `warning_level` (Subscribe) | alle Warnstufen | nur Messungen mit dieser effektiven Warnstufe |

Weitere Regeln:

- `station_id` bei `GetStation`, `GetLatestMeasurement`, `ListMeasurements` ist Pflicht; leer/Blank → `INVALID_ARGUMENT`.
- Unbekannte Station → `NOT_FOUND`; existierende Station ohne Messung bei `GetLatestMeasurement` → `NOT_FOUND`.
- `ListMeasurements` liefert neueste zuerst, erst filtern, dann `limit` anwenden; leere Trefferliste ist eine gültige Antwort.
- `ListAlerts` liefert pro Station die neueste Messung, wenn ihre effektive Warnstufe `WARNING` oder `CRITICAL` ist und die Messung nicht veraltet ist. Inaktive Stationen, offline/ungültige Werte und veraltete Messungen sind nie Alerts.
- `ListStations` mit `warning_level` filtert nach der aktuellen, serverseitig berechneten Warnstufe.

## Fehlerstatus

Die Abbildung passiert zentral in `GrpcStatusMapper` und wird durch `GrpcExceptionInterceptor` für alle Methoden durchgesetzt. Beschreibungen enthalten keine Stacktraces oder Implementierungsdetails.

| Situation | Status |
|---|---|
| Erfolg | `OK` |
| fehlende Pflicht-ID, ungültige Periode/Filter/Limit/Timestamp | `INVALID_ARGUMENT` |
| Station/Messung nicht gefunden | `NOT_FOUND` |
| Deadline abgelaufen | `DEADLINE_EXCEEDED` |
| Client-Abbruch | `CANCELLED` |
| Server nicht verfügbar / Shutdown | `UNAVAILABLE` |
| zu langsamer Stream-Consumer (Queue voll) | `RESOURCE_EXHAUSTED` |
| unerwarteter Serverfehler | `INTERNAL` |

## Streaming-Laufzeitverhalten

- Validiert Request vollständig **vor** Registrierung des Streams.
- Liefert nur Messungen, die **nach** der Registrierung gespeichert werden; keine Historie wird wiederholt.
- Öffnen einer Subscription startet **keinen** zweiten Simulator; der einzige `SimulationScheduler` erzeugt weiterhin die Messungen.
- Jede Subscription hat eine eigene begrenzte Queue (`grpc.subscription.queue-capacity`, Standard 64) und einen eigenen Worker-Thread. Dadurch werden `onNext`-Aufrufe pro Observer serialisiert.
- Ist die Queue voll, wird die Subscription mit `RESOURCE_EXHAUSTED` beendet (slow-client-Strategie).
- Client-Abbruch oder abgelaufene Deadline entfernt die Subscription, leert die Queue und beendet den Worker.
- Ein terminaler Callback (`onCompleted` oder `onError`) wird pro Stream höchstens einmal gesendet; danach erfolgt kein `onNext` mehr.
- Beim Herunterfahren beenden offene Streams mit `UNAVAILABLE`.

## Beispiele mit grpcurl

```sh
grpcurl -plaintext localhost:9090 list
grpcurl -plaintext localhost:9090 describe floodmonitor.v1.FloodMonitorService
grpcurl -plaintext -d '{"river":"Donau","is_active":true}' \
  localhost:9090 floodmonitor.v1.FloodMonitorService/ListStations
grpcurl -plaintext -d '{"station_id":"ST-001"}' \
  localhost:9090 floodmonitor.v1.FloodMonitorService/GetStation
grpcurl -plaintext -d '{"station_id":"ST-001"}' \
  localhost:9090 floodmonitor.v1.FloodMonitorService/GetLatestMeasurement
grpcurl -plaintext -d '{"station_id":"ST-001","limit":5,"warning_level":"WARNING_LEVEL_WARNING"}' \
  localhost:9090 floodmonitor.v1.FloodMonitorService/ListMeasurements
grpcurl -plaintext -d '{"river":"Donau","warning_level":"WARNING_LEVEL_CRITICAL"}' \
  localhost:9090 floodmonitor.v1.FloodMonitorService/ListAlerts
grpcurl -plaintext -max-time 10 -d '{"station_id":"ST-001"}' \
  localhost:9090 floodmonitor.v1.FloodMonitorService/SubscribeMeasurements
```

Echte Ausgaben stehen in `docs/transcripts/grpcurl-inspection.txt` und den Python-Transkripten.

## Abwärtskompatible Vertragsänderung (Demonstration)

Die erste Version des Vertrags enthielt `ListStationsRequest` mit den Feldern 1–3. Als Demonstration einer abwärtskompatiblen Änderung wurde **Feld 4** ergänzt:

```proto
optional string name_contains = 4;
```

Warum das kompatibel ist:

- Neue, bisher unbenutzte Feldnummer (4); bestehende Nummern und Typen bleiben unverändert.
- Das Feld ist `optional`: Alte Clients, die es nicht setzen, senden weiterhin gültige Nachrichten und erhalten exakt das bisherige Ergebnis.
- Neue Clients können optional nach Namensbestandteil filtern. Der Test `backwardCompatibleContractEvolutionAddsOptionalNameContainsField` prüft beide Verhaltensweisen und die Feldnummer.
- Ein breaking change (Entfernen/Umtypen einer Nummer oder Bedeutung) würde dagegen eine neue Vertragsversion (z. B. Paket `floodmonitor.v2`) oder neue Feldnummern erfordern.

Hinweis zur Nachvollziehbarkeit: Das Projekt wurde für GK7.2 neu auf GK7.1 aufgesetzt; die Änderung ist als Beispiel für Vertragsevotion umgesetzt und getestet, nicht aus einem älteren produktiven Deployment migriert.
