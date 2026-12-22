package app.maya;

import android.graphics.Typeface;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.webkit.WebView;
import android.widget.LinearLayout;
import android.widget.TextView;

import app.maya.web.SiteSearch;

/**
 * AG-9, phone test 12: Maya's built-in browser on the phone's screen (Watch mode): the page the quick helper works on,
 * so the user sees it. A thin bar on top says it's Maya's browser and which site; Back goes back a page, then closes.
 * The helper drives it through MayaWeb; the user may scroll or tap too.
 */
public class WebActivity extends Screen {
    WebView web;
    private TextView where;
    /** In front now (MayaWeb brings it back when another app took its place). */
    volatile boolean shown;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundColor(Ui.BG);
        box.setFitsSystemWindows(true);
        where = new TextView(this);
        where.setTextColor(Ui.MUTED);
        where.setTextSize(13);
        where.setTypeface(Typeface.DEFAULT_BOLD);
        where.setSingleLine(true);
        where.setEllipsize(TextUtils.TruncateAt.END);
        where.setGravity(Gravity.CENTER_VERTICAL);
        int pad = (int) (12 * getResources().getDisplayMetrics().density);
        where.setPadding(pad, pad / 2, pad, pad / 2);
        box.addView(where, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        web = new WebView(this);
        box.addView(web, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(box);
        showUrl(MayaWeb.shownUrl());
        MayaWeb.attach(this, web);
    }

    /** The bar's words: Maya's browser and the site it shows (main thread). */
    void showUrl(String url) {
        if (where == null) return;
        String host = SiteSearch.host(url);
        where.setText(getString(R.string.web_bar, host == null ? "" : host));
    }

    @Override
    protected void onResume() {
        super.onResume();
        shown = true;
    }

    @Override
    protected void onPause() {
        shown = false;
        super.onPause();
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_BACK && web != null && web.canGoBack()) {
            web.goBack();
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override
    protected void onDestroy() {
        MayaWeb.detach(this);
        if (web != null) {
            ViewGroup p = (ViewGroup) web.getParent();
            if (p != null) p.removeView(web);
            web.destroy();
            web = null;
        }
        super.onDestroy();
    }
}
