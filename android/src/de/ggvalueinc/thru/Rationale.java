package de.ggvalueinc.thru;

import android.app.Activity;
import android.graphics.Color;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * Warum die App Schritte lesen will.
 *
 * Health Connect zeigt diese Seite an, wenn der Nutzer im Freigabedialog auf den
 * Datenschutz-Hinweis tippt. Ohne eine Activity, die auf diese Anfrage antwortet,
 * führt Health Connect die App gar nicht erst in der Liste der Apps, denen man
 * Schritte freigeben kann — genau das war der Grund, warum die App dort fehlte.
 */
public class Rationale extends Activity {

    private static final String TEXT =
            "Timeline counts the steps of each stay and each trip.\n\n"
            + "The steps come from Health Connect, the place where Android collects what "
            + "your phone and your watch already counted. Reading them needs your permission "
            + "once. Nothing leaves this phone: the counts are stored in the app's own "
            + "database, next to the places of your day.\n\n"
            + "You can take the permission back at any time in Health Connect. The timeline "
            + "keeps working, only the step numbers stay empty.";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        int pad = Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 24,
                getResources().getDisplayMetrics()));

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor("#0E1116"));
        root.setPadding(pad, pad, pad, pad);

        TextView head = new TextView(this);
        head.setText("Steps come from Health Connect");
        head.setTextColor(Color.parseColor("#E8EDF2"));
        head.setTextSize(22);
        head.setTypeface(head.getTypeface(), android.graphics.Typeface.BOLD);
        root.addView(head);

        TextView body = new TextView(this);
        body.setText(TEXT);
        body.setTextColor(Color.parseColor("#8A96A6"));
        body.setTextSize(15);
        body.setLineSpacing(6, 1f);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = pad / 2;
        root.addView(body, lp);

        Button back = new Button(this);
        back.setText("Back");
        back.setAllCaps(false);
        back.setTextColor(Color.parseColor("#0E1116"));
        back.setBackgroundColor(Color.parseColor("#5BE49B"));
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bp.topMargin = pad;
        back.setOnClickListener(v -> finish());
        root.addView(back, bp);

        ScrollView sc = new ScrollView(this);
        sc.addView(root);
        setContentView(sc);
        Log.w("HC", "rationale page shown");
    }
}
