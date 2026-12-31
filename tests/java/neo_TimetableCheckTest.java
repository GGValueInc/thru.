package de.ggvalueinc.thru;

/** The monthly rhythm of the timetable check. */
public class neo_TimetableCheckTest {
    static int failed = 0;

    static void check(String name, boolean ok) {
        System.out.println((ok ? "PASS  " : "FAIL  ") + name);
        if (!ok) failed++;
    }

    public static void main(String[] args) {
        long day = 86400000L, last = 1798671600000L;
        check("never checked", TimetableCheck.due(0, last));
        check("just checked", !TimetableCheck.due(last, last));
        check("a day before the interval ends", !TimetableCheck.due(last, last + (TimetableCheck.DAYS - 1) * day));
        check("a millisecond before", !TimetableCheck.due(last, last + TimetableCheck.DAYS * day - 1));
        check("interval over", TimetableCheck.due(last, last + TimetableCheck.DAYS * day));
        check("clock set back", TimetableCheck.due(last, last - 1));
        check("about a month", TimetableCheck.DAYS >= 28 && TimetableCheck.DAYS <= 31);
        System.exit(failed == 0 ? 0 : 1);
    }
}
