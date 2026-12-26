package de.ggvalueinc.thru;

import android.content.Context;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;

/**
 * The native map lies below the page; the page leaves a transparent hole for it. A gesture
 * that starts in the hole goes to the map, every other one to the page. The decision is
 * taken once per gesture, so a drag keeps its target.
 */
final class MapStage extends FrameLayout {

    private final View map;
    private final GestureDetector doubleTap;
    private float[] rect = new float[4];
    private float[][] blockers = new float[0][];
    private boolean touchable;
    private boolean toMap;

    MapStage(Context c, View map, View page, Runnable onDoubleTap) {
        super(c);
        this.map = map;
        setBackgroundColor(0xFF0E1116);
        map.setVisibility(INVISIBLE);
        addView(map, new LayoutParams(1, 1));
        addView(page, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        doubleTap = new GestureDetector(c, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDoubleTap(MotionEvent e) {
                onDoubleTap.run();
                return true;
            }
        });
    }

    /** Main thread only. */
    void place(float[] r, boolean canTouch, float[][] blocked, Runnable afterLayout) {
        rect = r;
        touchable = canTouch;
        blockers = blocked;
        int w = Math.round((r[2] - r[0]) * getWidth()), h = Math.round((r[3] - r[1]) * getHeight());
        if (w <= 0 || h <= 0 || r[3] <= 0 || r[1] >= 1) {
            map.setVisibility(INVISIBLE);
            return;
        }
        LayoutParams p = (LayoutParams) map.getLayoutParams();
        if (p.width != w || p.height != h) {
            p.width = w;
            p.height = h;
            map.setLayoutParams(p);
            map.post(afterLayout);
        }
        // Translation instead of margins: scrolling moves the map without a new layout.
        map.setTranslationX(r[0] * getWidth());
        map.setTranslationY(r[1] * getHeight());
        map.setVisibility(VISIBLE);
    }

    private static boolean inside(float[] r, float x, float y) {
        return x >= r[0] && x <= r[2] && y >= r[1] && y <= r[3];
    }

    private boolean hitsMap(MotionEvent ev) {
        if (!touchable || map.getVisibility() != VISIBLE) return false;
        float x = ev.getX() / Math.max(1, getWidth()), y = ev.getY() / Math.max(1, getHeight());
        if (!inside(rect, x, y)) return false;
        for (float[] b : blockers) if (inside(b, x, y)) return false;
        return true;
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        if (ev.getActionMasked() == MotionEvent.ACTION_DOWN) toMap = hitsMap(ev);
        if (!toMap) return super.dispatchTouchEvent(ev);
        doubleTap.onTouchEvent(ev);
        MotionEvent local = MotionEvent.obtain(ev);
        local.offsetLocation(-map.getX(), -map.getY());
        map.dispatchTouchEvent(local);
        local.recycle();
        return true;
    }
}
