package app.maya;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;

/**
 * Maya's Advanced hub ({@code Advanced} from the approved designs, piece N11).
 * Tiles whose Maya screen is not built yet open Buddy's matching screen. A tile with nowhere to go
 * is not shown.
 */
public class MayaAdvancedActivity extends Activity {
    private int scrollY = 0;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (savedInstanceState != null) scrollY = savedInstanceState.getInt("scroll_y", 0);
        render();
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt("scroll_y", captureScroll());
    }

    @Override
    protected void onResume() {
        super.onResume();
        Integer live = liveScroll();
        if (live != null) scrollY = live;
        render();
    }

    private void render() {
        MayaLook.Style s = MayaLook.style(this);
        MayaLook.apply(this);

        LinearLayout content = MayaLook.column(this, 16);
        int padH = MayaLook.dp(this, 20);
        content.setPadding(padH, MayaLook.dp(this, 28), padH, MayaLook.dp(this, 16));

        View search = MayaLook.iconButton(this, s, "search",
                getString(R.string.maya_adv_search), 48, s.p.ink,
                v -> MayaYouUi.open(this, SetupActivity.class));
        content.addView(MayaLook.topBar(this, s, getString(R.string.maya_adv_title),
                getString(R.string.maya_back), v -> finish(), search));
        content.addView(MayaLook.secondary(this, s, getString(R.string.maya_adv_intro), 16f));

        for (MayaAdvancedLogic.Group group : MayaAdvancedLogic.GROUPS) {
            java.util.List<MayaAdvancedLogic.Tile> tiles =
                    MayaAdvancedLogic.tilesIn(group, MayaAdvancedLogic.BUILD);
            if (tiles.isEmpty()) continue;
            content.addView(MayaLook.sectionTitle(this, s,
                    getString(MayaAdvancedLogic.groupLabelRes(group))));
            content.addView(tileGrid(s, tiles));
        }

        View root = MayaLook.screen(this, s, content, null);
        setContentView(root);
        restoreScroll(root, scrollY);
    }

    private LinearLayout tileGrid(MayaLook.Style s, java.util.List<MayaAdvancedLogic.Tile> tiles) {
        LinearLayout grid = MayaLook.column(this, 10);
        LinearLayout row = null;
        int inRow = 0;
        for (MayaAdvancedLogic.Tile tile : tiles) {
            if (inRow == 0) {
                row = MayaLook.row(this, 10);
                grid.addView(row, matchWrap());
            }
            final MayaAdvancedLogic.Tile t = tile;
            LinearLayout cell = MayaLook.hubTile(this, s, t.icon,
                    getString(MayaAdvancedLogic.tileLabelRes(t)), v -> openTile(t));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            row.addView(cell, lp);
            inRow++;
            if (inRow == 3) inRow = 0;
        }
        if (inRow > 0 && row != null) {
            while (inRow < 3) {
                View spacer = new View(this);
                spacer.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                row.addView(spacer, new LinearLayout.LayoutParams(0,
                        LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
                inRow++;
            }
        }
        return grid;
    }

    private void openTile(MayaAdvancedLogic.Tile tile) {
        MayaAdvancedLogic.Dest d = MayaAdvancedLogic.dest(tile, MayaAdvancedLogic.BUILD);
        if (!d.canOpen()) return;
        try {
            Class<?> cls = Class.forName(d.activity);
            Intent i = new Intent(this, cls);
            if (d.page != null) i.putExtra("page", d.page);
            startActivity(i);
        } catch (ClassNotFoundException e) {
            // dest() only names classes that exist on this branch or Buddy's matching screen
        }
    }

    private int captureScroll() {
        Integer y = liveScroll();
        return y == null ? scrollY : y;
    }

    private Integer liveScroll() {
        View decor = getWindow() == null ? null : getWindow().getDecorView();
        ScrollView sv = findFirstScroll(decor);
        return sv == null ? null : sv.getScrollY();
    }

    private static void restoreScroll(View root, int y) {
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

    private static LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
    }
}
