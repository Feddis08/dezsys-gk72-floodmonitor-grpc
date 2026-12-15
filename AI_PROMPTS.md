# Dokumentation der KI-Unterstützung – GK7.2

Für diese Lösung wurde Hermes Agent (OpenAI-Codex-Chatmodell) zur Implementierung, Dokumentation und Prüfung eingesetzt. Das ist keine Erklärung eigenständiger, ausschließlich manueller Bearbeitung. KI-generierte Änderungen wurden mit automatisierten Tests und echten gRPC-Aufrufen (Python-Client, grpcurl) geprüft. Das persönliche Abgabegespräch und die Abgabe selbst muss der Schüler übernehmen; die Eigenständigkeitserklärung wurde nicht im Namen des Schülers bestätigt.

Die Aufgabe verlangt ausdrücklich die Dokumentation der verwendeten KI-Prompts (Bereich „Vorwiegend erfüllt“). Die folgenden Einträge geben die tatsächlichen Arbeitsaufträge gekürzt wieder; Zugangsdaten, private Umgebungsangaben und nicht fachliche Agentensteuerung sind nicht enthalten.

## Benutzerauftrag

> https://elearning.tgm.ac.at/mod/assign/view.php?id=39103
>
> bitte bei dir einmal programmieren und dann spaeter auf meinen mac ziehen

Der Auftrag umfasste ausdrücklich **nicht** das Hochladen oder Abgeben in Moodle. Es wurde keine Abgabe in Moodle durchgeführt.

## Verwendete technische Arbeitsaufträge

### Analyse der Angabe und Basis

> Lade die Moodle-Aufgabe GK7.2 (MidEng, DEZSYS_GK72_FLOODMONITOR_GRPC) und die zugehörigen Kursinformationen. Prüfe Fälligkeit, Abgabeart, Bewertung und KI-Regeln. Klone das GK7.1-Repository des Schülers als Basis und die Lehrer-HelloWorld-gRPC-Vorlage als technische Referenz. Erhalte die bestehende Spring-Boot-/Gradle-Struktur, Domänenklassen, Service-Schicht, Simulation, Warnregeln und REST-Tests.

### Proto-Vertrag und Build

> Definiere `src/main/proto/flood_monitor.proto` mit `syntax = "proto3"`, Paket `floodmonitor.v1`, `java_package`, `java_multiple_files = true`, `google.protobuf.Timestamp`, den sechs geforderten RPCs, präfixierten Enums mit Nullwert, Presence-Feldern (`optional`) für alle Filter und einem optionalen neuen Feld `name_contains = 4` als Demonstration einer abwärtskompatiblen Vertragsänderung. Integriere die Codegenerierung über das Gradle-Plugin `com.google.protobuf` mit `protoc` und `protoc-gen-grpc-java`, sodass ein Clean-Checkout mit `./gradlew clean build` die Klassen und Stubs automatisch erzeugt.

### Server und Fehlerbehandlung

> Implementiere die gRPC-Serviceklasse durch Delegation an den bestehenden `FloodService`. Ergänze Domäne-↔-Proto-Mapping (inklusive Timestamps und Enums), zentrale Exception-zu-gRPC-Status-Abbildung und einen Server-Interceptor. Validiere Pflicht-IDs, Zeiträume, Limits und Filter; unterscheide weggelassene Filter von Standardwerten. Starte den gRPC-Server mit konfigurierbarem Port (Standard 9090) innerhalb des Spring-Boot-Lebenszyklus und aktiviere Server Reflection.

### Streaming und Ressourcen

> Erweitere die Simulation, sodass jede neu gespeicherte Messung veröffentlicht wird, ohne dass eine Subscription einen zweiten Simulator startet. Implementiere einen thread-sicheren Subscription-Manager mit Filter nach Station und Warnstufe, begrenzter Queue pro Subscription (konfigurierbar), Worker-Thread, serialisierten `onNext`-Aufrufen, sauberer Entfernung bei Client-Abbruch/Deadline und genau einem terminalen Callback. Behandle langsame Konsumenten mit `RESOURCE_EXHAUSTED`.

### Python-Client

> Erstelle einen CLI-Client mit Unterbefehlen für Stationen, Einzelstation, letzte Messung, historische Messungen mit Filtern, Alerts und Live-Subscription. Verwende den generierten Blocking-Stub für Unary-Aufrufe mit endlicher Deadline und den generierten Stub auf einem `grpc.aio`-Channel für die asynchrone Subscription mit Deadline und expliziter Abbruchmöglichkeit. Verwende einen wiederverwendeten Channel, schließe ihn sauber und gib Fehler verständlich aus. Ergänze Shell-Modus, Requirements und Regenerierungsskript.

### Tests und Verifikation

> Schreibe In-Process-gRPC-Integrationstests über generierte Stubs mit fester Uhr und kontrollierter Simulation für alle in Abschnitt 8 geforderten Fälle (Stationen, Fehlerstatus, Zeitraum, Presence, Schwellengrenzen, Limit, leere Liste, Streaming, Filter, Abbruch, Deadline, Mapping) sowie einen Slow-Client-Test. Ergänze Tests für die abwärtskompatible Vertragsänderung. Führe `./gradlew test` und den vollständigen Build aus, starte die Anwendung und prüfe die echten Aufrufe mit dem Python-Client und grpcurl; zeichne die Ausgaben als Transkripte auf.

### Dokumentation

> Aktualisiere README, erstelle eine vollständige gRPC-API-Dokumentation, ein Cheatsheet mit Antworten auf alle Theoriefragen und Quellenangaben (URLs auf Erreichbarkeit prüfen), eine Abnahmeübersicht, eine PDF-Fassung des Cheatsheets und diese Dokumentation der KI-Prompts. Dokumentiere Architektur, Datenmodell, Mapping-/Enum-Konventionen, Simulations- und Warnregeln, Fehlercodes, Streaming-Laufzeit, Deadlines/Abbruch/Ressourcenfreigabe, Vergleich mit REST, Vertragsevolution und tatsächlich aufgetretene Probleme. Bewahre die GK7.1-Dokumente im Archiv.

## Umgang mit Ergebnissen

Die Basis stammt von Felix' GK7.1-Repository `Feddis08/dezsys-gk71-floodmonitor-rest`, das wiederum auf der Lehrervorlage von Thomas Micheler beruht; die Git-Historie bleibt erhalten. Die hello-world-gRPC-Vorlage des Lehrers diente nur als technische Referenz für Plugin-/Versionskonfiguration. Fachliche Quellen der Antworten stehen im Cheatsheet. Alle Transkripte und Testergebnisse beruhen auf der tatsächlichen Ausführung der erzeugten Anwendung in dieser Umgebung; es wurden keine Ausgaben erfunden. Die Anwendung ist eine Übungsanwendung mit simulierten Messwerten und ohne Authentifizierung.
