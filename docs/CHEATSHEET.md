# GK7.2 – gRPC Framework (Cheatsheet)

Maßgeblich: Moodle-Aufgabe GK7.2 (`DEZSYS_GK72_FLOODMONITOR_GRPC`), [Aktivität 39103](https://elearning.tgm.ac.at/mod/assign/view.php?id=39103). Dieses Cheatsheet beantwortet die 13 Theoriefragen mit Quellen und verweist jeweils auf die Umsetzung in diesem Repository.

## Start und Vorführung

```sh
./gradlew test
./gradlew bootRun
# gRPC lauscht auf localhost:9090, REST zusätzlich auf localhost:8080
```

Python-Client (einmalig):

```sh
uv venv .venv-client
uv pip install --python .venv-client/bin/python -r client/requirements.txt
.venv-client/bin/python client/flood_client.py stations
.venv-client/bin/python client/flood_client.py latest ST-001
.venv-client/bin/python client/flood_client.py measurements ST-001 --limit 5
.venv-client/bin/python client/flood_client.py alerts
.venv-client/bin/python client/flood_client.py subscribe --station ST-001 --max-messages 3
```

Inspektion mit Server Reflection:

```sh
grpcurl -plaintext localhost:9090 list
grpcurl -plaintext localhost:9090 describe floodmonitor.v1.FloodMonitorService
grpcurl -plaintext -d '{"station_id":"ST-001"}' localhost:9090 \
  floodmonitor.v1.FloodMonitorService/GetLatestMeasurement
```

Echte Konsolenausgaben: `docs/transcripts/unary-client.txt`, `filters-errors.txt`, `streaming-client.txt`, `streaming-deadline.txt`, `streaming-cancel-sigint.txt`, `shell-session.txt`, `grpcurl-inspection.txt`.

## 1. Was ist gRPC, und wie unterscheidet sich das Kommunikationsmodell von REST?

gRPC ist ein sprach- und plattformunabhängiges Remote-Procedure-Call-Framework von Google. Der Vertrag steht in einer `.proto`-Datei; aus ihr werden Server-Interfaces und Client-Stubs erzeugt. Aufrufe wirken wie lokale Methodenaufrufe, laufen aber über HTTP/2 und übertragen binär serialisierte Protocol-Buffer-Nachrichten. Unterstützt werden Unary, Server-Streaming, Client-Streaming und bidirektionales Streaming sowie Deadlines, Abbruch und Statuscodes.

REST ist ressourcenorientiert (URIs, HTTP-Methoden GET/POST/PUT/DELETE, Statuscodes), meist textbasiert (JSON/XML) und auf einzelne Anfrage-Antwort-Paare ausgelegt. gRPC ist methodenorientiert, schema-basiert, binär und hat Streaming sowie Fristen als feste Bestandteile des Modells. Die REST-API aus GK7.1 bleibt in diesem Projekt parallel verfügbar; beide nutzen denselben `FloodService`, `FloodRepository` und dieselbe Simulation.

Quellen: [gRPC – Introduction](https://grpc.io/docs/what-is-grpc/introduction/), [gRPC – Core concepts](https://grpc.io/docs/what-is-grpc/core-concepts/), [gRPC – Java basics](https://grpc.io/docs/languages/java/basics/).  
Projekt: `src/main/proto/flood_monitor.proto`, `src/main/java/com/example/floodmonitor/grpc/FloodMonitorGrpcService.java`, `src/main/java/com/example/floodmonitor/controller/StationController.java`.

## 2. Welche Rolle spielt HTTP/2 in gRPC?

gRPC nutzt HTTP/2 als Transportprotokoll. HTTP/2 bietet binäres Framing, mehrere unabhängige Streams über eine TCP-Verbindung (Multiplexing), Header-Kompression (HPACK) und Flow Control. gRPC sendet Methodenaufrufe als HTTP/2-POST mit `content-type: application/grpc`, paketiert Nachrichten längenpräfigiert und überträgt den abschließenden Status (`grpc-status`, `grpc-message`) in HTTP/2-Trailern. Ohne Trailer und Multiplexing wären lang laufende Streams und viele parallele Aufrufe über eine Verbindung nicht so sauber abbildbar. Deshalb nutzt die Anwendung `grpc-netty-shaded` und Port 9090.

Quellen: [RFC 9113 – HTTP/2](https://www.rfc-editor.org/rfc/rfc9113.html), [gRPC over HTTP/2 – PROTOCOL-HTTP2](https://github.com/grpc/grpc/blob/master/doc/PROTOCOL-HTTP2.md), [gRPC – Core concepts](https://grpc.io/docs/what-is-grpc/core-concepts/).  
Projekt: `build.gradle` (`grpc-netty-shaded`, `grpc-stub`, `grpc-protobuf`, `protobuf`-Plugin), `application.properties` (`grpc.server.port=9090`).

## 3. Was sind Protocol Buffers, und wozu dient eine `.proto`-Datei?

Protocol Buffers sind ein binäres Serialisierungsformat und eine Interface Definition Language. Die `.proto`-Datei definiert Paket, Nachrichten mit Feldern (Nummer, Typ, Name), Enums, Services und RPCs. `protoc` erzeugt daraus Nachrichtenklassen und Stub-Quellcode. Feldnamen sind nur für Menschen; auf der Leitung zählen Feldnummern und Wire Types. Das Format ist kompakter als JSON/XML, sprachneutral und erlaubt kontrollierte Schema-Evolution.

Dieses Projekt verwendet `syntax = "proto3"`, das Paket `floodmonitor.v1`, `java_package = "com.example.floodmonitor.grpc.proto"`, `java_multiple_files = true`, `google.protobuf.Timestamp` für Zeitpunkte und die Enums `WarningLevel` und `StationStatus` mit Präfix und explizitem Nullwert (`WARNING_LEVEL_UNSPECIFIED`).

Quellen: [Protocol Buffers – Overview](https://protobuf.dev/overview/), [Proto3 Language Guide](https://protobuf.dev/programming-guides/proto3/), [Google Protobuf Style Guide](https://protobuf.dev/programming-guides/style/).  
Projekt: `src/main/proto/flood_monitor.proto`; Integration in `build.gradle` über das Plugin `com.google.protobuf`; ein `./gradlew clean build` erzeugt den Code automatisch.

## 4. Welcher Java-Code wird generiert, und welcher ist selbst zu implementieren?

Generiert werden aus `flood_monitor.proto` die Nachrichtenklassen mit Buildern (z. B. `Station`, `Measurement`, `ListStationsRequest`), die Enums (`WarningLevel`, `StationStatus`), die Service-Basisklasse `FloodMonitorServiceGrpc.FloodMonitorServiceImplBase`, die Client-Stubs (`newBlockingStub`, `newStub`, `newFutureStub`) sowie Descriptor-/Serializer-Code. Die Dateien liegen nach dem Build unter `build/generated/sources/proto/…` und müssen nicht eingecheckt werden.

Selbst implementiert sind die Domänenklassen (`model`), Repository, Service, Simulation und Warnberechnung (`service`), der Mapper `GrpcMapper` (Domäne ↔ Protobuf), die Service-Implementierung `FloodMonitorGrpcService` (Validierung, Delegation, Streaming-Registrierung), `GrpcStatusMapper` und `GrpcExceptionInterceptor` (zentrale Fehlerabbildung), `SubscriptionManager` (Filter, Queue, Worker, Abbruch), `GrpcServerLifecycle`, die Python-CLI, die Tests und die Dokumentation.

Quellen: [gRPC Java – Generated code](https://grpc.io/docs/languages/java/generated-code/), [Protocol Buffers – Java Generated Code](https://protobuf.dev/reference/java/java-generated/).  
Projekt: Verzeichnisse `src/main/java/com/example/floodmonitor/{model,repository,service,grpc}`, `client/flood_client.py`, `src/test/java/.../grpc`.

## 5. Wie unterscheiden sich Unary-, Server-, Client- und Bidirectional-Streaming?

- Unary: ein Request, eine Response (`rpc ListStations(...) returns (ListStationsResponse)`).
- Server-Streaming: ein Request, viele Responses (`rpc SubscribeMeasurements(...) returns (stream Measurement)` in diesem Projekt).
- Client-Streaming: viele Requests, eine Response.
- Bidirectional-Streaming: beide Seiten senden unabhängig voneinander über einen Stream.

In diesem Projekt sind `ListStations`, `GetStation`, `GetLatestMeasurement`, `ListMeasurements`, `ListAlerts` Unary; `SubscribeMeasurements` ist Server-Streaming. Der Python-Client nutzt den generierten Blocking-Stub für Unary-Aufrufe und denselben generierten Stub auf einem `grpc.aio`-Channel für den asynchronen Stream. Client- und Bidirectional-Streaming sind laut Angabe optionale Erweiterungen und bleiben unimplementiert.

Quellen: [gRPC – Core concepts: RPC life cycle](https://grpc.io/docs/what-is-grpc/core-concepts/), [gRPC – Java basics](https://grpc.io/docs/languages/java/basics/).  
Projekt: `FloodMonitorGrpcService.java`, `client/flood_client.py`, `FloodMonitorGrpcIntegrationTest.java`.

## 6. Warum müssen Feldnummern stabil bleiben?

Auf der Leitung identifiziert die Feldnummer das Feld, nicht der Feldname. Wird eine Nummer später mit einem anderen Typ oder einer anderen Bedeutung belegt, können alte Daten falsch dekodiert werden. Deshalb gilt: einmal vergebene Nummern nie wiederverwenden, entfernte Nummern mit `reserved` sperren, neue Felder nur mit neuen, unbenutzten Nummern hinzufügen. Namen dürfen geändert werden, Nummern nicht. Ein Beispiel für eine abwärtskompatible Änderung ist das nachträglich hinzugefügte optionale Feld `name_contains = 4` in `ListStationsRequest`: alte Clients lassen es weg und erhalten das bisherige Verhalten; neue Clients können damit zusätzlich filtern. Der Test `backwardCompatibleContractEvolutionAddsOptionalNameContainsField` belegt beide Fälle.

Quellen: [Proto3 – Field numbers](https://protobuf.dev/programming-guides/proto3/#field-numbers), [Proto3 – Updating a message type](https://protobuf.dev/programming-guides/proto3/#updating), [Protocol Buffers – Best practices](https://protobuf.dev/programming-guides/dos-donts/).  
Projekt: `src/main/proto/flood_monitor.proto` (Feld `name_contains = 4`), `FloodMonitorGrpcIntegrationTest`.

## 7. Wie unterscheiden sich ein weggelassenes Skalarfeld und ein Feld mit Standardwert? Wie wird Presence dargestellt?

In proto3 haben normale Skalarfelder **implizite Presence**: Ein weggelassenes `bool is_active` und ein ausdrücklich auf `false` gesetztes Feld sehen auf der Leitung gleich aus; beides ergibt `false`. Damit ließe sich der Filter „nicht gesetzt = alle Stationen“ nicht von „isActive = false“ unterscheiden. Seit proto3-`optional` (bzw. über Message-Felder oder Wrapper) gibt es **explizite Presence**: Das Feld merkt sich, ob es gesetzt wurde; generierter Java-Code bietet `hasIsActive()`, `hasLimit()`, `hasWarningLevel()` usw.

In diesem Projekt sind alle Filter optional: `optional string river`, `optional bool is_active`, `optional WarningLevel warning_level`, `optional int32 limit`, `optional string name_contains`, `optional string station_id` im Subscribe-Request. `Timestamp from/to` sind Message-Felder und damit ebenfalls presence-fähig. Nicht gesetzte Filter bedeuten „kein Filter“; ein ausdrücklich gesetztes `WARNING_LEVEL_UNSPECIFIED` gilt als ungültiger Filter (`INVALID_ARGUMENT`). Tests prüfen, dass weggelassenes `isActive` alle Stationen liefert, `false` nur inaktive und `true` nur aktive.

Quellen: [Protocol Buffers – Field presence](https://protobuf.dev/programming-guides/field_presence/), [Proto3 – Optional fields](https://protobuf.dev/programming-guides/proto3/#field-presence).  
Projekt: `flood_monitor.proto`, `GrpcMapper.warningFilter`, `FloodMonitorGrpcService`, `FloodMonitorGrpcIntegrationTest.listStationsDistinguishesOmittedIsActiveFromFalseAndFiltersCorrectly`.

## 8. Wie unterscheiden sich gRPC-Statuscodes von HTTP-Statuscodes?

gRPC verwendet eigene, kanonische Statuscodes als Anwendungsresultat des RPCs (u. a. `OK=0`, `CANCELLED=1`, `INVALID_ARGUMENT=3`, `DEADLINE_EXCEEDED=4`, `NOT_FOUND=5`, `PERMISSION_DENIED=7`, `RESOURCE_EXHAUSTED=8`, `UNIMPLEMENTED=12`, `INTERNAL=13`, `UNAVAILABLE=14`, `UNAUTHENTICATED=16`). Sie stehen in Trailern (`grpc-status`, `grpc-message`), während die HTTP-Ebene meist 200 bleibt. Ein einziges Statusmodell gilt für alle Sprachen und Streams, inklusive Deadline und Abbruch. HTTP-Statuscodes beschreiben dagegen die HTTP-Übertragung (200, 400, 404, 405, 406, 500 …).

Dieses Projekt bildet Fehler zentral in `GrpcStatusMapper` ab: fehlende/ungültige Parameter und Perioden → `INVALID_ARGUMENT`, unbekannte Station/fehlende Messung → `NOT_FOUND`, zu langsame Subscriber → `RESOURCE_EXHAUSTED`, Deadlines → `DEADLINE_EXCEEDED`, Abbruch → `CANCELLED`, Serverfehler → `INTERNAL` ohne Stacktrace. Der `GrpcExceptionInterceptor` setzt die Abbildung für alle Methoden durch. Die REST-API behält ihre HTTP-Codes 400/404/405/406/500.

Quellen: [gRPC – Status codes](https://grpc.io/docs/guides/status-codes/), [gRPC – Error handling (Java)](https://grpc.io/docs/languages/java/basics/#error-handling), [gRPC over HTTP/2](https://github.com/grpc/grpc/blob/master/doc/PROTOCOL-HTTP2.md).  
Projekt: `GrpcStatusMapper.java`, `GrpcExceptionInterceptor.java`, `FloodMonitorGrpcIntegrationTest`, `FloodMonitorApiTest.java`.

## 9. Was sind Deadlines und Cancellation, und warum sind sie für lange Streams wichtig?

Eine Deadline ist eine absolute Frist für einen Aufruf, die von Client zu Server propagiert wird. Läuft sie ab, bricht der Aufruf mit `DEADLINE_EXCEEDED` ab und der Server soll die Arbeit beenden. Cancellation beendet einen laufenden Aufruf ausdrücklich vom Client aus (z. B. Ctrl+C oder `cancel()`). Bei lang laufenden Streams verhindern Deadlines und Abbruch, dass Server threads, Puffer und Subscriptions unbegrenzt halten. Der Server muss die Subscription entfernen, Queue und Worker freigeben und darf nach einem terminalen Callback kein weiteres `onNext` mehr senden.

Umgesetzt: Unary-Aufrufe im Python-Client haben eine endliche Deadline (`--deadline`, Standard 5 s). `subscribe` hat eine konfigurierbare Deadline (`--duration`, Standard 30 s, `0` schaltet sie ab) und expliziten Abbruch über Ctrl+C oder `--max-messages`. Der Server erkennt Client-Abbruch/Deadline über `setOnCancelHandler`, entfernt die Subscription sofort, leert die Queue und beendet den Worker. Die Java-Tests prüfen `DEADLINE_EXCEEDED` für einen absichtlich verzögerten Aufruf und eine abgelaufene Subscriptions-Deadline mit anschließend leerer Registry.

Quellen: [gRPC – Deadlines](https://grpc.io/docs/guides/deadlines/), [gRPC – Core concepts: RPC life cycle](https://grpc.io/docs/what-is-grpc/core-concepts/), [gRPC Java – Cancellation](https://grpc.io/docs/languages/java/basics/).  
Projekt: `client/flood_client.py` (`timeout`, `call.cancel()`), `SubscriptionManager.java`, `GrpcExceptionInterceptor.java`, `FloodMonitorGrpcIntegrationTest`.

## 10. Welche Aufgaben haben Channel, Stub und Server-Interceptor?

- **Channel**: lang laufende Verbindung zu einem Ziel (Host/Port), verwaltet HTTP/2-Transport, Verbindungsaufbau und Nebenläufigkeit. Er wird einmal erstellt, für viele Aufrufe wiederverwendet und am Programmende sauber heruntergefahren (`channel.close()`, `ManagedChannel.shutdown()`).
- **Stub**: generierte, typsichere Client-API für einen Service, gebunden an einen Channel. Varianten: Blocking-, Async- und Future-Stub; er serialisiert Requests und deserialisiert Responses.
- **Server-Interceptor**: legt sich um jede Server-Methode und behandelt querschnittliche Aufgaben wie Fehlerabbildung, Authentifizierung, Logging oder Metriken, ohne die Fachlogik zu verändern.

Im Projekt: Der Python-Client erstellt pro Aufruf (bzw. einmal in der `shell`) einen Channel und nutzt ihn für alle Aufrufe weiter; im Java-Test wird ein In-Process-Channel verwendet. Der `GrpcExceptionInterceptor` fängt Ausnahmen aus Service-Implementierungen und schließt den Call mit dem passenden gRPC-Status; registriert wird er in `GrpcServerLifecycle`.

Quellen: [gRPC – Core concepts: Channels and stubs](https://grpc.io/docs/what-is-grpc/core-concepts/), [gRPC Java – Basics](https://grpc.io/docs/languages/java/basics/), [gRPC Java – Interceptors](https://grpc.io/docs/guides/interceptors/).  
Projekt: `GrpcServerLifecycle.java`, `GrpcExceptionInterceptor.java`, `client/flood_client.py`, `GrpcTestSupport.java`.

## 11. Warum konsumiert Browser-JavaScript eine native gRPC-Service nicht genauso wie einen REST-Endpunkt?

Browser-JavaScript kann HTTP/2 nicht auf Frame-Ebene steuern. `fetch`/`XMLHttpRequest` erlauben keine Rohkontrolle über HTTP/2-Streams, Flow Control und Trailer, die gRPC für binäres Framing und den Status in Trailern braucht. Außerdem fehlt die Fähigkeit, beliebige binäre Frames und lange bidirektionale Streams wie ein nativer gRPC-Client zu führen. Deshalb gibt es gRPC-Web: ein eigenes, auf Browser beschränktes Protokoll, das über einen Proxy (klassisch Envoy) in natives gRPC übersetzt wird. REST mit JSON/XML funktioniert dagegen direkt über `fetch`, weshalb der bestehende REST-Webclient aus GK7.1 unverändert bleibt. Diese Aufgabe verlangt keinen Browser-Client.

Quellen: [gRPC – Web](https://grpc.io/docs/platforms/web/), [gRPC-Web – Quick start](https://grpc.io/docs/platforms/web/quickstart/), [gRPC over HTTP/2 – PROTOCOL-HTTP2](https://github.com/grpc/grpc/blob/master/doc/PROTOCOL-HTTP2.md).  
Projekt: `src/main/resources/static/` (bestehender REST-Webclient), `README.md` (Abschnitt Vergleich REST/gRPC).

## 12. Was muss sich ändern, wenn ein neuer RPC hinzugefügt wird?

1. `.proto` erweitern: neuen `rpc` im `service`, dazu passende Request-/Response-Messages mit neuen Feldnummern definieren (kompatibel bleiben: nur neue Nummern, nichts wiederverwenden). 2. Build ausführen (`./gradlew build`): das Protobuf-Plugin erzeugt Basisklasse und Stubs neu; Methode in `FloodMonitorGrpcService` überschreiben und an `FloodService` delegieren. 3. Falls neue Domänen-/Proto-Typen nötig sind: `GrpcMapper` ergänzen und Validierung/Statusabbildung prüfen. 4. Python-Stubs mit `client/generate_protos.sh` neu erzeugen und im CLI ggf. einen Befehl ergänzen. 5. In-Process-Integrationstest hinzufügen, `./gradlew test` und Client-Smoke ausführen. 6. Dokumentation/Cheatsheet aktualisieren. Für eine rein additive Änderung bleibt `floodmonitor.v1` kompatibel; ein breaking change bräuchte ein neues Paket/Version. Die tatsächlich durchgeführte additive Änderung war `optional string name_contains = 4` in `ListStationsRequest`.

Quellen: [gRPC Java – Basics](https://grpc.io/docs/languages/java/basics/), [Proto3 – Updating a message type](https://protobuf.dev/programming-guides/proto3/#updating), [gRPC Java – Generated code](https://grpc.io/docs/languages/java/generated-code/).  
Projekt: `src/main/proto/flood_monitor.proto`, `build.gradle`, `FloodMonitorGrpcService.java`, `client/generate_protos.sh`.

## 13. Ist gRPC immer schneller oder besser geeignet als REST? Welche Arbeitslast und Messbedingungen zählen?

Nein. gRPC ist oft effizienter bei vielen Aufrufen mit kleinen bis mittleren strukturierten Nachrichten (kompaktes Binärformat, HTTP/2-Multiplexing, Header-Kompression), bei Streaming und wenn Codegenerierung und strenge Schemas erwünscht sind. Nachteile können schwerere Tooling-/Proxy-Unterstützung, fehlende native Browser-Unterstützung (gRPC-Web-Proxy nötig), schlechtere Debugbarkeit und fehlende HTTP-Caching-Mechanismen sein. REST/JSON ist einfacher für öffentliche, cachebare, ressourcenorientierte Schnittstellen und überall verfügbar. Die tatsächliche Performance hängt vom Arbeitslastprofil ab (Nachrichtengröße, Aufrufrate, Anzahl paralleler Streams, Latenz/Verlustrate, Wiederverwendung der Verbindung, Serialisierungs-CPU, Proxy, TLS, Lastverteilung) und muss unter gleichen Bedingungen gemessen werden, statt pauschal „gRPC ist schneller“ anzunehmen.

Quellen: [gRPC – FAQ](https://grpc.io/docs/what-is-grpc/faq/), [gRPC – Core concepts](https://grpc.io/docs/what-is-grpc/core-concepts/), [gRPC – Performance best practices](https://grpc.io/docs/guides/performance/).  
Projekt: Vergleich mit der REST-Implementierung aus GK7.1 in `README.md`; gemeinsame Domäne, gemeinsamer `FloodService`, beide Transports parallel aktiv (`http://localhost:8080/api/v1/...` und `localhost:9090`).
