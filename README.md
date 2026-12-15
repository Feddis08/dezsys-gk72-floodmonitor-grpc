# Hochwassermonitoring – GK7.2 gRPC Framework

Erweiterung der GK7.1-REST-Anwendung um einen gRPC-Dienst mit Protocol Buffers, generierten Java-Servern/Stubs, Server-Streaming und einem Python-CLI-Client. Die bestehende REST-API, der Webclient, die Simulation und die Warnberechnung bleiben erhalten; REST und gRPC teilen sich dieselbe Fachlogik und denselben Speicher.

- Moodle-Aufgabe GK7.2: [MidEng GK7.2 gRPC Framework (Grundlagen)](https://elearning.tgm.ac.at/mod/assign/view.php?id=39103)
- Vorgänger GK7.1: [MidEng GK7.1 REST, OpenAPI and Data Formats](https://elearning.tgm.ac.at/mod/assign/view.php?id=23103)
- Basis-Repository: <https://github.com/Feddis08/dezsys-gk71-floodmonitor-rest> (Git-Historie bleibt erhalten)
- Aktuelle Aufgabe: `DEZSYS_GK72_FLOODMONITOR_GRPC`, Abgabe als Git-Repository (Cheatsheet, Kurzgespräch)

## Projektstruktur

```text
src/main/proto/flood_monitor.proto          Vertrag: Service, Messages, Enums (floodmonitor.v1)
src/main/java/com/example/floodmonitor/
  model/          Domänenklassen Station, Location, Measurement, Enums
  repository/     FloodRepository (Stationsliste, synchronisierte Historie, Kapazitätslimit)
  service/        FloodService, WarningService, SimulationService, SimulationScheduler
  controller/     REST-Controller, XML-Listen, Exception-Handler
  grpc/           GrpcMapper, FloodMonitorGrpcService, SubscriptionManager,
                  GrpcExceptionInterceptor, GrpcStatusMapper, GrpcServerLifecycle
  config/         OpenAPI, Web, Clock
src/main/resources/application.properties  Konfiguration inkl. grpc.server.port=9090
src/test/java/com/example/floodmonitor/    REST- und Logiktests
src/test/java/com/example/floodmonitor/grpc/ In-Process-gRPC-Integrationstests, Mapper-Tests
client/flood_client.py                     Python-CLI-Client (Unary + Async-Streaming)
client/generated/                          generierte Python-Stubs (aus dem .proto)
client/generate_protos.sh                  Regenerierung der Python-Stubs
client/requirements.txt                    grpcio, grpcio-tools
docs/GRPC_API.md                           vollständige gRPC-API-Dokumentation + Inspektionsbeispiele
docs/CHEATSHEET.md / .pdf                  Antworten auf alle 13 Theoriefragen mit Quellen
docs/transcripts/                          echte Konsolen-Transkripte (Client, grpcurl, Abbruch, Deadline)
docs/openapi.json                          statischer OpenAPI-Snapshot (REST)
docs/screenshots/                          Webclient-Screenshots (REST, GK7.1)
docs/archive/                              GK7.1-Dokumente (README, Cheatsheet, Abnahme, AI-Prompts)
AI_PROMPTS.md                              Dokumentation der KI-Unterstützung
tools/create_cheatsheet.py                 Markdown → PDF des Cheatsheets
```

## Voraussetzungen und Start

Voraussetzungen: **JDK 17 oder 21**, beim ersten Build Internet für Gradle und Maven Central. Python **3.10+** nur für den Client. Kein Datenbankserver, keine Zugangsdaten.

```sh
./gradlew test
./gradlew bootRun
```

Standardports:

- REST + Webclient: `http://localhost:8080/`
- Swagger UI: `http://localhost:8080/swagger-ui/index.html`, OpenAPI: `http://localhost:8080/v3/api-docs`
- gRPC: `localhost:9090` (konfigurierbar mit `--grpc.server.port=…`, z. B. `./gradlew bootRun --args='--grpc.server.port=9091'`)

Auf macOS bei mehreren JDKs vorher Java 17 setzen:

```sh
export JAVA_HOME=$(/usr/libexec/java_home -v 17)
export PATH="$JAVA_HOME/bin:$PATH"
```

Ausführbares JAR:

```sh
./gradlew bootJar
java -jar build/libs/floodmonitor-0.0.1-SNAPSHOT.jar --grpc.server.port=9090
```

### Konfiguration

Konfigurationsbeispiel ohne Secrets: [`application-example.properties`](application-example.properties).

```sh
cp application-example.properties application-local.properties
./gradlew bootRun --args='--spring.profiles.active=local'
```

| Eigenschaft | Standard | Bedeutung |
|---|---:|---|
| `server.port` | 8080 | HTTP-Port für REST/Webclient |
| `grpc.server.enabled` | true | gRPC-Server mitstarten (`false` = nur REST) |
| `grpc.server.port` | 9090 | gRPC-Port (0 wählt einen freien Port, z. B. im Test) |
| `grpc.subscription.queue-capacity` | 64 | maximale Pufferlänge pro Streaming-Subscription |
| `simulation.enabled` | true | periodische Simulation ein/aus |
| `simulation.interval` | 10000 | Abstand der Simulationsläufe in ms |
| `measurement.max-age-ms` | 60000 | ab diesem Alter ist eine Messung für aktuelle Warnstufen veraltet (`UNKNOWN`) |
| `history.capacity` | 1000 | gespeicherte Messungen pro Station (1–10000) |

Ist das Simulationsintervall größer als `measurement.max-age-ms`, sind Werte zwischen zwei Läufen zeitweise `UNKNOWN`. Die Konfiguration ist änderbar, ohne Code anzupassen.

### Codegenerierung

Das Gradle-Plugin `com.google.protobuf` ruft `protoc` und `protoc-gen-grpc-java` beim Build auf. Ein frischer Checkout erzeugt Java-Nachrichten, Service-Basisklasse und Stubs automatisch:

```sh
./gradlew clean build
```

Die erzeugten Dateien liegen unter `build/generated/sources/proto/…` und werden nicht eingecheckt. Python-Stubs liegen in `client/generated/` und lassen sich neu erzeugen:

```sh
client/generate_protos.sh
```

## Architektur und Datenmodell

```text
REST Controller (GET /api/v1/...) ─┐
                                   ├─► FloodService ──► FloodRepository (Stationsdaten, Messhistorie)
gRPC FloodMonitorGrpcService ──────┘         │                   ▲
        │ Validierung, Mapper                │ Warnstufen        │ speichern
        │                                    ▼                   │
        │                             WarningService       SimulationService
        │                                                        │  ein Scheduler, ein Simulator
        └─► SubscriptionManager ◄── publish neue Messung ────────┘
GrpcExceptionInterceptor ─► GrpcStatusMapper (Statuscodes)
GrpcServerLifecycle: startet/stoppt gRPC-Server (Port 9090, Reflection)
```

- **Domäne (`model`)**: `Station`, `Location`, `Measurement`, `WarningLevel`, `StationStatus` – unveränderliche Java-Records/Enums, getrennt von Protobuf-Klassen.
- **Repository (`repository`)**: Stationsliste und synchronisierte, nach `Instant` geordnete Messhistorien pro Station mit Kapazitätslimit.
- **Service (`service`)**: Filter, Zeitraum-/Limitvalidierung, Warnstufenberechnung, Statistik, Simulation. REST und gRPC rufen dieselben Methoden auf; der gRPC-Client nutzt nie die REST-API als Zwischenschicht.
- **gRPC-Vertrag**: `src/main/proto/flood_monitor.proto`, Paket `floodmonitor.v1`, `google.protobuf.Timestamp`.
- **Mapper (`grpc/GrpcMapper`)**: einzige Umwandlung Domäne ↔ Protobuf, inklusive Enums und Zeitstempel.
- **gRPC-Implementierung (`grpc/FloodMonitorGrpcService`)**: Request-Validierung, Aufruf des `FloodService`, Aufbau der Antworten; streamt über den `SubscriptionManager`.
- **Fehlerbehandlung**: `GrpcStatusMapper` bildet Ausnahmen auf gRPC-Status ab; `GrpcExceptionInterceptor` setzt das zentral durch und verhindert Stacktraces in Antworten.
- **Client (`client/flood_client.py`)**: Generated Blocking-Stub für Unary; Generated Stub auf `grpc.aio`-Channel für Server-Streaming; Wiederverwendung des Channels, saubere Shutdowns.
- **Tests**: In-Process-gRPC-Server/-Channel über generierte Stubs, feste Uhr, kontrollierbare Simulation.

### Datenmodell

Station: `id`, `name`, `river`, `location {latitude, longitude}`, `normalWaterLevel`, `warningWaterLevel`, `criticalWaterLevel`, `isActive`.

Messung: `stationId`, `timestamp`, `waterLevel` (cm), `flowRate` (m³/s), `rainfall` (mm/h), `temperature` (°C), `batteryLevel` (%), `status` (Enum), `warningLevel` (serverseitig berechnet). Die Startdaten sind simuliert und keine amtlichen Pegelwerte; alle Daten liegen nur im Arbeitsspeicher.

### Enums und Mapping-Konventionen

Proto-Datei nutzt Präfixe und expliziten Nullwert. Domäne bleibt unverändert (`NORMAL`, `WARNING`, `CRITICAL`, `UNKNOWN` bzw. `ONLINE`, `MAINTENANCE`, `OFFLINE`).

| Domäne | Protobuf |
|---|---|
| `WarningLevel.NORMAL` | `WARNING_LEVEL_NORMAL` |
| `WarningLevel.WARNING` | `WARNING_LEVEL_WARNING` |
| `WarningLevel.CRITICAL` | `WARNING_LEVEL_CRITICAL` |
| `WarningLevel.UNKNOWN` | `WARNING_LEVEL_UNKNOWN` |
| `StationStatus.ONLINE` | `STATION_STATUS_ONLINE` |
| `StationStatus.MAINTENANCE` | `STATION_STATUS_MAINTENANCE` |
| `StationStatus.OFFLINE` | `STATION_STATUS_OFFLINE` |

`*_UNSPECIFIED` ist nur der Proto-Nullwert („kein konkreter Wert geliefert“) und wird in Domänenobjekte nicht abgebildet. Als ausdrücklich gesetzter Filter liefert er `INVALID_ARGUMENT`; weggelassene Filter sind über `optional`-Presence unterscheidbar (`hasIsActive()` usw.). Timestamps werden über `getEpochSecond()`/`getNano()` verlustfrei in `Instant` und zurück abgebildet (inklusive Nanosekunden). Alle Filter und Statuscodes sind in [`docs/GRPC_API.md`](docs/GRPC_API.md) beschrieben.

## Simulations- und Warnregeln

Beim Start erhält jede aktive Station zwölf Demo-Messungen im Abstand von zehn Sekunden; die Startstände 260/340/370 cm zeigen NORMAL/WARNING/CRITICAL. Danach läuft der einzige SimulationScheduler (Standard 10 s) und erzeugt pro aktivem, nicht-offline Stationswert eine neue Messung:

```text
Regen = begrenzen(0,94 × vorheriger Regen + Zufall[0,2), 0, 80)
Änderung = begrenzen(0,12 × Regen − 0,4 + Zufall[-0,3;0,3), −3, 5)
Wasserstand = max(0, vorheriger Wasserstand + Änderung)
Durchfluss = 2,2 × Wasserstand
Temperatur = vorherige Temperatur + kleine Änderung, begrenzt auf −30 bis 45 °C
Akku = max(0, vorheriger Akku − 0,02 Prozentpunkte)
```

Wasserstand, Durchfluss, Regen und Temperatur werden auf eine Nachkommastelle gerundet. Akku < 10 % setzt `MAINTENANCE`, Akku 0 % `OFFLINE`. Für inaktive oder ausgefallene Stationen entstehen keine neuen Werte. Nach jedem Speichern wird die neue Messung an den `SubscriptionManager` veröffentlicht; dieser verteilt sie an passende offene Subscriptions. Das Öffnen einer Subscription erzeugt keine Messungen und startet keinen Simulator.

Warnstufe (nur serverseitig, Schwellen inklusive):

| Bedingung | Warnstufe |
|---|---|
| Wasserstand unter Warnschwelle | `NORMAL` |
| Wasserstand ≥ Warnschwelle und < kritische Schwelle | `WARNING` |
| Wasserstand ≥ kritische Schwelle | `CRITICAL` |
| keine gültige/aktuelle Messung, Station inaktiv/offline, Wert in der Zukunft oder älter als `measurement.max-age-ms` | `UNKNOWN` |

Eine Messung ist **veraltet**, wenn ihr Zeitstempel vor `jetzt − measurement.max-age-ms` liegt (Standard 60 s; exakt das Maximalalter ist noch gültig). Historische Abfragen (`ListMeasurements`) bewerten das Alter relativ zur Abfragezeit nicht als Fehler, aktuelle Abfragen (`GetLatestMeasurement`, Stationswarnfilter, Alerts, Subscriptions) prüfen die Aktualität. Clients können die Warnstufe weder vorgeben noch überschreiben. Zusätzliche Regeln (z. B. Niederschlag oder Anstiegsrate) sind nicht implementiert.

## Fehlerbehandlung und Call-Lifecycle

Die Statusabbildung passiert zentral über `GrpcStatusMapper` und wird durch den `GrpcExceptionInterceptor` für jede Methode angewendet (Details in [`docs/GRPC_API.md`](docs/GRPC_API.md)):

| Situation | gRPC-Status |
|---|---|
| fehlende Stations-ID, ungültige Periode/Filter/Limit/Timestamp | `INVALID_ARGUMENT` |
| unbekannte Station oder keine Messung vorhanden | `NOT_FOUND` |
| Deadline abgelaufen | `DEADLINE_EXCEEDED` |
| Client-Abbruch | `CANCELLED` |
| zu langsamer Konsument (Queue voll) | `RESOURCE_EXHAUSTED` |
| Dienst nicht verfügbar/Shutdown | `UNAVAILABLE` |
| unerwarteter Fehler | `INTERNAL` (generische Meldung, keine Stacktraces) |

Streaming-Verhalten: Request wird vor der Registrierung validiert; nur danach neu erzeugte Messungen werden geliefert (keine Historie). Jede Subscription besitzt eine begrenzte Queue (Standard 64) und einen Worker-Thread; `onNext` ist dadurch pro Observer serialisiert. Ist die Queue voll, beendet der Server den Stream mit `RESOURCE_EXHAUSTED` (dokumentierte Slow-Client-Strategie) und entfernt die Subscription. Client-Abbruch oder Deadline-Ablauf löst `setOnCancelHandler` aus: Subscription wird entfernt, Queue geleert, Worker beendet. Pro Stream existiert genau ein terminaler Callback (`onCompleted` **oder** `onError`), danach folgt kein `onNext`. Inaktive/offline Stationen lassen eine Subscription offen, liefern aber nichts, bis die Erzeugung wieder startet.

## Python-Client

Einmalig einrichten (Beispiel mit `uv`; eine normale `venv` funktioniert ebenso):

```sh
uv venv .venv-client
uv pip install --python .venv-client/bin/python -r client/requirements.txt
```

Nutzung:

```sh
.venv-client/bin/python client/flood_client.py stations
.venv-client/bin/python client/flood_client.py stations --river Donau --is-active true --name-contains linz
.venv-client/bin/python client/flood_client.py station ST-001
.venv-client/bin/python client/flood_client.py latest ST-001
.venv-client/bin/python client/flood_client.py measurements ST-001 --from 2026-12-15T06:00:00Z --limit 5 --warning-level NORMAL
.venv-client/bin/python client/flood_client.py alerts --river Donau --warning-level WARNING
.venv-client/bin/python client/flood_client.py subscribe --station ST-001 --duration 30 --max-messages 3
.venv-client/bin/python client/flood_client.py shell        # mehrere Befehle über denselben Channel
```

- `--target` (Standard `localhost:9090`, Env `FLOOD_GRPC_TARGET`) wählt den Server.
- `--deadline` (Standard 5 s) ist die endliche Deadline jedes Unary-Aufrufs.
- `subscribe` nutzt den generierten Stub auf einem `grpc.aio`-Channel (asynchrone Callables), eine konfigurierbare Deadline (`--duration`, Standard 30 s, `0` = aus) und expliziten Abbruch per Ctrl+C oder `--max-messages`.
- Der Channel wird pro Prozess einmal erstellt, für alle Aufrufe wiederverwendet (im `shell` über alle Befehle) und im `finally` sauber geschlossen.
- Fehler werden verständlich mit Code und Meldung ausgegeben (z. B. `gRPC error during GetStation: [NOT_FOUND] Station ST-999 not found`), Exit-Code 1.
- Angezeigt werden Stations-ID, ISO-Timestamp, Wasserstand, Durchfluss, Niederschlag, Temperatur, Akku, Status, Warnstufe; Laufzeitfehler wie ungültige Filter erscheinen als lesbare gRPC-Fehlermeldung.

Echte Konsolenausgaben (in dieser Umgebung erzeugt): [`docs/transcripts/unary-client.txt`](docs/transcripts/unary-client.txt), [`filters-errors.txt`](docs/transcripts/filters-errors.txt), [`streaming-client.txt`](docs/transcripts/streaming-client.txt), [`streaming-deadline.txt`](docs/transcripts/streaming-deadline.txt), [`streaming-cancel-sigint.txt`](docs/transcripts/streaming-cancel-sigint.txt), [`shell-session.txt`](docs/transcripts/shell-session.txt), [`grpcurl-inspection.txt`](docs/transcripts/grpcurl-inspection.txt).

## REST-API bleibt verfügbar

Der alte REST-Webclient (`http://localhost:8080/`), JSON/XML und OpenAPI bleiben unverändert. Endpunkte unter `/api/v1`: `GET /stations` (`river`, `isActive`, `warningLevel`), `GET /stations/{id}`, `GET /stations/{id}/measurements/latest`, `GET /stations/{id}/measurements` (`from`, `to`, `limit`, `warningLevel`), `GET /alerts` (`river`, `warningLevel`), `GET /stations/{id}/statistics` (`from`, `to`). JSON ist Standard, XML über `Accept: application/xml`; Fehler sind strukturiert (400/404/405/406/500) und ohne Stacktraces. Die Demo hat keine Authentifizierung und ist read-only; alle Daten sind flüchtig. Details und Beispiele stehen im archivierten GK7.1-README [`docs/archive/GK71-README.md`](docs/archive/GK71-README.md) sowie im OpenAPI-Dokument.

Die REST-Endpunkte und der gRPC-Dienst greifen auf denselben `FloodService` und `FloodRepository` zu; ein paralleler Betrieb ist getestet (REST auf 8080/18080 und gRPC auf 9090/19090). Der gRPC-Client verwendet ausschließlich gRPC, nie REST.

## Tests

```sh
./gradlew test
```

Stand: **62 Tests, 0 Fehler** (12 `FloodLogicTest`, 30 `FloodMonitorApiTest`, 15 `FloodMonitorGrpcIntegrationTest`, 5 `GrpcMapperTest`). Die gRPC-Tests laufen als echte In-Process-Integrationstests über generierte Stubs gegen `InProcessServerBuilder`/`InProcessChannelBuilder` mit fester Uhr und kontrollierter Simulation; nicht nur gegen Service-Methoden direkt.

Abdeckung der geforderten gRPC-Tests:

| Anforderung | Test |
|---|---|
| alle Stationen abrufen | `listStationsReturnsAllStationsAndPreservesFields` |
| existierende Station abrufen / unbekannte → `NOT_FOUND` | `getStationReturnsExistingStationAndUnknownStationIsNotFound` |
| letzte Messung abrufen | `getLatestMeasurementPreservesTimestampStatusAndCalculatedWarning` |
| Messungen nach Zeitraum filtern, leere Trefferliste | `listMeasurementsFiltersByInclusivePeriodLimitWarningAndReturnsEmptyList` |
| `from > to` ablehnen | `listMeasurementsAppliesDefaultLimitAndRejectsInvalidLimitsPeriodsAndIds` |
| weggelassenes `isActive` vs. `false` | `listStationsDistinguishesOmittedIsActiveFromFalseAndFiltersCorrectly` |
| NORMAL/WARNING/CRITICAL inkl. Schwellengrenzen | `warningThresholdBoundariesAndStalenessAreCalculatedServerSide` |
| Standardlimit und Limitbereich ablehnen | `listMeasurementsAppliesDefaultLimitAndRejectsInvalidLimitsPeriodsAndIds` |
| mehrere neue Messungen über Subscription | `subscribeDeliversOnlyNewMeasurementsAndDoesNotStartAnotherSimulator` |
| andere Station/Warnstufe ausgeschlossen | `subscribeExcludesOtherStationsAndOtherWarningLevels` |
| Subscription nach Client-Abbruch entfernt | `clientCancellationRemovesSubscriptionAndServerStaysAvailable` |
| `DEADLINE_EXCEEDED` bei verzögertem Aufruf | `deadlineExceededForDelayedRequestAndExpiredSubscription` |
| Timestamps und Enums beim Mapping erhalten | `GrpcMapperTest` (`preservesTimestampIncludingNanoseconds`, `preservesAllEnumsInBothDirections`) |
| ungültige Filter/IDs mit gRPC-Status | `subscribeRejectsInvalidFiltersWithGrpcStatusCodes`, `listStations...`, `listAlerts...` |
| Slow-Client-Strategie | `slowSubscriberIsTerminatedWithResourceExhausted` |
| abwärtskompatible Vertragsänderung | `backwardCompatibleContractEvolutionAddsOptionalNameContainsField` |

## Backward-kompatible Vertragsänderung

`ListStationsRequest` enthält zusätzlich das optionale Feld `optional string name_contains = 4;`. Neue Feldnummer, `optional`, keine Änderung bestehender Felder: alte Clients, die es nicht senden, bekommen weiterhin alle Stationen wie zuvor; neue Clients filtern nach Namensbestandteil. Der Test prüft beide Verhaltensweisen sowie die Feldnummer 4. Details und Regeln stehen in [`docs/GRPC_API.md`](docs/GRPC_API.md#abwärtskompatible-vertragsänderung-demonstration).

## Vergleich mit der REST-Implementierung (GK7.1)

| Aspekt | REST (GK7.1) | gRPC (GK7.2) |
|---|---|---|
| Vertrag | OpenAPI/Controller, JSON/XML | `.proto` + Codegenerierung, binäres Protobuf |
| Transport | HTTP/1.1 oder HTTP/2, Textformate | HTTP/2, HTTP/2-Trailer, längenpräfixierte Frames |
| Aufrufmodell | ressourcenorientiert, einzelne Anfrage/Antwort | methodenorientiert, Unary + Server-Streaming |
| Streaming | nicht Teil der REST-Aufgabe; Polling nötig | `SubscribeMeasurements` liefert neue Werte sofort |
| Fehler | HTTP 400/404/405/406/500 + JSON/XML-Fehlerobjekt | gRPC-Statuscodes in Trailern, zentral gemappt |
| Deadlines/Abbruch | nicht eingebaut | Deadline + Cancellation als Protokollbestandteil, im Server umgesetzt |
| Browser | direkter jQuery-Webclient | nativ nicht ohne gRPC-Web-Proxy; nicht Schnittstellenziel der Aufgabe |
| Schema-Evolution | OpenAPI manuell gepflegt | Proto-Feldnummernregeln, zusätzliche optionale Felder |
| Gemeinsam | dieselbe Domäne, `FloodService`, `FloodRepository`, Simulation, Warnregeln und Messdaten | dieselbe Basis, keine doppelte Fachlogik |

gRPC ist hier die passendere Wahl für die Live-Überwachung (effiziente periodische Streams, Schema, generierte Stubs, Deadlines); REST bleibt sinnvoll für ad-hoc lesende Abfragen, Browser-Webclient und einfache Inspektion. Eine allgemeine „gRPC ist immer schneller“-Aussage ist falsch; siehe Frage 13 im Cheatsheet.

## Reflexion: tatsächlich aufgetretene Probleme

- `com.google.protobuf.util.Timestamps` liegt in `protobuf-java-util`, nicht in `protobuf-java`; ohne diese Abhängigkeit schlug `GrpcMapper` mit einem Compile-Fehler fehl. Abhängigkeit ergänzt und dadurch Validierung ungültiger Timestamps (`NANOS ≥ 1e9`) korrekt getestet.
- Die generierte Klasse `FloodMonitorServiceGrpc` liegt im `java_package` `com.example.floodmonitor.grpc.proto`, nicht im Paket der handgeschriebenen Serviceklasse; der fehlende Import fiel erst beim Kompilieren auf. Java-Paket, Proto-Paket und handgeschriebene Pakete sind jetzt bewusst getrennt dokumentiert.
- Im Python-Client ist `call.cancel()` auf einem `grpc.aio`-Stream **synchron**, nicht awaitable. Erst ein realer Client-Lauf mit `--max-messages` zeigte den `TypeError`; korrigiert und mit Abbruch-, Deadline- und SIGINT-Transkript erneut geprüft.
- Bei In-Process-Tests mit `.directExecutor()` würde der Server-Handler auf dem aufrufenden Client-Thread laufen; ein echter Deadline-Test wäre dadurch verfälscht. Die Tests verwenden daher Standard-Executoren, sodass Deadlines und Abbrüche real über Threads und Cancellation laufen.
- `SimulationService` hatte einen 3-Argument-Konstruktor, den die bestehenden GK7.1-Tests verwenden. Für den Broadcaster kam ein `@Autowired`-Konstruktor mit 4 Argumenten hinzu; der 3-Argument-Konstruktor bleibt als No-op-Variante erhalten, damit alte Tests und neue Spring-Injektion gleichermaßen funktionieren.
- Beim lokalen Smoke-Test war Port 8080 bereits belegt. Deshalb lief die Anwendung konfiguriert auf `--server.port=18080 --grpc.server.port=19090`; das belegt gleichzeitig die konfigurierbaren Ports.
- Die Presence-Semantik verlangt `optional` in proto3 (bzw. Message-Felder); ein normales `bool is_active` hätte „weggelassen“ nicht von `false` unterschieden. Umgesetzt und mit Filtertests inklusive ausdrücklich gesetztem `WARNING_LEVEL_UNSPECIFIED` → `INVALID_ARGUMENT` abgedeckt.
- Die alte GK7.1-Cheatsheet-PDF wird im Archiv belassen; die neue PDF wird mit `tools/create_cheatsheet.py` aus dem Markdown erzeugt. Alle Quellen-URLs wurden auf Erreichbarkeit geprüft (zwei korrigierte Pfade).
- Die KI-Unterstützung ist offen dokumentiert (`AI_PROMPTS.md`). Diese Reflexion beschreibt beobachtete technische Probleme und behauptet keine manuelle Erfahrung oder ein bereits geführtes Abgabegespräch.

## Dokumente und Abnahme

- [docs/GRPC_API.md](docs/GRPC_API.md) – vollständige API-Dokumentation, Presence, Fehlercodes, Streaming-Laufzeit, grpcurl-Beispiele, Vertragsevolution
- [docs/CHEATSHEET.md](docs/CHEATSHEET.md) / [docs/CHEATSHEET.pdf](docs/CHEATSHEET.pdf) – 13 Theoriefragen mit Quellen
- [docs/transcripts/](docs/transcripts/) – echte Konsolen-Transkripte
- [docs/archive/](docs/archive/) – GK7.1-Dokumente (unverändert als Historie)
- [AI_PROMPTS.md](AI_PROMPTS.md) – dokumentierte KI-Unterstützung
- [application-example.properties](application-example.properties) – Konfigurationsbeispiel ohne Credentials
- REST: `/swagger-ui/index.html`, `/v3/api-docs`, `docs/openapi.json`, `docs/screenshots/`

Abnahme: siehe [`docs/ABNAHME.md`](docs/ABNAHME.md). Das persönliche Abgabegespräch ist durch das Repository nicht ersetzt.
