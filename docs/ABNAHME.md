# Abnahmeübersicht GK7.2

Maßgeblich ist die Moodle-Aufgabe GK7.2 (`DEZSYS_GK72_FLOODMONITOR_GRPC`), [Aktivität 39103](https://elearning.tgm.ac.at/mod/assign/view.php?id=39103). Fällig: Mittwoch, 23. Dezember 2026, 17:00. Abgabeformat: Git-Repository, Cheatsheet und kurzes Abgabegespräch.

## Pflichtanforderungen („überwiegend erfüllt“)

| Anforderung | Nachweis im Projekt |
|---|---|
| Build-integrierte Erzeugung von Protobuf-Klassen und gRPC-Stubs | `build.gradle` (`com.google.protobuf` 0.9.5, `protoc` 3.25.8, `grpc` 1.70.0), `src/main/proto/flood_monitor.proto`, Clean-Build getestet |
| Mindestens drei Monitoring-Stationen und regelbasierte Simulation | `FloodRepository`, `SimulationService`, `FloodLogicTest`, Startdaten ST-001..ST-003 |
| Alle Unary-RPCs aus Abschnitt 4 | `FloodMonitorGrpcService`: `ListStations`, `GetStation`, `GetLatestMeasurement`, `ListMeasurements`, `ListAlerts`; Integrationstests |
| Funktionale Live-Subscription für eine Station | `SubscribeMeasurements` + `SubscriptionManager`; Tests und Client-Transkript `streaming-client.txt` |
| Python-Client mit Unary und Streaming | `client/flood_client.py`, `client/generated/`; Transkripte `unary-client.txt`, `streaming-client.txt`, `streaming-cancel-sigint.txt`, `streaming-deadline.txt` |
| Basisvalidierung `INVALID_ARGUMENT`/`NOT_FOUND` | `GrpcServiceException`, `GrpcStatusMapper`, `GrpcExceptionInterceptor`; Tests und `filters-errors.txt` |
| Automatisierte Tests für Stationen, Warnberechnung, Stream-Lieferung | `FloodMonitorGrpcIntegrationTest`, `GrpcMapperTest`, `FloodLogicTest`, `FloodMonitorApiTest`; 62 Tests grün |
| Antworten auf die Theoriefragen mit Quellen | `docs/CHEATSHEET.md` und `docs/CHEATSHEET.pdf` (13 Fragen, Quellen-URLs geprüft) |
| Dokumentation der KI-Prompts | `AI_PROMPTS.md` |

## Anforderungen („zur Gänze erfüllt“)

| Anforderung | Nachweis im Projekt |
|---|---|
| Alle geforderten Filter und Presence-Semantik | `optional`-Felder im Proto; `hasIsActive`/`hasLimit`/`hasWarningLevel`; Tests für weggelassen vs. `false`, `UNSPECIFIED`-Filter → `INVALID_ARGUMENT`; `docs/GRPC_API.md` |
| Robustes Cancel-, Subscription-Cleanup- und Slow-Client-Verhalten | `SubscriptionManager` (begrenzte Queue, Worker, `setOnCancelHandler`, `RESOURCE_EXHAUSTED`); Tests `clientCancellationRemovesSubscription...`, `slowSubscriberIsTerminatedWithResourceExhausted`, Deadline-Test; Client-Transkripte |
| Sinnvolle Deadlines und konsistente Fehlerbehandlung | endliche Deadlines im Python-Client (`--deadline` für Unary, `--duration` und Ctrl+C für Streaming); zentraler `GrpcExceptionInterceptor` + `GrpcStatusMapper`; Status-Tests |
| Vollständige Pflichttestabdeckung aus Abschnitt 9 | Matrix in `README.md` und Testnamen in `FloodMonitorGrpcIntegrationTest`/`GrpcMapperTest` |
| Saubere Trennung Domäne/Transport/Mapping | Pakete `model`, `repository`, `service`, `grpc`, `grpc.proto`; `GrpcMapper`; Architekturdiagramm im README |
| Vollständige API-Dokumentation und Inspektionsbeispiele | `docs/GRPC_API.md`, Server Reflection, `docs/transcripts/grpcurl-inspection.txt`, Python-Client |
| Nachweis einer abwärtskompatiblen Vertragsänderung | `optional string name_contains = 4` in `ListStationsRequest`, Test `backwardCompatibleContractEvolutionAddsOptionalNameContainsField`, Abschnitt in `docs/GRPC_API.md` und README |
| Begründeter Vergleich mit der REST-Implementierung | Abschnitt „Vergleich mit der REST-Implementierung“ in `README.md`, Frage 13 im Cheatsheet |

## Abgabebestandteile

| Bestandteil | Ort |
|---|---|
| vollständiger Quellcode inkl. handgeschriebener Teile | `src/main/java`, `client/flood_client.py` |
| `.proto`-Dateien | `src/main/proto/flood_monitor.proto` |
| Build-Konfiguration mit automatischer Codegenerierung | `build.gradle`, `gradlew`, `gradle/wrapper/`, `settings.gradle` |
| README, Architektur, Datenmodell, Mapping/Enums, Simulation/Warnregeln, Start, Beispiele, Deadlines/Cancel/Cleanup, REST-Vergleich, Reflexion | `README.md`, `docs/GRPC_API.md` |
| Konfigurationsbeispiele ohne Credentials | `application-example.properties`, `src/main/resources/application.properties` |
| automatisierte Tests | `src/test/java/...` (62 Tests) |
| Screenshots/Konsolentranskripte | `docs/transcripts/*`, `docs/screenshots/*` (REST) |
| Cheatsheet mit Quellen | `docs/CHEATSHEET.md`, `docs/CHEATSHEET.pdf` |
| dokumentierte KI-Prompts | `AI_PROMPTS.md` |

## Nicht Teil des Umfangs / offen

- Client-Streaming und bidirektionales Streaming sind laut Angabe optionale Erweiterungen und nicht implementiert.
- Ein Browser-Client für gRPC ist laut Angabe nicht erforderlich; der bestehende REST-Webclient bleibt verfügbar.
- Authentifizierung/Autorisierung (`UNAUTHENTICATED`/`PERMISSION_DENIED`) ist nicht implementiert; die Demo ist öffentlich und schreibgeschützt.
- Das persönliche Abgabegespräch ist durch das Repository nicht ersetzt; die Abgabe in Moodle und die Eigenständigkeitserklärung bleiben beim Schüler.
