# Bridge-Verträge: Oberfläche ↔ Android (Stand 24.12.2026, vor dem ersten Verschiebeschritt)

Dieses Dokument hält fest, welche Brückenaufrufe die Weboberfläche benutzt, was sie zurückgeben und was sie bei Fehlern tun. Es ist die Grundlage für die schrittweise Entflechtung (B4 in `Befunde_20261224.md`): Jede Verschiebung von Java-Code muss diese Namen und Rückgabeformen unverändert lassen; geprüft wird dagegen nicht der Text, sondern die JSON-Form und die Fehlerzustände.

## Grundsätze, die beim Verschieben gelten

Die Oberfläche erreicht Android ausschließlich über das Objekt `window.Android`, das aus einer statischen Konstante `A` in `app.html` geholt wird. Die Brücke ist `Bridge.java` mit 63 annotierten Methoden; die Annotation steht in zwei Schreibweisen (`@JavascriptInterface` und `@android.webkit.JavascriptInterface`) — beide wirken, aber eine Verschiebung darf keine Annotation verlieren, sonst wird die Methode aus JavaScript unsichtbar. Die Oberfläche fragt Ergebnisse synchron ab und pollt nachfolgend; ein echtes Nachschieben aus Java Richtung Oberfläche gibt es nur für den Fortsetzungsfall (`window.__onResume`, gerufen aus `MainActivity` beim Wiederaufnehmen). Bestehende Namen und JSON-Antworten bleiben unverändert (Flos Vorgabe 24.12.); Eingaben werden an der Brückengrenze geprüft, und Fehler dürfen nicht still als scheinbarer Erfolg zurückkommen.

Der zentrale Zugriffslader der Oberfläche ist der Helfer `read(fn, arg)` in `app.html`: er ruft `A[fn]()`, parst die Antwort als JSON und ersetzt einen Fehlschlag durch das feste Fehlerobjekt mit `date: "—"`, dem Methodennamen im `error`-Feld und leeren Listen — Beispieldaten werden bewusst nicht mehr untergeschoben, stattdessen erscheint die Meldung auf dem Bildschirm. Direkte Aufrufe ohne Parser (z. B. `A.note`, `A.setPlaceName`, `A.prepareTiles`) erwarten reine Textzustände (`"ok"`, `"bad"`, `"noserver"`).

## Rückkanal und Taktgeber

Aus Java wird nur eines nachgeschoben: `window.__onResume&&window.__onResume()` in `MainActivity` (Zwei Aufrufstellen beim Fortsetzen). Alles andere ist Abfrage im Takt von der Oberfläche: Katalog- und Downloadzustand (`refreshCatalog` stößt an, `downloadState` wird nachgefragt), Abgleich-Fortschritt (`syncHealthDays` startet asynchron, `syncProgress` liefert `{done, total, message}` mit `done:-1` als Abschluss-Signal), Kachelindex-Bau (`prepareTiles` stößt an, `tilesState` meldet `building:<id>` oder `idle`). Wer Bereiche verschiebt, muss diese Statusfelder mitnehmen, weil eine neue Klasse sonst in den alten Feldern schreibt und die Abfrage ins Leere läuft.

## Die Brücke nach Fachbereichen

Die Gruppen sind die vorgesehenen Zielzuständigkeiten (Flos Liste 24.12.). „Aufrufer" nennt, wie die Oberfläche die Methode heute benutzt; „—" heißt: keine aktuelle Aufrufstelle in `app.html` (Kandidaten zum späteren Aufräumen, im Verschiebeschritt trotzdem unverändert mitnehmen).

### Aufzeichnung und Berechtigungen (13)

| Aufrufer | Methode | Rückgabe |
|---|---|---|
| direkt | `start()`, `stop()` | `"ok"` oder `"failed: <ExceptionTyp>"` / `"failed"` |
| direkt | `running()` | `boolean` |
| direkt | `setupState()` | Zustands-JSON vom `Setup` (Erlaubnisse, Einrichtung fertig) |
| direkt | `setupDone()`, `setupReset()` | void |
| direkt | `askCore()` | void (Fragt Meldungen, Standort, Bewegungsmelder ab) |
| direkt | `openBackground()`, `openAutostart()` | void (öffnet Systemseiten) |
| direkt | `openSettings()` | `"ok"` oder `"noactivity"` |
| direkt | `home()` | `{lat, lon}` gerundet auf 5 Stellen oder `{}` ohne Ankerpunkt |
| direkt | `note(msg)` | void (Protokollzeile aus der Oberfläche) |
| direkt | `diag()` | Diagnosetext je Zeile |

### Tagesansicht und Zeitachse (10)

