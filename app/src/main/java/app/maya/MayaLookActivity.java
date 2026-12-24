package app.maya;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * Maya's Look screen (covers both {@code Look} and {@code LookDark} from the approved designs).
 * Saves mode (Follow phone, Light, Dark) and text size (Standard, Large, Largest) through {@link MayaSettings},
 * shows every choice immediately in place, and opens {@link MayaColoursActivity} for the light colour picker.
 */
public class MayaLookActivity extends Activity {
    private String lastKey = "";
    private int scrollY = 0;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        render();
    }

    @Override
    protected void onResume() {
        super.onResume();
        String key = stateKey();
        if (!key.equals(lastKey)) render();
    }

    private String stateKey() {
        return MayaSettings.mode(this) + "|" + MayaSettings.textSize(this) + "|"
                + MayaSettings.colour(this) + "|" + MayaLook.isDark(this);
    }

    private void render() {
        captureScroll();
        MayaLook.Style s = MayaLook.style(this);
        lastKey = stateKey();
        MayaLook.apply(this);

        LinearLayout content = MayaLook.column(this, 16);
        int padH = MayaLook.dp(this, 20);
        content.setPadding(padH, MayaLook.dp(this, 28), padH, MayaLook.dp(this, 16));

        content.addView(MayaLook.topBar(this, s, getString(R.string.maya_look_title),
                getString(R.string.maya_back), v -> finish()));

        content.addView(MayaLook.sectionTitle(this, s, getString(R.string.maya_look_mode)));

        String currentMode = MayaSettings.mode(this);
        String[] modeLabels = {
                getString(R.string.maya_look_mode_phone),
                getString(R.string.maya_look_mode_light),
                getString(R.string.maya_look_mode_dark)
        };
        int modeIndex = indexOf(MayaSettings.MODES, currentMode);
        content.addView(MayaLook.segmented(this, s, modeLabels, modeIndex, index -> {
            String next = MayaSettings.MODES[index];
            if (!next.equals(MayaSettings.mode(this))) {
                MayaSettings.setMode(this, next);
                render();
            }
        }));

        int modeNoteRes = MayaSettings.MODE_DARK.equals(currentMode)
                ? R.string.maya_look_mode_dark_note
                : MayaSettings.MODE_LIGHT.equals(currentMode)
                ? R.string.maya_look_mode_light_note
                : R.string.maya_look_mode_phone_note;
        content.addView(MayaLook.secondary(this, s, getString(modeNoteRes), 17f));

        content.addView(MayaLook.sectionTitle(this, s, getString(R.string.maya_look_text_size)));

        String currentText = MayaSettings.textSize(this);
        String[] sizeLabels = {
                getString(R.string.maya_look_text_standard),
                getString(R.string.maya_look_text_large),
                getString(R.string.maya_look_text_largest)
        };
        int sizeIndex = indexOf(MayaSettings.TEXT_SIZES, currentText);
        content.addView(MayaLook.segmented(this, s, sizeLabels, sizeIndex, index -> {
            String next = MayaSettings.TEXT_SIZES[index];
            if (!next.equals(MayaSettings.textSize(this))) {
                MayaSettings.setTextSize(this, next);
                render();
            }
        }));

        TextView sample = MayaLook.text(this, s, getString(R.string.maya_look_preview_sample), 20f, 500, s.p.ink);
        sample.setLineSpacing(0f, 1.05f);
        TextView sampleNote = MayaLook.secondary(this, s, getString(R.string.maya_look_preview_note));
        content.addView(MayaLook.card(this, s, 8, sample, sampleNote));

        String colourName = getString(MayaColoursActivity.labelRes(MayaSettings.colour(this)));
        View coloursRow = MayaLook.listRow(this, s, "sun", s.p.blueBg, s.p.blue,
                getString(R.string.maya_look_colours),
                getString(R.string.maya_look_colours_sub, colourName),
                true,
                v -> startActivity(new Intent(this, MayaColoursActivity.class)));
        content.addView(MayaLook.listCard(this, s, coloursRow));

        View root = MayaLook.screen(this, s, content, null);
        setContentView(root);
        restoreScroll(root);
    }

    private void captureScroll() {
        View decor = getWindow() == null ? null : getWindow().getDecorView();
        ScrollView sv = findFirstScroll(decor);
        if (sv != null) scrollY = sv.getScrollY();
    }

    private void restoreScroll(View root) {
        final int y = scrollY;
        if (y <= 0) return;
        final ScrollView sv = findFirstScroll(root);
        if (sv != null) sv.post(() -> sv.scrollTo(0, y));
    }

    private static ScrollView findFirstScroll(View v) {
        if (v instanceof ScrollView) return (ScrollView) v;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                ScrollView found = findFirstScroll(g.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }

    private static int indexOf(String[] items, String value) {
        for (int i = 0; i < items.length; i++) {
            if (items[i].equals(value)) return i;
        }
        return 0;
    }
}
