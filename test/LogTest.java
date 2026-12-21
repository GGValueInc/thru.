import de.ggvalueinc.thru.Log;
import java.io.File;
import java.lang.reflect.Field;

public class LogTest {
    public static void main(String[] a) throws Exception {
        File f = File.createTempFile("tl-", ".log");
        f.delete();
        Field fld = Log.class.getDeclaredField("file");
        fld.setAccessible(true);
        fld.set(null, f);

        for (int i = 0; i < 6000; i++) Log.w("T", "line " + i + " mit etwas Text damit die Zeile realistisch lang ist 0123456789");
        System.out.println("Groesse nach 6000 Zeilen: " + f.length() + " Bytes (Grenze 262144)");
        System.out.println("Rotation gegriffen: " + (f.length() < 262144));
        String tail = Log.tail(400);
        String[] lines = tail.split("\n");
        System.out.println("tail endet mit: " + lines[lines.length - 1]);
        System.out.println("tail enthaelt neueste Zeile: " + tail.contains("line 5999"));
        System.out.println("tail enthaelt alte Zeile: " + tail.contains("line 100 "));
        String full = Log.tail(400000);
        System.out.println("volles Log beginnt mit: " + full.split("\n")[0]);
        Log.clear();
        System.out.println("nach clear, Groesse: " + f.length() + " Bytes, Inhalt: " + Log.tail(100).trim());
        System.out.println("size(): " + Log.size());
    }
}
