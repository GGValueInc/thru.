# OSM-Extrakte (Quellenmaterial der thru-Kartenpipeline)

Was: Geofabrik-Regionalauszüge (*.osm.pbf) plus osm-hamburg.cache (osmium-Arbeitscache), geladen am 14.12.2026
(Franken 23.12.; Schwaben, Oberbayern und Oberpfalz 31.12.2026).

Wofür: Roher Eingabestoff für `tools/build_pack_pbf.py` — daraus entstehen die
Kartenpakete in `packs/`. Das Werkzeug nimmt die PBF-Datei als Argument (`--pbf …`).

Warum hier und nicht in .hermes/tmp: .hermes/tmp ist Scratch (Sitzungsabfall) und
wird geräumt; das Kartenquellmaterial gehört zum Projekt. Der Ordner ist via
.gitignore (`data/`) vom Git ausgeschlossen — die binären Auszüge landen nicht im
Repo, die erzeugten Pakete bleiben committet.

Quelle/nachladen: https://download.geofabrik.de/europe/germany/<region>-latest.osm.pbf
(bayerische Bezirke: https://download.geofabrik.de/europe/germany/bayern/<bezirk>-latest.osm.pbf).
Versionen schneiden zu, wenn die erzeugten Assets nachgefahren werden.

## Betriebsumgebung (Stand 22.12.2026)

Die Werkzeuge laufen im Projekt-Venv `.venv-tools` (Python 3.13, via uv) — das
Systempython hat keine `osmium`-Bindung. Achtung: Auf PyPI heißt das Paket
`osmium`; der frühere Name `pyosmium` wurde zurückgezogen (404, keine Version
mehr). Nachladen:
    ~/.hermes/bin/uv venv --python 3.13 .venv-tools
    ~/.hermes/bin/uv pip install --python .venv-tools/bin/python --index-url https://pypi.org/simple/ osmium

Aufrufmuster Pack-Bau (Ausgabe = Ordner):
    .venv-tools/bin/python tools/build_pack_pbf.py \
      --pbf data/osm/schwaben.osm.pbf --id schwaben --name Schwaben \
      --level state --parent Bayern --bbox 47.25,9.55,49.05,11.35 --out packs

Das Rechteck muss den ganzen Bezirk enthalten, denn die Stationsliste
(`tools/build_stations.py`) wird danach geschnitten.
