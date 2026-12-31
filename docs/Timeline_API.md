# Timeline Data API

Die App gibt ihren Tagesverlauf schreibgeschützt an andere Apps auf demselben Telefon weiter. Es gibt keinen Server, keinen Token im Netz und keinen Schreibweg: alles läuft über Androids ContentProvider, also über einen Aufruf zwischen zwei Apps auf dem Gerät.

## Was die fremde App braucht

In ihrem `AndroidManifest.xml`:

```xml
<uses-permission android:name="de.ggvalueinc.thru.permission.READ" />
<uses-permission android:name="de.ggvalueinc.thru.permission.READ_VISITS" />
<uses-permission android:name="de.ggvalueinc.thru.permission.READ_TRIPS" />
```

`READ` vergibt Android beim Installieren ohne Dialog; ohne sie ist der Provider für die App nicht erreichbar. `READ_VISITS` und `READ_TRIPS` sind Laufzeit-Berechtigungen: Die App fragt sie beim Start mit `requestPermissions` ab, der Nutzer bestätigt im Systemdialog, und er kann sie jederzeit in den Einstellungen entziehen.

Für rohe Punkte zusätzlich `de.ggvalueinc.thru.permission.READ_SAMPLES`.

## Abfragen

| Adresse | Inhalt | Nötige Rechte |
|---|---|---|
| `content://de.ggvalueinc.thru.provider/visits` | Aufenthalte | `READ_VISITS` |
| `content://de.ggvalueinc.thru.provider/trips` | Wege | `READ_TRIPS` |
| `content://de.ggvalueinc.thru.provider/samples` | Rohpunkte | `READ_SAMPLES` |
| `content://de.ggvalueinc.thru.provider/days` | Tagesübersicht | `READ_VISITS` und `READ_TRIPS` |

Zeitraum über zwei Abfrageparameter, beide als Millisekunden seit 1970: `?from=…&to=…`. Ohne Angabe gelten die letzten 24 Stunden. Der Zeitraum darf höchstens 62 Tage umfassen; größere Abfragen werden abgelehnt, damit der Speicher nicht überläuft.

## Spalten

`visits`: `_id`, `start`, `end`, `duration_ms`, `name`, `kind`, `lat`, `lon`, `steps`

`trips`: `_id`, `start`, `end`, `duration_ms`, `mode`, `distance_m`, `steps`

`samples`: `_id`, `ts`, `lat`, `lon`, `accuracy`, `speed`

`days`: `_id`, `date` (JJJJ-MM-TT), `distance_m`, `steps`, `stops`, `trips`, `first_ms`, `last_ms`

`mode` ist eine von `walk`, `run`, `cycle`, `drive`, `transit` (öffentlicher Verkehr: Start und Ende an zwei Stationen mit gemeinsamer Linie; alle Haltestellen eines Bahnhofs zählen als eine Station; der Hinweis nennt höchstens zwei Linien je Fahrt), `still`, `unknown`. `steps` ist `-1`, solange die App die Schritte nicht aus Health Connect im Zwischenspeicher hat; ein zweiter Aufruf kurz danach liefert dann Zahlen. `name` ist der Name, den die App zeigt — aus dem Kartenpaket, vom Nutzer selbst vergeben oder, bei einem sonst unbenannten Aufenthalt, von der nächsten Station im Umkreis von 50 m (`kind` ist dann `station`).

## Beispiel

```kotlin
val uri = Uri.parse("content://de.ggvalueinc.thru.provider/visits")
    .buildUpon()
    .appendQueryParameter("from", (System.currentTimeMillis() - 86_400_000).toString())
    .appendQueryParameter("to", System.currentTimeMillis().toString())
    .build()

contentResolver.query(uri, null, null, null, null)?.use { c ->
    while (c.moveToNext()) {
        val name = c.getString(c.getColumnIndexOrThrow("name"))
        val start = c.getLong(c.getColumnIndexOrThrow("start"))
        val steps = c.getLong(c.getColumnIndexOrThrow("steps"))
        Log.d("timeline", "$name since $start, $steps steps")
    }
}
```

## Grenzen

Der Provider schreibt nie; `insert`, `update` und `delete` werfen eine Ausnahme. Er braucht keine Netzverbindung, und die App erfährt von jeder Abfrage, weil sie im Protokoll der App auftaucht. Wer die Berechtigung entzieht, bekommt sofort keine Daten mehr — der Provider prüft bei jeder Abfrage.

Noch nicht gebaut: ein Token für Bots außerhalb des Telefons. Das wäre ein eigener lokaler Dienst und kommt erst, wenn der Bedarf konkret ist.
