package app.maya;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.view.View;
import android.webkit.CookieManager;
import android.webkit.GeolocationPermissions;
import android.webkit.JsPromptResult;
import android.webkit.JsResult;
import android.webkit.PermissionRequest;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONObject;

import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import app.maya.web.SiteSearch;
import app.maya.web.WebScripts;

/**
 * AG-9, AG-1, phone test 12: Maya's own built-in browser, a WebView inside Maya. "Use the web version" opened the site
 * in Chrome, and the background browser (Chromium in Maya's Linux) read nothing unless a setting was on, so the RAM
 * price task came back empty. This one needs no setting: in Watch mode it opens visibly on the phone's screen
 * (WebActivity), in background mode it works out of sight, and the quick helper reads the page as text and taps or
 * types on it by item number (WebScripts). Links to other apps (intent:, market:) never leave it; pop-ups (consent,
 * "log in") are closed by their close button; it never signs in (LiteAgent's guard) and never types into a password,
 * code or card field. The helper's tools: web_open, web_read, web_click, web_type, web_scroll, web_back.
 */
final class MayaWeb {
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static final Object LOCK = new Object();
    private static volatile WebView view;
    /** The visible screen that holds view (null: view works out of sight, or none). */
    private static volatile WebActivity screen;
    private static volatile boolean loading;
    private static volatile int progress = 100;
    private static volatile String lastUrl;
    private static volatile CountDownLatch attached;

    private MayaWeb() {
    }

    /** AG-9: the web_* tools for agents (offered when the background browser is off: see Tools.list). */
    static void list(org.json.JSONArray t) throws org.json.JSONException {
        t.put(Tools.tool("web_open", "Open a web page in Maya's own built-in browser (no setting needed; it shows on the "
                + "phone's screen). Returns the page as text with numbered items, e.g. [12] button \"Add to cart\". "
                + "Never sign in there.", Tools.props().put("url", Tools.strProp("The address, e.g. https://www.amazon.in/s?k=ram")), "url"));
        t.put(Tools.tool("web_read", "Read the page in Maya's built-in browser again as text with numbered items.", Tools.props()));
        t.put(Tools.tool("web_click", "Tap an item on the page in Maya's built-in browser by its number from web_read.",
                Tools.props().put("ref", Tools.intProp("The item's number")), "ref"));
        t.put(Tools.tool("web_type", "Type into a box on the page in Maya's built-in browser by its number (never a "
                + "password, code or card field); submit presses Enter.", Tools.props().put("ref", Tools.intProp("The box's number"))
                .put("text", Tools.strProp("What to type")).put("submit", Tools.boolProp("Press Enter afterwards")), "ref", "text"));
        t.put(Tools.tool("web_scroll", "Scroll the page in Maya's built-in browser.", Tools.props().put("direction",
                new JSONObject().put("type", "string").put("enum", new org.json.JSONArray().put("down").put("up"))), "direction"));
        t.put(Tools.tool("web_back", "Go back a page in Maya's built-in browser.", Tools.props()));
        t.put(Tools.tool("web_products", "The products on a shop's search page in Maya's built-in browser (each card's "
                + "name, price and link, read from the page), as JSON.", Tools.props()));
        t.put(Tools.tool("web_page_info", "What the product page in Maya's built-in browser says of the product (its "
                + "name, price, description and spec tables), as JSON.", Tools.props()));
        t.put(Tools.tool("web_shot", "A picture of the page in Maya's built-in browser, scrolled to the product's title "
                + "and price, saved in the phone's Pictures/Maya; answers its share name for share_image.",
                Tools.props().put("store", Tools.strProp("The store's name, for the picture's file name"))));
        t.put(Tools.tool("web_check", "Whether the page in Maya's built-in browser really showed (its canonical link, "
                + "title and first words), as JSON.", Tools.props()));
        t.put(Tools.tool("web_link", "The web address of an item on the page in Maya's built-in browser (a product's link), "
                + "by its number from web_read.", Tools.props().put("ref", Tools.intProp("The item's number")), "ref"));
    }

    static boolean isTool(String name) {
        return name != null && name.startsWith("web_");
    }

