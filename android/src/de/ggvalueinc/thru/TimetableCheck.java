package de.ggvalueinc.thru;

/** When the app looks for new timetables on its own; see {@link Fetcher#checkCatalog}. */
final class TimetableCheck {

    /**
     * Days between two checks. The lists come from feeds that cover 30 days,
     * so works and replacement services get into them from month to month.
     */
    static final int DAYS = 30;

    private TimetableCheck() { }

    /** A last check in the future means that the clock was set back; it does not count. */
    static boolean due(long last, long now) {
        return last <= 0 || last > now || now - last >= DAYS * 86400000L;
    }
}
