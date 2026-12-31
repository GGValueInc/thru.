package de.ggvalueinc.thru;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;
import org.maplibre.android.MapLibre;
import org.maplibre.android.camera.CameraUpdateFactory;
import org.maplibre.android.geometry.LatLng;
import org.maplibre.android.geometry.LatLngBounds;
import org.maplibre.android.maps.MapLibreMap;
import org.maplibre.android.maps.MapLibreMapOptions;
import org.maplibre.android.maps.MapView;
import org.maplibre.android.maps.Style;
import org.maplibre.android.style.sources.GeoJsonSource;
import org.maplibre.geojson.Feature;
import org.maplibre.geojson.FeatureCollection;
import org.maplibre.geojson.LineString;
import org.maplibre.geojson.Point;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The native map: base map from the bundled PMTiles extract, roads of the installed map
 * packages for everything outside of it, and the day's track on top. No network.
 */
final class MapController implements MapPort {

    private static final double MIN_ZOOM = 7, MAX_ZOOM = 18, LOCATE_ZOOM = 14;
    /** Shortest edge a fitted day shows, in degrees of latitude (about 1.1 km). */
    private static final double MIN_SPAN = 0.010;
    private static final int MAX_ROADS = 6000;
    private static final long INLINE_PACK = 2 * 1048576;
    /** By mode code, see {@code Bridge.modeCode}. */
    private static final String[] COLORS =
            {"#5B6675", "#5BE49B", "#F2C14E", "#56CCF2", "#B08BFF", "#6B7683", "#F48FB1"};

    private final Context ctx;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    /** Whole small packages, parsed once. Worker thread only. */
    private final Map<String, JSONArray> inline = new HashMap<>();

    final MapView view;
    private MapStage stage;
    private MapLibreMap map;
    private Style style;

    private final List<double[]> path = new ArrayList<>();
    /** Stations of the day's transit rides, {lat, lon}. */
    private final List<double[]> stations = new ArrayList<>();
    private final List<String> sources = new ArrayList<>();
    private double[] home;
    private String sourceKey;
    private boolean fitPending, fittedToPath;
    private volatile int roadRequest;

    MapController(Context c) {
        ctx = c.getApplicationContext();
        MapLibre.getInstance(ctx);
        // Base map tiles come from OpenFreeMap (style-online.json). Connected state is
        // fixed to true so MapLibre fetches them; ACCESS_NETWORK_STATE is not requested.
        MapLibre.setConnected(true);
        view = new MapView(c, MapLibreMapOptions.createFromAttributes(c)
                .textureMode(true)             // moves with the page like any other view
                .logoEnabled(false)
                .attributionEnabled(false));   // the page shows the OpenStreetMap credit
    }

    void attach(MapStage s) {
        stage = s;
    }

    void onCreate() {
        view.onCreate(null);
        view.getMapAsync(m -> {
            map = m;
            m.setMinZoomPreference(MIN_ZOOM);
            m.setMaxZoomPreference(MAX_ZOOM);
            m.getUiSettings().setRotateGesturesEnabled(false);
            m.getUiSettings().setTiltGesturesEnabled(false);
            m.getUiSettings().setCompassEnabled(false);
            // A double tap returns to the day (MapStage), it does not zoom.
            m.getUiSettings().setDoubleTapGesturesEnabled(false);
            m.getUiSettings().setQuickZoomGesturesEnabled(false);
            m.addOnCameraIdleListener(this::loadRoads);
            chooseBaseStyle(m);
        });
    }

    /**
     * Online basemap from OpenFreeMap when the server answers within a few seconds;
     * otherwise the world extract in the package (zoom 0 to 4, same schema).
     * The check runs off the UI thread, the style is applied on it.
     */
    private void chooseBaseStyle(MapLibreMap m) {
        new Thread(() -> {
            boolean online = reachable();
            String json;
            try {
                json = online ? assetText("map/style-online.json") : offlineStyleJson();
            } catch (Exception e) {
                Log.w("MAP", "style failed: " + e);
                return;
            }
            Log.w("MAP", "basemap " + (online ? "online (OpenFreeMap)" : "offline (world extract)"));
            view.post(() -> m.setStyle(new Style.Builder().fromJson(json), loaded -> {
                style = loaded;
                drawTrack();
                fitIfPending();
                loadRoads();
            }));
        }, "basemap").start();
    }