    /** One of the helper's web_* steps (tool thread). visible: Watch mode (the page shows on the phone's screen). */
    static String call(Context c, String name, JSONObject a, boolean visible) {
        synchronized (LOCK) {
            try {
                switch (name) {
                    case "web_open": return open(c, a.optString("url"), visible, a.optLong("wait_ms", 0));
                    case "web_read": return read(c, visible, 0);
                    case "web_click": return click(c, a.optInt("ref", -1), visible);
                    case "web_type": return type(c, a.optInt("ref", -1), a.optString("text", ""), a.optBoolean("submit"), visible);
                    case "web_scroll": return scroll(c, "up".equals(a.optString("direction")), visible);
                    case "web_back": return back(c, visible);
                    case "web_link": return link(c, a.optInt("ref", -1), visible);
                    case "web_products": return products(c, visible, a.optLong("wait_ms", 0));
                    case "web_page_info": return pageInfo(c, visible);
                    case "web_check": return check(c, visible, a.optInt("max", 0));
                    default: return "ERROR: Maya's browser has no step called " + name + ".";
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return "ERROR: stopped.";
            } catch (Exception e) {
                return "Couldn't use Maya's browser: " + (e.getMessage() == null ? e.toString() : e.getMessage());
            }
        }
    }

    // ------------------------------------------------------------------ steps

    /**
     * AG-1, phone test 19b: budget (ms, 0 for none) caps the whole step, load and read (the clarify lookup took 21 s
     * on one page); the page is read as far as it got.
     */
    private static String open(Context c, String url, boolean visible, long budget) throws Exception {
        String u = WebScripts.normalize(url);
        if (u == null) return "Couldn't open " + url + ": only web pages (https://…) open in Maya's browser.";
        ensure(c, visible, false);
        final String go = u;
        onMain(() -> {
            WebView v = view;
            if (v != null) {
                loading = true;
                progress = 0;
                v.loadUrl(go);
            }
            return null;
        }, 5000);
        lastUrl = u;
        long deadline = budget > 0 ? SystemClock.elapsedRealtime() + budget : 0;
        waitLoad(cap(30_000, deadline));
        return read(c, visible, deadline);
    }

    /** At most ms, and no later than deadline (elapsedRealtime; 0 for none); a short look at least. */
    private static long cap(long ms, long deadline) {
        if (deadline <= 0) return ms;
        return Math.max(500, Math.min(ms, deadline - SystemClock.elapsedRealtime()));
    }

    private static String read(Context c, boolean visible, long deadline) throws Exception {
        ensure(c, visible, true);
        waitLoad(cap(15_000, deadline));
        settle(cap(6000, deadline));
        int closed = closePopups();
        String json = js(WebScripts.READ, 15_000);
        // pages that build themselves (Flipkart, Google) need a moment after "loaded" before they show their content
        long end = SystemClock.elapsedRealtime() + cap(8000, deadline);
        while ((json == null || !WebScripts.readable(json)) && SystemClock.elapsedRealtime() < end) {
            Thread.sleep(1000);
            closed += closePopups();
            json = js(WebScripts.READ, 15_000);
        }
        String text = json == null ? null : WebScripts.format(json, closed);
        if (text == null) return "Couldn't read the page in Maya's browser. Try again, or open another page.";
        return text;
    }

    private static String click(Context c, int ref, boolean visible) throws Exception {
        if (ref < 0) return "Give the item's number from the page.";
        ensure(c, visible, true);
        String r = js(WebScripts.click(ref), 8000);
        if ("NOREF".equals(r)) return "There's no item [" + ref + "] on the page now. Read the page again.";
        afterAction();
        return "Tapped [" + ref + "] in Maya's browser.";
    }

    private static String type(Context c, int ref, String text, boolean submit, boolean visible) throws Exception {
        if (ref < 0) return "Give the box's number from the page.";
        ensure(c, visible, true);
        String kind = js(WebScripts.isSearch(ref), 8000);
        if ("NOREF".equals(kind)) return "There's no item [" + ref + "] on the page now. Read the page again.";
        if ("SENSITIVE".equals(kind)) return "Not typed: this is a password, code or card field. Only the user fills it in.";
        // AG-9, phone test 12: a search on a shop or search site goes straight to its results page
        String current = onMain(() -> view == null ? null : view.getUrl(), 3000);
        String direct = submit && "SEARCH".equals(kind) ? SiteSearch.url(current, text) : null;
        if (direct != null) {
            final String go = direct;
            onMain(() -> {
                loading = true;
                progress = 0;
                if (view != null) view.loadUrl(go);
                return null;
            }, 5000);
            lastUrl = direct;
            waitLoad(30_000);
            return "Searched for \"" + text + "\" (" + direct + ").";
        }
        String r = js(WebScripts.type(ref, text, submit), 8000);
        if ("NOOPTION".equals(r)) return "No option \"" + text + "\" in that list. Read the page for its options.";
        if (submit) afterAction();
        return submit ? "Typed and pressed Enter." : "Typed.";
    }

    /** AG-1, phone test 14: the web address of item ref as the page holds it ("LINK: https://…"), never made up. */
    private static String link(Context c, int ref, boolean visible) throws Exception {
        if (ref < 0) return "Give the item's number from the page.";
        ensure(c, visible, true);
        return WebScripts.linkAnswer(ref, js(WebScripts.link(ref), 8000));
    }

    /**
     * AG-1, phone test 15: the product cards of the page (ProductCards.SCRIPT: name, price, absolute link, as small
     * HTML pieces in JSON), read once the page has settled; a page that shows few cards yet is scrolled once to load
     * more, then back to the top. The JSON, or why there is none.
     */
    private static String products(Context c, boolean visible, long budget) throws Exception {
        long deadline = budget > 0 ? SystemClock.elapsedRealtime() + budget : 0;
        ensure(c, visible, true);
        waitLoad(cap(15_000, deadline));
        settle(cap(6000, deadline));
        closePopups();
        String json = js(app.maya.web.ProductCards.SCRIPT, cap(20_000, deadline));
        if ((json == null || cardCount(json) < 3) && (deadline <= 0 || SystemClock.elapsedRealtime() < deadline - 2000)) {
            js(WebScripts.SCROLL_DOWN, 5000);
            Thread.sleep(1500);
            String again = js(app.maya.web.ProductCards.SCRIPT, 20_000);
            js("(function(){window.scrollTo(0,0);return 'OK';})()", 5000);
            if (again != null && cardCount(again) > cardCount(json)) json = again;
        }
        if (json == null) return "Couldn't read the products on this page. Read the page instead.";
        return json;
    }

    /**
     * AG-1, phone test 17: the parts of a product page that describe the product (ProductInfo.SCRIPT: title,
     * description, structured data, price block, spec tables and lists), read once the page has settled. The JSON,
     * or why there is none.
     */
    private static String pageInfo(Context c, boolean visible) throws Exception {
        ensure(c, visible, true);
        waitLoad(15_000);
        settle(6000);
        closePopups();
        String json = js(app.maya.web.ProductInfo.SCRIPT, 20_000);
        if (json == null) return "Couldn't read the product on this page. Read the page instead.";
        return json;
    }

    /**
     * AG-1, phone test 19b: the page's own address, its canonical link, title and first words (PageCheck.SCRIPT), so a
     * product page that didn't really show ("Something went wrong! E002") is never a row or a picture.
     */
    private static String check(Context c, boolean visible, int max) throws Exception {
        ensure(c, visible, true);
        waitLoad(15_000);
        settle(5000);
        // AG-1, phone test 20: more of the page's words where asked (Apple's buy page: every model's price)
        String json = js(max > 0 ? app.maya.web.PageCheck.script(max) : app.maya.web.PageCheck.SCRIPT, 10_000);
        if (json == null) return "Couldn't check the page in Maya's browser.";
        return json;
    }

    /** A picture of the page in view ([picture]) and its words with their places ([items], PageShot.ITEMS), or why not. */
    static final class Shot {
        Bitmap picture;
        String items;
        String error;
        /** AG-1, phone test 20: how the picture was made, for Maya's research log ("drawn", "software layer", "blank"…). */
        String how = "";
    }

    /**
     * AG-1, phone test 17: the page in Maya's browser drawn into a picture of the part in view, after scrolling to the
     * product's title and price (product). The page is drawn as it is laid out, in sight or not. AG-1, phone test 20
     * (Croma's picture was almost all black, only its header): its price shows first (Croma builds its page late: the
     * page is polled up to PageShot.PRICE_WAIT_MS for it), is scrolled into view, and a picture that comes out black or
     * blank is drawn again on a software layer (then copied from the screen when in sight); still blank, none.
     */
    static Shot shot(Context c, boolean visible, boolean product) {
        return shot(c, visible, product, false);
    }

    /**
     * As above; software (AG-1, phone test 21: Croma's picture came out black on WhatsApp although the drawing looked
     * fine): the page is drawn on a software layer from the start (no hardware layer or canvas left black).
     */
    static Shot shot(Context c, boolean visible, boolean product, boolean software) {
        return shot(c, visible, product, software, null);
    }

    /**
     * As above; price (AG-1, phone test 22: Apple's row said "from Rs 92,000" while its picture showed Rs 99,900): the
     * row's price, scrolled into view before the picture (PageShot.toPrice), so the picture shows the price the row has;
     * the picture's "how" says whether it was found.
     */
    static Shot shot(Context c, boolean visible, boolean product, boolean software, String price) {
        Shot out = new Shot();
        synchronized (LOCK) {
            try {
                ensure(c, visible, true);
                waitLoad(15_000);
                settle(5000);
                closePopups();
                boolean priced = true;
                if (product) {
                    priced = awaitPrice(app.maya.web.PageShot.PRICE_WAIT_MS);
                    js(app.maya.web.PageShot.TO_PRODUCT, 5000);
                    Thread.sleep(900); // (pictures that load as they come into view)
                    if (priced && !priceInView()) {
                        js(app.maya.web.PageShot.TO_PRODUCT, 5000);
                        Thread.sleep(700);
                    }
                }
                String rowPrice = "";
                String digits = price == null ? null : app.maya.web.PageShot.digits(price);
                if (product && digits != null) {
                    String at = js(app.maya.web.PageShot.toPrice(digits), 5000);
                    rowPrice = app.maya.web.PageShot.priceFound(at) ? ", the row's price in view" : ", the row's price not found on the page";
                    Thread.sleep(500);
                }
                awaitPainted(3500);
                out.items = js(app.maya.web.PageShot.ITEMS, 10_000);
                Bitmap b = draw(software);
                out.how = software ? "software layer" : "drawn";
                // a mostly black or blank picture is no picture of the page: once more on a software layer after a
                // moment, then by copying the screen's pixels (in sight)
                if (b == null || blank(b)) {
                    if (b != null) b.recycle();
                    Thread.sleep(1200);
                    awaitPainted(2500);
                    out.items = js(app.maya.web.PageShot.ITEMS, 10_000);
                    b = draw(true);
                    out.how = "software layer";
                }
                if ((b == null || blank(b)) && screen != null) {
                    if (b != null) b.recycle();
                    Thread.sleep(600);
                    b = copyPixels();
                    out.how = "copied from the screen";
                }
                if (b != null && blank(b)) {
                    b.recycle();
                    b = null;
                    out.how = "blank" + (priced ? "" : " (no price showed in 8 s)");
                    out.error = "Couldn't take a picture of the page: it came out blank (the page hadn't painted).";
                }
                out.picture = b;
                if (!priced && b != null) out.how += " (no price showed in 8 s)";
                out.how += rowPrice;
                if (out.picture == null && out.error == null) {
                    out.how = "nothing shown";
                    out.error = "Couldn't take a picture of the page: Maya's browser shows nothing yet.";
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                out.error = "ERROR: stopped.";
            } catch (Exception e) {
                out.how = "error";
                out.error = "Couldn't take a picture of the page: " + (e.getMessage() == null ? e.toString() : e.getMessage());
            }
        }
        return out;
    }

    /** AG-1, phone test 20: until the page shows its price (PageShot.PRICE_READY), at most ms; whether it did. */
    private static boolean awaitPrice(long ms) throws Exception {
        long end = SystemClock.elapsedRealtime() + ms;
        while (true) {
            String r = js(app.maya.web.PageShot.PRICE_READY, 3000);
            if (app.maya.web.PageShot.priceReady(r).getFirst()) return true;
            if (SystemClock.elapsedRealtime() >= end) return false;
            Thread.sleep(500);
        }
    }

    /** AG-1, phone test 20: is the page's price in view now? */
    private static boolean priceInView() throws Exception {
        return app.maya.web.PageShot.priceReady(js(app.maya.web.PageShot.PRICE_READY, 3000)).getSecond();
    }

    /** Until the page's content shows in view (PageShot.PAINTED), at most ms. */
    private static void awaitPainted(long ms) throws Exception {
        long end = SystemClock.elapsedRealtime() + ms;
        while (true) {
            String r = js(app.maya.web.PageShot.PAINTED, 3000);
            if (app.maya.web.PageShot.painted(r) || SystemClock.elapsedRealtime() >= end) return;
            Thread.sleep(500);
        }
    }

    /** The WebView drawn into a picture (software: its layer drawn in software for the moment, for a page Android left black). */
    private static Bitmap draw(boolean software) throws Exception {
        final int[] was = {View.LAYER_TYPE_NONE};
        if (software) {
            onMain(() -> {
                WebView v = view;
                if (v != null) {
                    was[0] = v.getLayerType();
                    v.setLayerType(View.LAYER_TYPE_SOFTWARE, null);
                }
                return null;
            }, 3000);
            Thread.sleep(800);
        }
        try {
            return onMain(() -> {
                WebView v = view;
                if (v == null || v.getWidth() <= 0 || v.getHeight() <= 0) return null;
                Bitmap b = Bitmap.createBitmap(v.getWidth(), v.getHeight(), Bitmap.Config.ARGB_8888);
                android.graphics.Canvas cv = new android.graphics.Canvas(b);
                cv.drawColor(android.graphics.Color.WHITE);
                v.draw(cv);
                return b;
            }, 8000);
        } finally {
            if (software) onMain(() -> {
                WebView v = view;
                if (v != null) v.setLayerType(was[0], null);
                return null;
            }, 3000);
        }
    }

    /** The WebView's part of the screen's window, copied pixel by pixel (PixelCopy); null when it can't be. */
    private static Bitmap copyPixels() throws Exception {
        final WebActivity a = screen;
        if (a == null) return null;
        final int[] at = new int[2];
        final int[] size = new int[2];
        Boolean ok = onMain(() -> {
            WebView v = view;
            if (v == null || v.getWidth() <= 0 || v.getHeight() <= 0 || a.getWindow() == null) return false;
            v.getLocationInWindow(at);
            size[0] = v.getWidth();
            size[1] = v.getHeight();
            return true;
        }, 3000);
        if (ok == null || !ok) return null;
        final Bitmap b = Bitmap.createBitmap(size[0], size[1], Bitmap.Config.ARGB_8888);
        final CountDownLatch done = new CountDownLatch(1);
        final int[] result = {-1};
        onMain(() -> {
            android.view.PixelCopy.request(a.getWindow(), new android.graphics.Rect(at[0], at[1], at[0] + size[0], at[1] + size[1]), b,
                    r -> {
                        result[0] = r;
                        done.countDown();
                    }, main);
            return null;
        }, 3000);
        if (!done.await(5, TimeUnit.SECONDS) || result[0] != android.view.PixelCopy.SUCCESS) {
            b.recycle();
            return null;
        }
        return b;
    }

    /**
     * AG-1, phone test 22: where Maya's browser page is on the real screen ({x, y, width, height} in the screen's
     * pixels), when it is shown in front (Watch mode); null otherwise.
     */
    static int[] viewOnScreen() throws Exception {
        final WebActivity a = screen;
        if (a == null || !a.shown || a.isFinishing() || a.isDestroyed()) return null;
        return onMain(() -> {
            WebView v = view;
            if (v == null || !v.isShown() || v.getWidth() <= 0 || v.getHeight() <= 0) return null;
            int[] at = new int[2];
            v.getLocationOnScreen(at);
            return new int[]{at[0], at[1], v.getWidth(), v.getHeight()};
        }, 3000);
    }

    /** Is the picture mostly black or blank (PageShot.blank, on a small copy)? */
    static boolean isBlank(Bitmap b) {
        return blank(b);
    }

    /** Is the picture mostly black or blank (PageShot.blank, on a small copy)? */
    private static boolean blank(Bitmap b) {
        int w = 90;
        int h = Math.max(1, b.getHeight() * w / Math.max(1, b.getWidth()));
        Bitmap small = Bitmap.createScaledBitmap(b, w, h, false);
        int[] px = new int[w * h];
        small.getPixels(px, 0, w, 0, 0, w, h);
        if (small != b) small.recycle();
        return app.maya.web.PageShot.blank(px, w, h);
    }

    private static int cardCount(String json) {
        if (json == null) return -1;
        try {
            org.json.JSONArray a = new JSONObject(json).optJSONArray("cards");
            return a == null ? 0 : a.length();
        } catch (Exception e) {
            return 0;
        }
    }

    private static String scroll(Context c, boolean up, boolean visible) throws Exception {
        ensure(c, visible, true);
        js(up ? WebScripts.SCROLL_UP : WebScripts.SCROLL_DOWN, 5000);
        Thread.sleep(600); // (endless pages load more)
        return up ? "Scrolled up." : "Scrolled down.";
    }

    private static String back(Context c, boolean visible) throws Exception {
        ensure(c, visible, true);
        Boolean went = onMain(() -> {
            WebView v = view;
            if (v == null || !v.canGoBack()) return false;
            loading = true;
            v.goBack();
            return true;
        }, 3000);
        if (went == null || !went) return "No previous page in Maya's browser.";
        waitLoad(15_000);
        return "Went back.";
    }

    // ------------------------------------------------------------------ the WebView

    /**
     * A WebView to work in: the visible screen (Watch mode), started now when it isn't there, or one out of sight
     * (background mode, or when Android didn't let the screen open). reload: a new one opens at the last page.
     */
    private static void ensure(Context c, boolean visible, boolean reload) throws Exception {
        WebActivity s = screen;
        boolean ok = view != null && (visible ? s != null && !s.isFinishing() && !s.isDestroyed() : true);
        if (ok) {
            if (visible && !s.shown) bringToFront(c); // (Maya opened another app meanwhile: the page comes back)
            return;
        }
        if (visible) {
            attached = new CountDownLatch(1);
            bringToFront(c);
            if (!attached.await(8, TimeUnit.SECONDS) || view == null) offscreen(c); // (not allowed to show: out of sight)
        } else {
            offscreen(c);
        }
        if (reload && lastUrl != null) {
            final String go = lastUrl;
            onMain(() -> {
                if (view != null) {
                    loading = true;
                    progress = 0;
                    view.loadUrl(go);
                }
                return null;
            }, 5000);
            waitLoad(30_000);
        }
    }

    private static void bringToFront(Context c) {
        Intent i = new Intent(c, WebActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        try {
            c.startActivity(i);
        } catch (Exception e) {
            android.util.Log.w("Maya", "web screen: " + e);
        }
    }

    private static void offscreen(Context c) throws Exception {
        if (view != null && screen == null) return;
        onMain(() -> {
            WebView w = new WebView(c.getApplicationContext());
            configure(w);
            DisplayMetrics dm = c.getResources().getDisplayMetrics();
            w.measure(View.MeasureSpec.makeMeasureSpec(dm.widthPixels, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(dm.heightPixels, View.MeasureSpec.EXACTLY));
            w.layout(0, 0, dm.widthPixels, dm.heightPixels);
            WebView was = view;
            view = w;
            screen = null;
            if (was != null) was.destroy();
            return null;
        }, 8000);
    }

    /**
     * r36 (memory: a WebView with a store's page holds tens of MB, and the out-of-sight one stayed after the task, for
     * as long as Maya ran): Maya is idle (no run, no card), so the out-of-sight page goes. The next web step makes a new
     * one at the last page (ensure). A page the user sees on Maya's web screen stays. Main thread.
     */
    static void releaseIdle() {
        WebView w = view;
        if (w == null || screen != null || w.getParent() != null) return;
        view = null;
        try {
            w.stopLoading();
            w.loadUrl("about:blank");
            w.destroy();
        } catch (Exception e) {
            android.util.Log.w("Maya", "web page let go: " + e);
        }
    }

    /** The visible screen made its WebView (main thread). */
    static void attach(WebActivity a, WebView w) {
        configure(w);
        WebView was = view;
        view = w;
        screen = a;
        if (was != null && was != w && was.getParent() == null) was.destroy(); // (the out-of-sight one)
        CountDownLatch l = attached;
        if (l != null) l.countDown();
    }

    /** The visible screen went away (main thread): its WebView with it. */
    static void detach(WebActivity a) {
        if (screen != a) return;
        screen = null;
        view = null;
    }

    /** What the visible screen's header shows. */
    static String shownUrl() {
        return lastUrl;
    }

    @SuppressLint("SetJavaScriptEnabled")
    private static void configure(WebView w) {
        WebSettings s = w.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setSupportMultipleWindows(false); // (a link that opens a new window opens here)
        s.setJavaScriptCanOpenWindowsAutomatically(false);
        s.setMediaPlaybackRequiresUserGesture(true);
        s.setGeolocationEnabled(false);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        s.setUserAgentString(WebScripts.userAgent(s.getUserAgentString()));
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(w, true);
        w.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                String u = r.getUrl() == null ? null : r.getUrl().toString();
                if (WebScripts.webPage(u)) return false;
                // an app's link (intent:, market:, whatsapp:): never another app; its web address if it has one
                String f = WebScripts.intentFallback(u);
                if (f != null) v.loadUrl(f);
                return true;
            }

            @Override
            public void onPageStarted(WebView v, String url, Bitmap favicon) {
                loading = true;
                if (url != null && WebScripts.webPage(url)) lastUrl = url;
                WebActivity a = screen;
                if (a != null && a.web == v) a.showUrl(url);
            }

            @Override
            public void onPageFinished(WebView v, String url) {
                loading = false;
                if (url != null && WebScripts.webPage(url)) lastUrl = url;
                WebActivity a = screen;
                if (a != null && a.web == v) a.showUrl(url);
            }
        });
        w.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView v, int p) {
                progress = p;
            }

            @Override
            public void onGeolocationPermissionsShowPrompt(String origin, GeolocationPermissions.Callback cb) {
                cb.invoke(origin, false, false);
            }

            @Override
            public void onPermissionRequest(PermissionRequest r) {
                r.deny();
            }

            // a page's own alert / confirm / prompt never waits for an answer (nobody would give it)
            @Override
            public boolean onJsAlert(WebView v, String url, String message, JsResult result) {
                result.confirm();
                return true;
            }

            @Override
            public boolean onJsConfirm(WebView v, String url, String message, JsResult result) {
                result.cancel();
                return true;
            }

            @Override
            public boolean onJsPrompt(WebView v, String url, String message, String def, JsPromptResult result) {
                result.cancel();
                return true;
            }

            @Override
            public boolean onJsBeforeUnload(WebView v, String url, String message, JsResult result) {
                result.confirm();
                return true;
            }
        });
    }

    // ------------------------------------------------------------------ waiting and scripts

    private static void waitLoad(long ms) throws InterruptedException {
        long end = SystemClock.elapsedRealtime() + ms;
        while ((loading || progress < 100) && SystemClock.elapsedRealtime() < end) Thread.sleep(200);
    }

    /** After a tap or Enter: a page that starts loading is waited for. */
    private static void afterAction() throws Exception {
        Thread.sleep(700);
        if (loading || progress < 100) waitLoad(20_000);
    }

    /** Until the page says it's complete and its text stops growing (at most ms). */
    private static void settle(long ms) throws Exception {
        long end = SystemClock.elapsedRealtime() + ms;
        String last = null;
        while (SystemClock.elapsedRealtime() < end) {
            String s = js(WebScripts.STATE, 3000);
            if (s != null && s.startsWith("complete") && s.equals(last) && !s.endsWith("|0")) return;
            last = s;
            Thread.sleep(600);
        }
    }

    private static int closePopups() {
        try {
            String n = js(WebScripts.CLOSE_POPUPS, 5000);
            int k = n == null ? 0 : (int) Double.parseDouble(n.trim().isEmpty() ? "0" : n.trim());
            if (k > 0) Thread.sleep(600);
            return k;
        } catch (Exception e) {
            return 0;
        }
    }

    /** Runs script in the page; its answer as text (null: no answer in time). */
    private static String js(String script, long ms) throws Exception {
        final CountDownLatch done = new CountDownLatch(1);
        final AtomicReference<String> out = new AtomicReference<>();
        Boolean posted = onMain(() -> {
            WebView v = view;
            if (v == null) return false;
            v.evaluateJavascript(script, value -> {
                out.set(value);
                done.countDown();
            });
            return true;
        }, 5000);
        if (posted == null || !posted) throw new IllegalStateException("Maya's browser isn't open");
        if (!done.await(ms, TimeUnit.MILLISECONDS)) return null;
        return WebScripts.decode(out.get());
    }

    @SuppressWarnings("unchecked")
    private static <T> T onMain(Callable<T> job, long ms) throws Exception {
        if (Looper.myLooper() == Looper.getMainLooper()) return job.call();
        final Object[] out = new Object[1];
        final Exception[] err = new Exception[1];
        final CountDownLatch done = new CountDownLatch(1);
        main.post(() -> {
            try {
                out[0] = job.call();
            } catch (Exception e) {
                err[0] = e;
            } finally {
                done.countDown();
            }
        });
        if (!done.await(ms, TimeUnit.MILLISECONDS)) throw new java.util.concurrent.TimeoutException("Maya's browser didn't answer in time");
        if (err[0] != null) throw err[0];
        return (T) out[0];
    }
}
