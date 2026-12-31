package de.ggvalueinc.thru;

import android.content.Context;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The place names of the installed map packages. Small packages are read into memory with the
 * first day shown, large ones are looked up in a {@link PlaceIndex}. That is written once in
 * the background; until then the names of a large package are missing.
 */
final class PackPlaces {

    /** Reading a package up to this size when the app starts takes no noticeable time. */
    private static final long LARGE = 32L * 1024 * 1024;

    private static List<Places.Place> small;
    private static final List<PlaceIndex> large = new ArrayList<>();
    /** The packages and the indexes the two lists above belong to. */
    private static int packs, indexes;
    private static volatile int built;
    private static final Set<String> building = new HashSet<>(), failed = new HashSet<>();

    private PackPlaces() { }

    /** Changes with the names, for caches that hold them. */
    static int generation() { return Packs.generation() + built; }

    /** Places around a point, some of them further away than {@code metres}. */
    static synchronized List<Places.Place> near(Context c, double lat, double lon, double metres) {
        int p = Packs.generation(), i = built;
        // A finished index is no reason to read the small packages again.
        if (small == null || packs != p) small = load(c);
        else if (indexes != i) open(c);
        packs = p;
        indexes = i;
        List<Places.Place> out = new ArrayList<>(small);
        for (PlaceIndex index : large) index.near(lat, lon, metres, out);
        return out;
    }

    private static List<Places.Place> load(Context c) {
        List<Places.Place> out = new ArrayList<>();
        for (String id : Packs.ids(c)) {
            File pack = Packs.file(c, id);
            if (pack.length() > LARGE) continue;
            try {
                PlaceIndex.read(pack, out::add);
            } catch (IOException e) {
                Log.w("PLACE", "places of " + id + " end early: " + e);
            }
        }
        Log.w("PLACE", out.size() + " places in memory");
        open(c);
        return out;
    }

    /** Opens the indexes of the large packages and has the missing ones written. */
    private static void open(Context c) {
        large.clear();
        for (String id : Packs.ids(c)) {
            File pack = Packs.file(c, id);
            if (pack.length() <= LARGE) continue;
            PlaceIndex i = PlaceIndex.open(Packs.placesFile(c, id), pack);
            if (i != null) large.add(i);
            else build(c.getApplicationContext(), id, pack);
        }
        Log.w("PLACE", large.size() + " packages by index");
    }

    private static void build(Context c, String id, File pack) {
        String version = id + pack.length() + "/" + pack.lastModified();
        if (failed.contains(version) || !building.add(version)) return;
        new Thread(() -> {
            boolean ok = false;
            try {
                long t = System.currentTimeMillis();
                int n = PlaceIndex.build(pack, Packs.placesFile(c, id));
                // Deleted meanwhile: the index must not outlive its package.
                if (!pack.exists()) Packs.placesFile(c, id).delete();
                else ok = true;
                Log.w("PLACE", "index of " + id + ": " + n + " places in " + (System.currentTimeMillis() - t) + " ms");
            } catch (IOException | OutOfMemoryError e) {
                Log.w("PLACE", "index of " + id + " failed: " + e);
            }
            synchronized (PackPlaces.class) {
                building.remove(version);
                if (ok) built++;
                else failed.add(version);
            }
            if (ok) Packs.tell();
        }, "place-index").start();
    }
}
