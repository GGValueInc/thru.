# OSM-Extrakte (Quellenmaterial der thru-Kartenpipeline)

Was: Geofabrik-Regionalauszüge (*.osm.pbf) plus osm-hamburg.cache (osmium-Arbeitscache), geladen am 14.12.2026.

Wofür: Roher Eingabestoff für `tools/gen_map_asset.py`, `tools/gen_places_asset.py`,
`tools/build_pack_pbf.py` und `tools/make_pack.py` — daraus entstehen die in der App
verbauten Assets (`assets/map_<name>.js` mit MAPDATA und die Places-Stoffe). Die
Werkzeuge nehmen die PBF-Datei als Argument (`--pbf …`); es gibt keinen Codepfad
auf die alten tmp-Standorte.

Warum hier und nicht in .hermes/tmp: .hermes/tmp ist Scratch (Sitzungsabfall) und
wird geräumt; das Kartenquellmaterial gehört zum Projekt. Der Ordner ist via
.gitignore (`data/`) vom Git ausgeschlossen — die binären Auszüge landen nicht im
Repo, die erzeugten Assets bleiben committet.

Quelle/nachladen: https://download.geofabrik.de/europe/germany/<region>-latest.osm.pbf
(Außer niederbayern: https://download.geofabrik.de/europe/germany/bayern/<subregion>.html-Ablage).
Versionen schneiden zu, wenn die erzeugten Assets nachgefahren werden.

## Betriebsumgebung (Stand 22.12.2026)

Die Werkzeuge laufen im Projekt-Venv `.venv-tools` (Python 3.13, via uv) — das
Systempython hat keine `osmium`-Bindung. Achtung: Auf PyPI heißt das Paket
`osmium`; der frühere Name `pyosmium` wurde zurückgezogen (404, keine Version
mehr). Nachladen:
    ~/.hermes/bin/uv venv --python 3.13 .venv-tools
    ~/.hermes/bin/uv pip install --python .venv-tools/bin/python --index-url https://pypi.org/simple/ osmium

Aufrufmuster Pack-Bau:
    .venv-tools/bin/python tools/build_pack_pbf.py \
      --pbf data/osm/niederbayern.osm.pbf --id vilsbiburg --name 'Vilsbiburg' \
      --level city --bbox 48.395,12.275,48.505,12.44 --out assets    (Ausgabe = Ordner!)

Beweislauf 22.12.2026: Aus dem verschobenen Auszug entstand funktionsfähig ein
Pack (88.330 Straßen, 18.092 Orte). Das in der App verbauten
`android/assets/pack_vilsbiburg.json` (129 KB, Stand 14.12.) ist deutlich
kleiner als der Beweisausstoß — vor einer echten Neuerzeugung erst klären,
welche Werkzeug-/Datenrevision das verbauten Pack gebaut hat, und das Ergebnis
im Emulator prüfen, bevor es in die App wandert.
