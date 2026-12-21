package app.maya;

import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.format.Formatter;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.HashMap;
import java.util.Map;

import static app.maya.Ui.*;

/** Settings → Agents and models → Models on this phone: download a model and pick where it runs (see OnPhone). */
public class OnPhoneActivity extends Screen {
    static final String FROM_CATALOGUE = "fromCatalogue";
    private LinearLayout body;
    private OnPhonePanel panel;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout root = column(this);
        root.setBackgroundColor(BG);
        LinearLayout top = row(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPaddingRelative(dp(this, 4), dp(this, 4), dp(this, 16), dp(this, 4));
        ImageButton back = iconButton(this, R.drawable.ms_arrow_back, getString(R.string.perms_back));
        back.setLayoutParams(new LinearLayout.LayoutParams(dp(this, 44), dp(this, 44)));
        back.setOnClickListener(v -> finish());
        top.addView(back);
        TextView t = title(this, getString(R.string.onphone_title), 18);
        t.setPaddingRelative(dp(this, 6), 0, 0, 0);
        top.addView(t, weight1());
        root.addView(top, full());
        ScrollView sv = new ScrollView(this);
        body = column(this);
        body.setPaddingRelative(dp(this, 20), dp(this, 4), dp(this, 20), dp(this, 32));
        sv.addView(body);
        root.addView(sv, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        FrameLayout frame = new FrameLayout(this);
        frame.setBackgroundColor(BG);
        frame.setFitsSystemWindows(true);
        frame.addView(root);
        setContentView(protect(frame)); // the user's own: downloads of GBs and the engine
        panel = new OnPhonePanel(this, body, true);
        // LM-1: the full catalogue, sorted by what this phone's memory holds (Kotlin, named by string so build.sh still compiles)
        Button more = button(this, getString(R.string.catalogue_open), false);
        // opened from the catalogue's Advanced link: back to it rather than a second copy on top
        boolean fromCatalogue = getIntent().getBooleanExtra(FROM_CATALOGUE, false);
        more.setOnClickListener(v -> {
            if (fromCatalogue) finish();
            else startActivity(new android.content.Intent().setClassName(this, "app.maya.ui.models.ModelsActivity"));
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(this, 16);
        root.addView(more, lp);
    }

    @Override
    protected void onResume() {
        super.onResume();
        panel.resume();
    }

    @Override
    protected void onPause() {
        super.onPause();
        panel.pause();
    }
}