| Aufrufer | Methode | Rückgabe |
|---|---|---|
| `read('day')` | `day(date)` | Tageskette-JSON (Kette mit Stops/Wege/Teilstrecken, Totals, `stepsState`, `path`); unparsebares Datum fällt auf `today()`, parsebare aber phantasierte Daten ROLLEN (lenienter Kalender: `2001-02-31` ergibt `2001-03-03`, kein Fehlerobjekt — Emulator-Nachweis 24.12.); Parse-Fehler zeigen das Fehlerobjekt |
| `read('monthSummary')` | `monthSummary(ym)` | `{ym, days:[{d, km, n}], km, active}`; ohne Daten `{}` — Grundlage der Kalender-Heatmap |
| direkt | `today()` | wie `day` für heute |
| — | `days()` | Array historischer Tagesdaten (Aufrufer entfiel mit dem Kalender-Umbau 24.12.) |
| — | `pointCount()` | `int` |
| direkt | `lastPoint()` | `{lat, lon, ts}` oder `{}` (Anker für „Add here“) |
| direkt | `setMode(start, end, mode)` | `"ok"` oder `"badrange"` („auto“ nimmt die Korrektur zurück) |
| — | `autoMode(start, end)` | erkannte Art als Text; `"error: <text>"` |
| — | `clear()` | void |
| — | `dayLabels(year, month, day)` | `{start: Beschluss}` oder `{}` (Marken des Tages) |

### Health Connect (5)

| Aufrufer | Methode | Rückgabe |
|---|---|---|
| direkt im Abgleichstakt | `stepsState()` | `"ok"`, `"denied"`, `"unavailable"` oder `"error"` |
| direkt | `syncHealthDays()` | Hinweistext (`"Pulling N day(s)…"`, `"No days with data yet."`, Freigabehinweis); startet die Nachzügler-Schleife asynchron |
| gepolllt | `syncProgress()` | `{done, total, message}`; `done:-1` = abgeschlossen |
| direkt | `clearSyncMessage()` | void |
| direkt | `requestSteps()` | `"ok"`, `"noactivity"`, `"unavailable"` oder `"missing"` (Freigabefläche fehlt) |

### Orte und Verknüpfungen (11)

| Aufrufer | Methode | Rückgabe |
|---|---|---|
| direkt | `suggest(lat, lon)` | Vorschlags-Array, eigene Namen plus Paketorte im Umkreis 300 m, nach Entfernung sortiert |
| direkt | `setPlaceName(lat, lon, name)` | `"ok"` oder `"bad"`; leerer Name nimmt die Benennung zurück |
| direkt | `favoritesJson()` | Array der Lieblingsorte mit 7-Tage-Statistik, `[]` ohne Favoriten |
| direkt | `addFavorite(name, lat, lon, radius)` | ID als Text |
| direkt | `delFavorite(id)` | void |
| — | `setLabel(start, end, kind, verdict, note, lat, lon)` | Trainingsmarke setzen/löschen (leerer Beschluss löscht; nur Testphase) |
| direkt | `linkLegs(aStart, bStart)`, `linkStops(aStart, bStart)` | `"ok"` oder `"bad"` |
| — | `unlinkLegs(aStart, bStart)`, `unlinkStops(aStart, bStart)` | `"ok"` oder `"bad"` |

### Kartenpakete (11)

| Aufrufer | Methode | Rückgabe |
|---|---|---|
| direkt | `packs()` | Liste der bekannten Gebiete (eingebaut + heruntergeladen, aus `Packs`) |
| direkt | `catalog()` | Katalog-JSON aus dem `Fetcher`-Zwischenspeicher |
| direkt | `packData(id)` | Paketinhalt; `{error:"too_large", id, mb}` bei Übergöße |
| direkt | `packRoads(lat0, lon0, lat1, lon1)` | Straßen im Ausschnitt über den Kachelindex (`Tiles.roads`) |
| direkt | `packTiles(id)` | `"1"`/`"0"` (Kachelindex fertig?) |
| direkt | `prepareTiles(id)` | `"ready"`, `"busy:<id>”`, sonst Baustart-Hinweis |
| — | `tilesState()` | `"building:<id>"` oder `"idle"` |
| direkt | `deletePack(id)` | `"ok"`, `"no"`, `"builtin"` (eingebaute Pakete sind löschfest) |
| direkt | `refreshCatalog()` | `"started"` oder `"noserver"` |
| direkt | `downloadPack(id)` | `"ok"` oder `"noserver"` |
| gepolllt | `downloadState()` | Zustands-JSON des `Fetchers` |

### Export und Import (8)

| Aufrufer | Methode | Rückgabe |
|---|---|---|
| direkt | `exportRange(format, from, days)`, `exportDay(format)` | void (Android-Teilen-Dialog mit echter Datei; Abbruch bei fehlender Activity still — s. unten) |
| direkt | `backup()` | void (komplette `timeline.db` als Datei teilen) |
| direkt | `importFiles()` | void (Import der Tagesexporte der alten App) |
| direkt | `shareLog(range)` | void (Protokoll als Textdatei teilen) |
| direkt | `clearLog()` | void |
| — | `logTail(bytes)`, `logRange(range)` | Protokolltext (Prüfhilfe am Gerät, kein UI-Aufruf heute) |

### Profil (2)

| Aufrufer | Methode | Rückgabe |
|---|---|---|
| direkt | `getProfile()` / `setProfile(name)` | Profil-JSON bzw. void (`sparsam`, `normal`, `genau`) |

