# Tests

## Oberfläche (Chromium, ohne Gerät)

`node tests/ui_test.mjs` lädt die echte `android/assets/app.html` in Chromium und spielt
mit einer nachgebauten Android-Brücke (`window.Android`) die Tageskette vom 17.12. durch:
Kette zeichnen, gelbe Sterne, Profilmarkierung, Profilwechsel, Export mit Format und
Spanne, Verknüpfen zweier Fahrten, Ortsverknüpfung, Favorit anlegen.

Voraussetzung: `npm install playwright-core` und ein Chromium (`CHROME_PATH` setzen,
Standard ist der Playwright-Vorrat des Hosts).

Wichtig: Der Test hält die Taktgeber an und schließt die Erststart-Karte. Beides fängt
sonst jeden Klick ab — und genau das ist der Grund, aus dem ein Tippen auf dem Gerät ins
Leere gehen kann.

## Java-Kern (JVM)

`Seg`, `Stays` und `RoadParser` sind frei von Android-Abhängigkeiten und lassen sich mit
javac prüfen: Stillstand mit grober Ortung (15 Minuten, 120 m Genauigkeit ergeben einen
Aufenthalt), Fahrt mit sechs Funklöchern (ergibt eine Zeile), echte Paketdatei
(1460 von 1460 Straßen aus `pack_vilsbiburg.json`).
