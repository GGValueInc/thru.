package de.ggvalueinc.thru;

import android.content.Context;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;

/**
 * Map packages: one area per file, by download or as a file. None is part of the APK.
 */
public class Packs {

    private static File dir(Context c) {
        File d = new File(c.getFilesDir(), "packs");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    public static File file(Context c, String id) {
        return new File(dir(c), id.replaceAll("[^a-zA-Z0-9_-]", "") + ".json");
    }

    /** Ids of the installed areas. */
    public static java.util.List<String> ids(Context c) {
        java.util.List<String> out = new java.util.ArrayList<>();
        File[] fs = dir(c).listFiles();
        if (fs != null) {
            for (File f : fs) {
                String n = f.getName();
                if (!n.endsWith(".json")) continue;
                out.add(n.substring(0, n.length() - 5));
            }
        }
        return out;
    }

    public static long size(Context c, String id) {
        return file(c, id).length();
    }

    public static boolean installed(Context c, String id) {
        return file(c, id).exists();
    }

    /** Installed packages out of {@code ids}, the most recently generated first, on a tie the smaller area. */
    static java.util.List<String> newestFirst(Context c, java.util.List<String> ids) {
        final java.util.Map<String, String> made = new java.util.HashMap<>();
        java.util.List<String> out = new java.util.ArrayList<>();
        for (String id : ids) {
            if (out.contains(id) || !installed(c, id)) continue;
            String day = field(readHead(c, id), "generated");
            made.put(id, day == null ? "" : day);
            out.add(id);
        }
        java.util.Collections.sort(out, new java.util.Comparator<String>() {
            public int compare(String a, String b) {
                int d = made.get(b).compareTo(made.get(a));
                return d != 0 ? d : Long.compare(size(c, a), size(c, b));
            }
        });
        return out;
    }

    /** Der Inhalt eines Pakets, oder null. */
    /**
     * Nur der Kopf eines Pakets (erste 8 KB). Für die Liste braucht die Oberfläche nur
     * Name, Ebene, Elternteil und Größe. Vorher rief `list()` `read()` und damit `slurp()`
     * auf — bei einem 250-MB-Paket lag damit bei jedem Aufbau der Paketliste das ganze
     * Paket im Speicher, und die Liste wird im Vier-Sekunden-Takt neu gebaut (P0, 17.12.).
     */
    public static String readHead(Context c, String id) {
        try {
            InputStream in = new FileInputStream(file(c, id));
            byte[] buf = new byte[8192];
            int n = 0, r;
            try {
                while (n < buf.length && (r = in.read(buf, n, buf.length - n)) > 0) n += r;
            } finally {
                in.close();
            }
            return new String(buf, 0, n, "UTF-8");
        } catch (Exception e) {
            Log.w("PACK", "readHead " + id + " failed: " + e);
            return null;
        }
    }

    public static String read(Context c, String id) {
        try {
            return slurp(new FileInputStream(file(c, id)));
        } catch (Exception e) {
            Log.w("PACK", "read " + id + " failed: " + e);
            return null;
        }
    }

    /**
     * Legt ein heruntergeladenes Paket ab, ohne es durch den Speicher zu ziehen:
     * die Datei wird umbenannt, die Kennung steht im Dateinamen und im Kopf.
     */
    public static String install(Context c, File tmp, String id) {
        try {
            File target = file(c, id);
            if (tmp.renameTo(target)) {
                generation++;
                Log.w("PACK", "installed " + id + " (" + target.length() / 1024 + " KB, moved)");
                return "ok";
            }
            // Anderes Dateisystem: kopieren, aber in Häppchen.
            FileInputStream in = new FileInputStream(tmp);
            FileOutputStream out = new FileOutputStream(target);
            byte[] buf = new byte[65536];
            int n;
            try {
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                out.getFD().sync();
            } finally {
                in.close();
                out.close();
            }
            tmp.delete();
            generation++;
            Log.w("PACK", "installed " + id + " (" + target.length() / 1024 + " KB, copied)");
            return "ok";
        } catch (Exception e) {
            Log.w("PACK", "install failed: " + e);
            return "error: " + e;
        }
    }

    /** Legt ein Paket aus Text ab (kleine Pakete, Import). */
    public static String install(Context c, String json) {
        String id = field(json, "id");
        if (id == null || id.isEmpty()) return "noid";
        try {
            FileOutputStream o = new FileOutputStream(file(c, id));
            o.write(json.getBytes("UTF-8"));
            o.close();
            generation++;
            Log.w("PACK", "installed " + id + " (" + json.length() / 1024 + " KB)");
            return "ok";
        } catch (Exception e) {
            Log.w("PACK", "install failed: " + e);
            return "error: " + e;
        }
    }

    /** The station list of a package: a file of its own, so that a new timetable stays small. */
    static File stationsFile(Context c, String id) {
        return new File(dir(c), id.replaceAll("[^a-zA-Z0-9_-]", "") + ".stations.txt");
    }

    /** The index of the place names, see {@link PlaceIndex}. */
    static File placesFile(Context c, String id) {
        return new File(dir(c), id.replaceAll("[^a-zA-Z0-9_-]", "") + ".places");
    }

    /** Areas whose station list is part of the APK (build.gradle copies them from packs/). */
    static java.util.List<String> bundledStations(Context c) {
        java.util.List<String> out = new java.util.ArrayList<>();
        try {
            String[] names = c.getAssets().list("stations");
            for (String n : names == null ? new String[0] : names) {
                if (n.endsWith(".stations.txt")) out.add(n.substring(0, n.length() - 13));
            }
        } catch (java.io.IOException e) {
            Log.w("STATIONS", "no bundled lists: " + e);
        }
        return out;
    }

    /**
     * The station list in use for an area, or null: the bundled one, so that transit works
     * without any download, or a downloaded one unless it is damaged or an app update
     * brought a newer one ({@link Stations#older}).
     */
    static InputStream stations(Context c, String id) throws java.io.IOException {
        File f = stationsFile(c, id);
        if (!bundledStations(c).contains(id)) return f.exists() ? new FileInputStream(f) : null;
        String asset = "stations/" + id + ".stations.txt";
        if (f.exists() && Stations.version(new FileInputStream(f)) != null
                && !Stations.older(new FileInputStream(f), c.getAssets().open(asset))) {
            return new FileInputStream(f);
        }
        return c.getAssets().open(asset);
    }

    /** One station list per area: bundled areas and installed packages. */
    static java.util.List<InputStream> stationLists(Context c) {
        java.util.Set<String> areas = new java.util.LinkedHashSet<>(bundledStations(c));
        areas.addAll(ids(c));
        java.util.List<InputStream> out = new java.util.ArrayList<>();
        for (String id : areas) {
            try {
                InputStream in = stations(c, id);
                if (in != null) out.add(in);
            } catch (java.io.IOException e) {
                Log.w("STATIONS", "list of " + id + " skipped: " + e);
            }
        }
        return out;
    }

    private static volatile int generation;
    private static volatile Runnable listener;

    /** Changes when a package comes or goes, for caches of what was read from packages. */
    static int generation() { return generation; }

    /** Told, on any thread, when packages or their names changed without an action in the page; null for nobody. */
    static void setListener(Runnable r) { listener = r; }

    static void tell() {
        Runnable r = listener;
        if (r != null) r.run();
    }

    /**
     * Deletes the packages that are no longer in the catalog: their files and their roads in
     * the tile index. Touches nothing else; recorded days, names and settings live in another
     * database, and what is part of the APK is not in the folder of the packages.
     *
     * @param loading package being downloaded right now, it is left alone; may be null
     */
    static void retire(Context c, java.util.Set<String> listed, String loading) {
        boolean any = false;
        for (String id : ids(c)) {
            if (listed.contains(id) || id.equals(loading)) continue;
            long size = size(c, id) + placesFile(c, id).length() + (bundledStations(c).contains(id) ? 0 : stationsFile(c, id).length());
            if (!delete(c, id)) continue;
            Log.w("PACK", "retired " + id + ", " + size / 1048576 + " MB freed");
            any = true;
        }
        if (any) tell();
        // After the files, or the page would build the index of the old package again. Also
        // clears what was left by packages the user removed.
        Tiles.sweep(c, () -> ids(c));
    }

    public static boolean delete(Context c, String id) {
        boolean ok = file(c, id).delete();
        placesFile(c, id).delete();
        generation++;
        // A newer timetable of a bundled area is of use without the map as well.
        if (!bundledStations(c).contains(id) && stationsFile(c, id).delete()) Stations.reload();
        Log.w("PACK", "delete " + id + ": " + ok);
        return ok;
    }

    /**
     * Liste für die Oberfläche. Mit org.json gebaut: Namen aus Kartenpaketen kommen von
     * OpenStreetMap und dürfen die Antwort nicht zerstören können.
     */
    public static String list(Context c) {
        org.json.JSONArray arr = new org.json.JSONArray();
        for (String id : ids(c)) {
            String head = readHead(c, id);
            if (head == null) continue;
            try {
                org.json.JSONObject o = new org.json.JSONObject();
                o.put("id", id);
                String nm = field(head, "name"), lv = field(head, "level"), pa = field(head, "parent");
                o.put("name", nm == null ? "" : nm);
                o.put("level", lv == null ? "" : lv);
                o.put("parent", pa == null ? "" : pa);
                o.put("size", size(c, id));
                // Der Ausschnitt steht im Kopf. Damit kann die Oberflaeche entscheiden,
                // welches Paket zu einem Tag passt, ohne das Paket zu laden.
                String bb = bboxOf(head);
                if (bb != null) o.put("bbox", new org.json.JSONArray(bb));
                arr.put(o);
            } catch (org.json.JSONException e) {
                Log.w("PACK", "list entry " + id + " skipped: " + e.getMessage());
            }
        }
        return arr.toString();
    }

    /** Kurzer Blick in den Kopf einer JSON-Datei, ohne sie ganz zu lesen. */
    static String field(String json, String key) {
        if (json == null) return "";
        String k = "\"" + key + "\":";
        int i = json.indexOf(k);
        if (i < 0) return "";
        i += k.length();
        while (i < json.length() && json.charAt(i) == ' ') i++;
        if (i >= json.length()) return "";
        if (json.charAt(i) == '"') {
            int e = json.indexOf('"', i + 1);
            return e < 0 ? "" : json.substring(i + 1, e);
        }
        int e = i;
        while (e < json.length() && "-0123456789.".indexOf(json.charAt(e)) >= 0) e++;
        return json.substring(i, Math.min(e, json.length()));
    }

    /**
     * Liest {@code "bbox":[a,b,c,d]} aus dem Kopf. {@link #field} taugt dafür nicht, weil
     * es nur Zahlen und Zeichenketten kennt und bei einer Liste nach dem ersten Zeichen
     * aufhört.
     */
    static String bboxOf(String head) {
        if (head == null) return null;
        int i = head.indexOf("\"bbox\":[");
        if (i < 0) return null;
        int e = head.indexOf(']', i);
        if (e < 0) return null;
        String body = head.substring(i + 8, e);
        String[] parts = body.split(",");
        if (parts.length != 4) return null;
        StringBuilder out = new StringBuilder("[");
        for (int k = 0; k < 4; k++) {
            if (k > 0) out.append(',');
            out.append(parts[k].trim());
        }
        return out.append(']').toString();
    }

    private static String json(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private static String slurp(InputStream in) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream(65536);
        byte[] buf = new byte[32768];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        in.close();
        return out.toString("UTF-8");
    }
}
