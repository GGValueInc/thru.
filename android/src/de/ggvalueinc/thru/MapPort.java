package de.ggvalueinc.thru;

/** What the bridge asks of the map. Keeps Bridge free of any map library. */
interface MapPort {
    /** rect and blockers are fractions of the viewport {left, top, right, bottom}. */
    void place(float[] rect, boolean touchable, float[][] blockers);
    void data(String json);
    void zoomBy(double factor);
    void center(double lat, double lon);
}
