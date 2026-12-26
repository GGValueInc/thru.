package de.ggvalueinc.thru;

/**
 * Which package ids are accepted from the catalog or the page: letters, digits, underscore,
 * hyphen. A class of its own so that Tiles stays testable on the JVM without org.json.
 */
final class PackIds {

    private PackIds() { }

    static boolean valid(String id) {
        return id != null && id.matches("[a-zA-Z0-9_-]+");
    }
}
