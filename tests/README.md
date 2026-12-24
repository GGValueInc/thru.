# Tests

## Übersicht

Alle Proben laufen ohne Gerät in Chromium oder auf der JVM; das APK-Tor vor jeder
Auslieferung ist der gesonderte Emulator-Durchlauf auf dem Prüfstand (Skill
`android-apk-build`). Verträge der Brücke zwischen Oberfläche und Android stehen in
`docs/Bridge_Vertraege.md`.

## Oberfläche (Chromium, ohne Gerät)

`node tests/ui_test.mjs` lädt die echte `android/assets/app.html` in Chromium und spielt
mit einer nachgebauten Android-Brücke (`window.Android`) die Tageskette vom 17.12. durch:
Kette zeichnen, gelbe Sterne, Profilmarkierung, Profilwechsel, Export mit Format und
Spanne, Verknüpfen zweier Fahrten, Ortsverknüpfung, Favorit anlegen.

`node tests/calendar_probe.mjs` prüft das Kalender-Sheet (Stand 24.12.): 14 Zustands-
prüfungen je Viewport in drei Größen — Monatsraster statt Tagesliste, Auswahl,
HEUTE-Sprung (lokales Datum), Hitze in App-Grün, keine Inline-Farben auf der Auswahl.

`node tests/layout_sizes.mjs` läuft in fünf Viewportgrößen durch und fordert, dass der
Inhalt nie über das Dokument hinausläuft (360/393/412/480/600 px).

`node tests/shapes_audit.mjs` gegenprüft Zustandsfarben und Formen gegen die
Designstandards; `node tests/gap_row.mjs` prüft Tageszeilen mit Funklöchern;
`node tests/material_standards.mjs`, `design_settings.mjs` und `design_shots.mjs`
sind Design-Prüfungen beziehungsweise Aufnahmen der Einstellungsflächen. Die
`probe_*.mjs`-Skripte (linkbtn, node, parents) sind Knoten- und Elternelement-Hilfsproben
für die Verknüpfungsfläche.

Voraussetzung für alle: `npm install playwright-core` und ein Chromium (`CHROME_PATH`
setzen, Standard ist der Playwright-Vorrat des Hosts).

Wichtig: `ui_test.mjs` hält die Taktgeber an und schließt die Erststart-Karte. Beides fängt
sonst jeden Klick ab — und genau das ist der Grund, aus dem ein Tippen auf dem Gerät ins
Leere gehen kann.

## Java-Kern (JVM)

`Seg`, `Stays` und `RoadParser` sind frei von Android-Abhängigkeiten und lassen sich mit
javac prüfen: Stillstand mit grober Ortung (15 Minuten, 120 m Genauigkeit ergeben einen
Aufenthalt), Fahrt mit sechs Funklöchern (ergibt eine Zeile), echte Paketdatei
(1460 von 1460 Straßen aus `pack_vilsbiburg.json`). Voraussetzung: JDK 17 im Pfad bzw.
`/home/hermes/opt/jdk17/bin`.