## Fehler-Konventionen heute

Drei Muster sind im Spiel und bleiben unverändert. Erstens das Fehlerobjekt des Zugriffs-Laders: schlägt der Aufruf oder das JSON-Parsen fehl, liefert `read()` das leere Tagesgerüst mit `date: "—"` und dem Fehlertext im `error`-Feld, zusätzlich schreibt `say(...)` eine Protokollzeile (`note`). Zweitens kurze Zustandsstrings (`"ok"`, `"bad"`, `"badrange"`, `"noserver"`, `"unavailable"`, `"noactivity"`, `"missing"`, `"builtin"`), die die Oberfläche zeichenweise vergleicht. Drittens JSON handgebaut in Java-Strings: Beachte bei der Übernahme `syncProgress` und `home`: Nachrichten dort gehen durch `replace("\"", "'")`, bevor sie interpoliert werden — die Erzeugung ist fragil (Anführungszeichen, Zahlen ohne Typprüfung). Für die Verschiebung gilt das Format als Vertrag; einen sauberen JSON-Bau kann ein späterer Schritt anbieten, solange die Form identisch bleibt.

Eine stillschweigende Leere existiert bei den Exportmethoden: fehlt beim Aufruf eine Activity, kehrt `exportDay/exportRange/backup/importFiles/shareLog` ohne Meldung zurück (nur ein `return` im Fallunterschied). Die Oberfläche kann das nicht unterscheiden von Erfolg — beim Verschieben dokumentieren, nicht umbauen.

## Testnetz als Sicherheitsnetz (bestehend, lauffähig)

Auf dem Hermes-Host laufen diese Proben ohne Gerät (Voraussetzung: `npm install playwright-core`, Chromium aus dem Playwright-Vorrat, bei Bedarf `CHROME_PATH`):

| Probe | Deckt ab |
|---|---|
| `tests/ui_test.mjs` | Tageskette 17.12. mit Stub-Brücke: zeichnen, Sterne, Profilwechsel, Export mit Format/Spanne, Verknüpfen, Favorit |
| `tests/calendar_probe.mjs` | Kalender-Sheet (neu 24.12.): 14 Zustandsprüfungen × 3 Viewports, Auswahl, HEUTE-Sprung, Hitze-Farben |
| `tests/layout_sizes.mjs` | Überlauf-Freiheit in fünf Viewportgrößen |
| `tests/shapes_audit.mjs` | Zustandsfarben/Formen gegen Designstandards |
| `tests/gap_row.mjs` | Tageszeilen mit Funklöchern |
| `tests/material_standards.mjs`, `design_settings.mjs`, `design_shots.mjs` | Design-Prüfungen und Aufnahmen der Einstellungsflächen |
| `tests/probe_linkbtn.mjs`, `probe_node.mjs`, `probe_parents.mjs`, `probe_node`, `probe_parents` | Knoten-/Eltern-Hilfsproben für die Verknüpfungsfläche |

JVM-Kern: `tests/java/LinkTest.java` kompiliert `Seg`, `Stays` und `RoadParser` ohne Android (`javac --release 8`), Stillstand aus grober Ortung, Fahrt mit sechs Funklöchern, echte Paketdatei (1460 Straßen aus `pack_vilsbiburg.json`). Das APK-Tor vor jeder Auslieferung läuft gesondert im Emulator auf dem Prüfstand (Skill `android-apk-build`); Voraussetzung dort: laufender Emulator, Installation, Sichtdurchlauf.

## Fehlende Abdeckung = gezielte Ergänzungen für den ersten Verschiebeschritt

Flos drei Wunschfälle sind heute nicht durch Proben abgedeckt und fallen mit der ersten Extraktion an:

1. Ungültige Ortsdaten: `setPlaceName` mit leerem Namen (Rücknahme), nicht-parsebaren Koordinaten und Radiusgrenzen; `suggest` ohne installiertes Paket (nur Eigennamen).
2. Fehlendes Kartenpaket: `packTiles`/`packRoads`/`packData` für eine nicht installierte ID, `downloadState` ohne eingerichteten Server (`noserver`), `deletePack` auf eingebautem Paket (`builtin`).
3. Fehlender Health-Connect-Zugriff: `stepsState()` nach Ablehnung, `syncHealthDays()` im gesperrten Zustand, `syncProgress()` im `done:-1`-Abschluss.

Die ersten beiden Fällen lassen sich als JVM-Nachbau gegen `Packs`/`Places` prüfen, der dritte braucht einen Stub der Health-Abfrage. Sie dienen als Vorher/Nachher-Vergleich der Kartenpaket-Extraktion (Flos Schritt 3), nicht als eigenes Projekt.

## Fertig-Kriterium von Schritt 1

Dieses Dokument plus erweiterte `tests/README.md` halten den Verstandenen Stand fest; die drei gezielten Proben kommen mit dem ersten Extraktionsschritt. Erst mit diesen beiden Blättern gilt das Sicherheitsnetz als erfasst — der nächste Schritt (CSS auslagern, ohne Styles zu ändern) darf danach laufen.
