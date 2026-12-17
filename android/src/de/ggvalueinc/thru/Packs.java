package de.ggvalueinc.thru;

import android.content.Context;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;

/**
 * Kartenpakete: ein Gebiet je Datei. Im Paket liegt ein eingebautes Gebiet
 * (Vilsbiburg), weitere kommen über den Download oder als Datei dazu.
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

    /** Kennungen aller verfügbaren Gebiete, eingebaute zuerst. */
    public static java.util.List<String> ids(Context c) {
        java.util.List<String> out = new java.util.ArrayList<>();
        try {
            String[] a = c.getAssets().list("");
            if (a != null) {
                for (String n : a) {
                    if (n.startsWith("pack_") && n.endsWith(".json")) {
                        out.add(n.substring(5, n.length() - 5));
                    }
                }
            }
        } catch (Exception ignored) { }
        File[] fs = dir(c).listFiles();
        if (fs != null) {
            for (File f : fs) {
                String n = f.getName();
                if (!n.endsWith(".json")) continue;
                String id = n.substring(0, n.length() - 5);
                if (!out.contains(id)) out.add(id);
            }
        }
        return out;
    }

    public static long size(Context c, String id) {
        File f = file(c, id);
        if (f.exists()) return f.length();
        try {
            InputStream in = c.getAssets().open("pack_" + id + ".json");
            long n = in.available();
            in.close();
            return n;
        } catch (Exception e) {
            return 0;
        }
    }

    public static boolean installed(Context c, String id) {
        return file(c, id).exists();
    }

    public static boolean builtin(Context c, String id) {
        try {
            InputStream in = c.getAssets().open("pack_" + id + ".json");
            in.close();
            return true;
        } catch (Exception e) {
            return false;
        }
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
            java.io.InputStream in;
            File f = file(c, id);
            if (f.exists()) in = new FileInputStream(f);
            else in = c.getAssets().open("pack_" + id + ".json");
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
            File f = file(c, id);
            if (f.exists()) return slurp(new FileInputStream(f));
            InputStream in = c.getAssets().open("pack_" + id + ".json");
            return slurp(in);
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
            Log.w("PACK", "installed " + id + " (" + json.length() / 1024 + " KB)");
            return "ok";
        } catch (Exception e) {
            Log.w("PACK", "install failed: " + e);
            return "error: " + e;
        }
    }

    public static boolean delete(Context c, String id) {
        boolean ok = file(c, id).delete();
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
                o.put("builtin", builtin(c, id));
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