    private boolean reachable() {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL("https://tiles.openfreemap.org/planet").openConnection();
            c.setConnectTimeout(4000);
            c.setReadTimeout(4000);
            c.setRequestProperty("User-Agent", "de.ggvalueinc.thru/0.29");
            return c.getResponseCode() == 200;
        } catch (Exception e) {
            return false;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    private String assetText(String path) throws Exception {
        try (InputStream in = ctx.getAssets().open(path)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            copy(in, out);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    /** The extract has to be a plain file for pmtiles://file://; copied once per install. */
    private String offlineStyleJson() throws Exception {
        long installed = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0).lastUpdateTime;
        File file = new File(ctx.getFilesDir(), "world-" + installed + ".pmtiles");
        if (!file.exists()) {
            File[] old = ctx.getFilesDir().listFiles((dir, n) -> n.startsWith("world-"));
            if (old != null) for (File f : old) f.delete();
            File tmp = new File(file.getPath() + ".tmp");
            try (InputStream in = ctx.getAssets().open("map/world.pmtiles");
                 OutputStream out = new FileOutputStream(tmp)) {
                copy(in, out);
            }
            if (!tmp.renameTo(file)) throw new IOException("could not store the world map");
        }
        return assetText("map/style-offline.json")
                .replace("__PMTILES__", "file://" + file.getAbsolutePath());
    }

    private static void copy(InputStream in, OutputStream out) throws IOException {
        byte[] buf = new byte[65536];
        for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
    }

    // ---- Requests from the page (bridge thread) ----------------------------

    @Override
    public void place(float[] rect, boolean touchable, float[][] blockers) {
        main.post(() -> {
            if (stage != null) stage.place(rect, touchable, blockers, this::fitIfPending);
        });
    }

    @Override
    public void data(String json) {
        main.post(() -> {
            try {
                apply(new JSONObject(json));
            } catch (Exception e) {
                Log.w("MAP", "bad map data: " + e);
            }
        });
    }

    @Override
    public void zoomBy(double factor) {
        main.post(() -> {
            if (map != null) {
                map.animateCamera(CameraUpdateFactory.zoomBy(Math.log(factor) / Math.log(2)), 150);
            }
        });
    }

    @Override
    public void center(double lat, double lon) {
        main.post(() -> {
            if (map != null) {
                map.moveCamera(CameraUpdateFactory.newLatLngZoom(new LatLng(lat, lon), LOCATE_ZOOM));
            }
        });
    }

    private void apply(JSONObject o) throws Exception {
        path.clear();
        JSONArray p = o.getJSONArray("path");
        for (int i = 0; i < p.length(); i++) {
            JSONArray a = p.getJSONArray(i);
            path.add(new double[]{a.getDouble(0), a.getDouble(1), a.optInt(2, 1)});
        }
        stations.clear();
        JSONArray st = o.optJSONArray("stations");
        for (int i = 0; st != null && i < st.length(); i++) {
            JSONArray a = st.getJSONArray(i);
            stations.add(new double[]{a.getDouble(0), a.getDouble(1)});
        }
        sources.clear();
        JSONArray s = o.getJSONArray("sources");
        for (int i = 0; i < s.length(); i++) sources.add(s.getString(i));
        JSONArray h = o.optJSONArray("home");
        home = h == null ? null : new double[]{h.getDouble(0), h.getDouble(1)};
        // The camera stays where the user put it. It is fitted again only when other
        // packages cover the day, or when the first track arrives.
        String key = sources.toString();
        if (!key.equals(sourceKey) || (!fittedToPath && !path.isEmpty())) fitPending = true;
        sourceKey = key;
        drawTrack();
        fitIfPending();
        loadRoads();
    }

    // ---- Camera ------------------------------------------------------------

    /** Back to the day, as after the first load. */
    void refit() {
        fitPending = true;
        fitIfPending();
    }

    private void fitIfPending() {
        if (!fitPending || map == null || style == null
                || view.getWidth() < 10 || view.getHeight() < 10) return;
        double minLa = 90, maxLa = -90, minLo = 180, maxLo = -180;
        for (double[] q : path) {
            minLa = Math.min(minLa, q[0]);
            maxLa = Math.max(maxLa, q[0]);
            minLo = Math.min(minLo, q[1]);
            maxLo = Math.max(maxLo, q[1]);
        }
        if (path.isEmpty()) {
            if (home == null) return;
            minLa = home[0] - 0.009;
            maxLa = home[0] + 0.009;
            minLo = home[1] - 0.016;
            maxLo = home[1] + 0.016;
        }
        double cos = Math.cos(Math.toRadians((minLa + maxLa) / 2));
        if (maxLa - minLa < MIN_SPAN) {
            double m = (minLa + maxLa) / 2;
            minLa = m - MIN_SPAN / 2;
            maxLa = m + MIN_SPAN / 2;
        }
        if ((maxLo - minLo) * cos < MIN_SPAN) {
            double m = (minLo + maxLo) / 2;
            minLo = m - MIN_SPAN / cos / 2;
            maxLo = m + MIN_SPAN / cos / 2;
        }
        LatLngBounds bounds = new LatLngBounds.Builder()
                .include(new LatLng(minLa, minLo)).include(new LatLng(maxLa, maxLo)).build();
        int x = Math.round(view.getWidth() * 0.06f), y = Math.round(view.getHeight() * 0.06f);
        map.moveCamera(CameraUpdateFactory.newLatLngBounds(bounds, x, y, x, y));
        fitPending = false;
        fittedToPath = !path.isEmpty();
    }

    // ---- Track -------------------------------------------------------------

    private void drawTrack() {
        if (style == null || !style.isFullyLoaded()) return;
        List<Feature> lines = new ArrayList<>();
        List<Feature> ends = new ArrayList<>();
        for (int[] piece : LineThinner.pieces(path)) {
            List<Point> run = new ArrayList<>();
            for (int i = piece[0] + 1; i <= piece[1]; i++) {
                double[] a = path.get(i - 1), b = path.get(i);
                if (run.isEmpty()) run.add(Point.fromLngLat(a[1], a[0]));
                run.add(Point.fromLngLat(b[1], b[0]));
                // One line per stretch of the same movement mode (that of the segment's end).
                if (i == piece[1] || (int) path.get(i + 1)[2] != (int) b[2]) {
                    Feature f = Feature.fromGeometry(LineString.fromLngLats(run));
                    f.addStringProperty("color", color(b[2]));
                    lines.add(f);
                    run = new ArrayList<>();
                }
            }
            // A place between two gaps has no line; the first and the last point get a dot below.
            if (piece[0] == piece[1] && piece[0] > 0 && piece[1] + 1 < path.size()) {
                ends.add(dot(path.get(piece[0]), 4, color(path.get(piece[0])[2]), 0));
            }
        }
        if (path.size() == 1) {
            ends.add(dot(path.get(0), 5, color(path.get(0)[2]), 0));
        } else if (path.size() > 1) {
            ends.add(dot(path.get(0), 4, "#11161D", 2));
            ends.add(dot(path.get(path.size() - 1), 4.5, "#5BE49B", 0));
        }
        set("track", lines);
        set("ends", ends);
        List<Feature> stops = new ArrayList<>();
        for (double[] q : stations) stops.add(Feature.fromGeometry(Point.fromLngLat(q[1], q[0])));
        set("stations", stops);
    }

    private static String color(double mode) {
        int m = (int) mode;
        return m >= 0 && m < COLORS.length ? COLORS[m] : COLORS[1];
    }

    private static Feature dot(double[] q, double radius, String fill, int stroke) {
        Feature f = Feature.fromGeometry(Point.fromLngLat(q[1], q[0]));
        f.addNumberProperty("r", radius);
        f.addStringProperty("fill", fill);
        f.addNumberProperty("stroke", stroke);
        return f;
    }

    private void set(String source, List<Feature> features) {
        // MapLibre entwertet das alte Style-Objekt, sobald ein neues lädt oder die
        // Karte zerstört wird. Ein Aufruf auf dem entwerteten Objekt wirft die
        // IllegalStateException "newer style is loading" aus dem Absturzprotokoll
        // vom 29.12.; isFullyLoaded meldet ohne eigene Prüfung, ob das Objekt noch
        // gültig ist, deshalb die Kombination aus Abfrage und Fangen (maplibre-
        // native Issue #2876 bestätigt dieses Muster).
        if (style == null || !style.isFullyLoaded()) return;
        try {
            GeoJsonSource s = style.getSourceAs(source);
            if (s != null) s.setGeoJson(FeatureCollection.fromFeatures(features));
        } catch (IllegalStateException e) {
            Log.w("MAP", "style outdated, roads update dropped");
        }
    }

    // ---- Roads of the installed packages -----------------------------------

    /** Reads the visible area in the background. Only the newest request is carried out. */
    private void loadRoads() {
        if (map == null || style == null) return;
        LatLngBounds b = map.getProjection().getVisibleRegion().latLngBounds;
        double padLa = Math.max(0.004, b.getLatitudeSpan() * 0.2);
        double padLo = Math.max(0.004, b.getLongitudeSpan() * 0.2);
        double lat0 = b.getLatSouth() - padLa, lat1 = b.getLatNorth() + padLa;
        double lon0 = b.getLonWest() - padLo, lon1 = b.getLonEast() + padLo;
        List<String> ids = new ArrayList<>(sources);
        int request = ++roadRequest;
        worker.execute(() -> {
            if (request != roadRequest) return;
            List<Feature> out = new ArrayList<>();
            // One package per tile, the newest first.
            List<String> indexed = new ArrayList<>(), plain = new ArrayList<>();
            for (String id : Packs.newestFirst(ctx, ids)) (Tiles.ready(ctx, id) ? indexed : plain).add(id);
            java.util.Set<String> covered = new java.util.HashSet<>();
            try {
                if (!indexed.isEmpty()) {
                    addRoads(out, new JSONArray(Tiles.roads(ctx, indexed, lat0, lon0, lat1, lon1,
                            MAX_ROADS, covered)), null, lat0, lon0, lat1, lon1);
                }
            } catch (Exception e) {
                Log.w("MAP", "roads of " + indexed + " failed: " + e);
            }
            for (String id : plain) {
                try {
                    JSONArray roads = plainRoads(id);
                    if (roads != null) covered.addAll(addRoads(out, roads, covered, lat0, lon0, lat1, lon1));
                } catch (Exception e) {
                    Log.w("MAP", "roads of " + id + " failed: " + e);
                }
            }
            main.post(() -> {
                if (request == roadRequest && style != null) set("packs", out);
            });
        });
    }

    /** All roads of a small package without index; null for a large one, the page starts building its index. */
    private JSONArray plainRoads(String id) throws Exception {
        if (Packs.size(ctx, id) > INLINE_PACK) return null;
        JSONArray roads = inline.get(id);
        if (roads == null) {
            String text = Packs.read(ctx, id);
            roads = text == null ? null : new JSONObject(text).optJSONArray("roads");
            if (roads != null) inline.put(id, roads);
        }
        return roads;
    }

    /**
     * Adds the roads to the features and returns the tiles they start in.
     *
     * @param covered tiles already drawn from another package, whose roads are left out;
     *                null for roads that are already chosen for the visible area
     */
    private static java.util.Set<String> addRoads(List<Feature> out, JSONArray roads, java.util.Set<String> covered,
                                                  double lat0, double lon0, double lat1, double lon1) throws Exception {
        java.util.Set<String> tiles = new java.util.HashSet<>();
        for (int i = 0; i < roads.length(); i++) {
            JSONArray road = roads.getJSONArray(i), pts = road.getJSONArray(1);
            List<Point> line = new ArrayList<>(pts.length());
            boolean visible = covered == null;
            for (int j = 0; j < pts.length(); j++) {
                JSONArray q = pts.getJSONArray(j);
                double la = q.getDouble(0), lo = q.getDouble(1);
                visible |= la >= lat0 && la <= lat1 && lo >= lon0 && lo <= lon1;
                line.add(Point.fromLngLat(lo, la));
            }
            if (!visible || line.size() < 2) continue;
            if (covered != null) {
                String tile = Tiles.tileOf(line.get(0).latitude(), line.get(0).longitude());
                if (covered.contains(tile)) continue;
                tiles.add(tile);
            }
            Feature f = Feature.fromGeometry(LineString.fromLngLats(line));
            f.addNumberProperty("c", road.getInt(0));
            out.add(f);
        }
        return tiles;
    }
}
