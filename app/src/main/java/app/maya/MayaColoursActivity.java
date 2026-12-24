package app.maya;

import android.app.Activity;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * Maya's Colours picker screen ({@code LookAdvanced} from the approved designs).
 * Shows all six light colours with a small preview of Home in each one (Butter first, as the settled default).
 * Saves the choice immediately through {@link MayaSettings}. Dark mode keeps its own colours.
 */
public class MayaColoursActivity extends Activity {
    private int scrollY = 0;

    static int labelRes(String colourName) {
        String name = MayaSettings.colourName(colourName);
        if ("Marigold".equals(name)) return R.string.maya_colour_marigold;
        if ("Peach".equals(name)) return R.string.maya_colour_peach;
        if ("Mint".equals(name)) return R.string.maya_colour_mint;
        if ("Sky".equals(name)) return R.string.maya_colour_sky;
        if ("Lavender".equals(name)) return R.string.maya_colour_lavender;
        return R.string.maya_colour_butter;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        render();
    }

    private void render() {
        captureScroll();
        MayaLook.Style s = MayaLook.style(this);
        MayaLook.apply(this);

        LinearLayout content = MayaLook.column(this, 16);
        int padH = MayaLook.dp(this, 20);
        content.setPadding(padH, MayaLook.dp(this, 28), padH, MayaLook.dp(this, 16));

        content.addView(MayaLook.topBar(this, s, getString(R.string.maya_colours_title),
                getString(R.string.maya_back), v -> finish()));
        content.addView(MayaLook.secondary(this, s, getString(R.string.maya_colours_intro), 17f));

        String selected = MayaSettings.colour(this);
        int cols = MayaLook.effectiveScale(this, s) > 1.4f ? 1 : 2;
        LinearLayout grid = MayaLook.column(this, 12);
        String[] colours = MayaSettings.COLOURS;
        int totalRows = (colours.length + cols - 1) / cols;
        MayaLook.applyChoiceGroup(grid, totalRows, cols);
        for (int i = 0; i < colours.length; i += cols) {
            LinearLayout row = MayaLook.row(this, 12);
            for (int j = 0; j < cols; j++) {
                int idx = i + j;
                if (idx < colours.length) {
                    String name = colours[idx];
                    View card = colourCard(s, name, name.equals(selected), i / cols, j);
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
                    row.addView(card, lp);
                } else {
                    row.addView(new View(this), new LinearLayout.LayoutParams(0, 0, 1f));
                }
            }
            grid.addView(row, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        }
        content.addView(grid);

        content.addView(MayaLook.secondary(this, s, getString(R.string.maya_colours_dark_note)));

        View actions = MayaLook.actions(this, s,
                MayaLook.mainButton(this, s, getString(R.string.maya_done), v -> finish()));

        View root = MayaLook.screen(this, s, content, actions);
        setContentView(root);
        restoreScroll(root);
    }

    private View colourCard(MayaLook.Style s, final String colourName, boolean on, int rowIndex, int colIndex) {
        LinearLayout card = MayaLook.column(this, 6);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        int padSide = MayaLook.dp(this, on ? 6 : 8);
        int padBottom = MayaLook.dp(this, on ? 8 : 10);
        card.setPadding(padSide, padSide, padSide, padBottom);

        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.RECTANGLE);
        bg.setColor(s.p.card);
        bg.setCornerRadius(MayaLook.dp(this, 22));
        bg.setStroke(Math.max(1, MayaLook.dp(this, on ? 3 : 1)), on ? s.p.ink : s.p.line2);
        card.setBackground(bg);

        View preview = MayaLook.colourPreview(this, colourName);
        preview.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        card.addView(preview, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, MayaLook.dp(this, 104)));

        LinearLayout labelRow = MayaLook.row(this, 6);
        labelRow.setGravity(Gravity.CENTER);
        if (on) labelRow.addView(MayaLook.iconView(this, "check", 20, s.p.ink));
        String label = getString(labelRes(colourName));
        TextView tv = MayaLook.text(this, s, label, 18f, 700, s.p.ink);
        tv.setGravity(Gravity.CENTER);
        labelRow.addView(tv, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        card.addView(labelRow, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        card.setMinimumHeight(MayaLook.dp(this, 48));
        card.setSelected(on);
        card.setClickable(true);
        card.setFocusable(true);
        card.setContentDescription(label);
        MayaLook.applyRadioChoice(card, on, rowIndex, colIndex);
        card.setOnClickListener(v -> {
            if (!colourName.equals(MayaSettings.colour(this))) {
                MayaSettings.setColour(this, colourName);
                render();
            }
        });
        return card;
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
}
