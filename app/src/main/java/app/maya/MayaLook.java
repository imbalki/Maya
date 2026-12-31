package app.maya;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.fonts.Font;
import android.graphics.fonts.FontFamily;
import android.graphics.fonts.FontStyle;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.Checkable;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Maya's shared look (N1): the colours, fonts and small plain-View builders every Maya screen is made from.
 * Values come from the approved design kit (REVIEW.md, mockups/kit.py); nothing is invented here.
 *
 * <p>Six light colour sets (Butter is the default; Marigold, Peach, Mint, Sky, Lavender), one dark set. Dark mode
 * keeps its own colours. Reading text doubles at 200% ("Largest"), while headings 23sp or larger grow less
 * (kit.fs) so a heading never pushes a message off the screen. A screen keeps its middle in a ScrollView and
 * its main button in the actions bar outside it.
 */
final class MayaLook {
    private MayaLook() {
    }

    // ------------------------------------------------------------------ colours as named roles

    /** The text colour on gold buttons and the selected tab, in both themes and every colour. */
    static final int ON_GOLD = 0xFF171A21;

    /** A full set of named colour roles. Fields are copied from kit.py LIGHT / DARK / COLOURS. */
    static final class Palette {
        int bg, ink, sub, card, line, line2, chip, mute,
                gold, goldBg, blue, blueBg, green, greenBg, red, redBg,
                purple, purpleBg, teal, tealBg, rose, scrim, darkBand, off,
                orange, orangeBg, field, field2, onField, micBg, micFg, onGold;
    }

    /** Light colours, with Butter (the settled default) when colourName is null or unknown. */
    static Palette light(String colourName) {
        Palette p = new Palette();
        p.bg = hex("F5F6F8");
        p.ink = hex("171A21");
        p.sub = hex("505866");
        p.card = hex("FFFFFF");
        p.line = hex("E2E5EA");
        p.line2 = hex("B9BFCA");
        p.chip = hex("E1E4EA");
        p.mute = hex("767D8A");
        p.gold = hex("F5B21A");
        p.goldBg = hex("FFF1CC");
        p.blue = hex("2746B0");
        p.blueBg = hex("E6EBFA");
        p.green = hex("17663F");
        p.greenBg = hex("DDF3E6");
        p.red = hex("A3271C");
        p.redBg = hex("FBE4E1");
        p.purple = hex("5B2C91");
        p.purpleBg = hex("F0E7FA");
        p.teal = hex("125A69");
        p.tealBg = hex("E3F1F4");
        p.rose = hex("8F2418");
        p.scrim = hex("8B909B");
        p.darkBand = hex("171A21");
        p.off = hex("767D8A");
        p.orange = hex("8A3F06");
        p.orangeBg = hex("FDE6D3");
        p.field = hex("F5B21A");
        p.field2 = hex("FBC94F");
        p.onField = hex("171A21");
        p.micBg = hex("171A21");
        p.micFg = hex("F5B21A");
        p.onGold = ON_GOLD;
        String colour = MayaSettings.colourName(colourName);
        if ("Butter".equals(colour)) soft(p, "FFEDB8", "FFF7DF", "FFD469", "FFF6DC");
        else if ("Peach".equals(colour)) soft(p, "FFDFD0", "FFF0E8", "FFB899", "FFF0E8");
        else if ("Mint".equals(colour)) soft(p, "D2EEDE", "E9F8F0", "97D9B6", "E9F8F0");
        else if ("Sky".equals(colour)) soft(p, "D6E9F9", "EDF6FD", "A3CFF2", "EAF4FD");
        else if ("Lavender".equals(colour)) soft(p, "E5DCF8", "F3EEFD", "C7B4F0", "F3EEFD");
        // Marigold is the base set above.
        return p;
    }

    /** A pastel keeps the same background, ink and roles; only the field, gold and microphone change. */
    private static void soft(Palette p, String field, String field2, String gold, String goldBg) {
        p.field = hex(field);
        p.field2 = hex(field2);
        p.gold = hex(gold);
        p.goldBg = hex(goldBg);
        p.micBg = hex(gold);
        p.micFg = hex("171A21");
    }

    /** Dark mode keeps its own one set of colours, whichever pastel is chosen. */
    static Palette dark() {
        Palette p = new Palette();
        p.bg = hex("14171E");
        p.ink = hex("F2F4F7");
        p.sub = hex("BCC3D0");
        p.card = hex("20242D");
        p.line = hex("343B49");
        p.line2 = hex("5A6376");
        p.chip = hex("2C323E");
        p.mute = hex("8C94A3");
        p.gold = hex("F5B21A");
        p.goldBg = hex("4A3A10");
        p.blue = hex("B4C4FF");
        p.blueBg = hex("252E4D");
        p.green = hex("8EE0B2");
        p.greenBg = hex("1D3A2B");
        p.red = hex("FFB4AA");
        p.redBg = hex("4A2321");
        p.purple = hex("D9C2FF");
        p.purpleBg = hex("352A4A");
        p.teal = hex("9EE3EF");
        p.tealBg = hex("1E3A40");
        p.rose = hex("FFB8A8");
        p.scrim = hex("05070A");
        p.darkBand = hex("0B0D11");
        p.off = hex("5A6376");
        p.orange = hex("FFC79A");
        p.orangeBg = hex("472C18");
        p.field = hex("3A2E0E");
        p.field2 = hex("4C3D14");
        p.onField = hex("FFF3D6");
        p.micBg = hex("F5B21A");
        p.micFg = hex("171A21");
        p.onGold = ON_GOLD;
        return p;
    }

    static Palette palette(boolean dark, String colourName) {
        return dark ? dark() : light(colourName);
    }

    private static int hex(String h) {
        return 0xFF000000 | Integer.parseInt(h, 16);
    }

    /** WCAG contrast ratio of two opaque ARGB colours; pure Java so it runs in unit tests. */
    static double contrast(int fg, int bg) {
        double a = luminance(fg), b = luminance(bg);
        return (Math.max(a, b) + 0.05) / (Math.min(a, b) + 0.05);
    }

    private static double luminance(int c) {
        return 0.2126 * channel((c >> 16) & 0xFF) + 0.7152 * channel((c >> 8) & 0xFF) + 0.0722 * channel(c & 0xFF);
    }

    private static double channel(int v) {
        double s = v / 255.0;
        return s <= 0.03928 ? s / 12.92 : Math.pow((s + 0.055) / 1.055, 2.4);
    }

    // ------------------------------------------------------------------ fonts

    static final String FONT_BALOO2 = "Baloo 2";
    static final String FONT_BALOO_THAMBI2 = "Baloo Thambi 2";
    static final String FONT_MUKTA = "Mukta";
    static final String FONT_MUKTA_MALAR = "Mukta Malar";

    static final String ASSET_BALOO2 = "fonts/Baloo2.ttf";
    static final String ASSET_BALOO_THAMBI2 = "fonts/BalooThambi2.ttf";
    static final String ASSET_MUKTA_REGULAR = "fonts/Mukta-Regular.ttf";
    static final String ASSET_MUKTA_SEMIBOLD = "fonts/Mukta-SemiBold.ttf";
    static final String ASSET_MUKTA_MALAR_REGULAR = "fonts/MuktaMalar-Regular.ttf";
    static final String ASSET_MUKTA_MALAR_SEMIBOLD = "fonts/MuktaMalar-SemiBold.ttf";

    static final String[] FONT_ASSETS = {ASSET_BALOO2, ASSET_BALOO_THAMBI2, ASSET_MUKTA_REGULAR,
            ASSET_MUKTA_SEMIBOLD, ASSET_MUKTA_MALAR_REGULAR, ASSET_MUKTA_MALAR_SEMIBOLD};

    static final String[] FONT_LICENCES = {"fonts/licenses/OFL-Baloo2.txt", "fonts/licenses/OFL-BalooThambi2.txt",
            "fonts/licenses/OFL-Mukta.txt", "fonts/licenses/OFL-MuktaMalar.txt"};

    /**
     * Which family carries this text: Mukta for reading Latin/Hindi, Mukta Malar for Tamil; Baloo 2 for headings
     * in Latin/Hindi (it has Devanagari), Baloo Thambi 2 for Tamil headings. At runtime the typefaces are built
     * with a fallback chain in the same order, so mixed-language lines use each script's own font.
     */
    static String fontFamilyFor(String text, boolean heading) {
        if (containsTamil(text)) return heading ? FONT_BALOO_THAMBI2 : FONT_MUKTA_MALAR;
        return heading ? FONT_BALOO2 : FONT_MUKTA;
    }

    static boolean containsTamil(String text) {
        if (text == null) return false;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            if (cp >= 0x0B80 && cp <= 0x0BFF) return true;
            i += Character.charCount(cp);
        }
        return false;
    }

    static boolean containsDevanagari(String text) {
        if (text == null) return false;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            if ((cp >= 0x0900 && cp <= 0x097F) || (cp >= 0xA8E0 && cp <= 0xA8FF)) return true;
            i += Character.charCount(cp);
        }
        return false;
    }

    private static final Map<String, Typeface> TYPEFACES = new HashMap<>();

    static Typeface typeface(Context c, boolean heading, int weight) {
        int w = weight >= 700 ? 700 : weight >= 600 ? 600 : weight >= 500 ? 500 : 400;
        String key = (heading ? "h" : "b") + w;
        Typeface cached = TYPEFACES.get(key);
        if (cached != null) return cached;
        Typeface built;
        try {
            FontStyle style = new FontStyle(w, 0);
            if (heading) {
                FontFamily primary = new FontFamily.Builder(assetFont(c, ASSET_BALOO2, w, true)).build();
                FontFamily tamil = new FontFamily.Builder(assetFont(c, ASSET_BALOO_THAMBI2, w, true)).build();
                FontFamily hindi = new FontFamily.Builder(assetFont(c,
                        w >= 600 ? ASSET_MUKTA_SEMIBOLD : ASSET_MUKTA_REGULAR, w, false)).build();
                built = new Typeface.CustomFallbackBuilder(primary)
                        .addCustomFallback(tamil)
                        .addCustomFallback(hindi)
                        .setStyle(style)
                        .setSystemFallback("sans-serif")
                        .build();
            } else {
                boolean semi = w >= 600;
                FontFamily primary = new FontFamily.Builder(assetFont(c,
                        semi ? ASSET_MUKTA_SEMIBOLD : ASSET_MUKTA_REGULAR, w, false)).build();
                FontFamily tamil = new FontFamily.Builder(assetFont(c,
                        semi ? ASSET_MUKTA_MALAR_SEMIBOLD : ASSET_MUKTA_MALAR_REGULAR, w, false)).build();
                built = new Typeface.CustomFallbackBuilder(primary)
                        .addCustomFallback(tamil)
                        .setStyle(style)
                        .setSystemFallback("sans-serif")
                        .build();
            }
        } catch (Throwable e) {
            built = Typeface.DEFAULT;
        }
        TYPEFACES.put(key, built);
        return built;
    }

    private static Font assetFont(Context c, String asset, int weight, boolean variable) throws java.io.IOException {
        Font.Builder b = new Font.Builder(c.getAssets(), asset).setWeight(weight);
        if (variable) b.setFontVariationSettings("'wght' " + weight);
        return b.build();
    }

    // ------------------------------------------------------------------ text sizes at 100 / 130 / 200 percent

    static float scaleFor(String textSizeName) {
        if (MayaSettings.TEXT_LARGEST.equals(textSizeName)) return 2.0f;
        if (MayaSettings.TEXT_LARGE.equals(textSizeName)) return 1.3f;
        return 1.0f;
    }

    /** kit.fs: reading text doubles at 200%; headings 23sp+ grow at most 1.4x (and less above 28.6sp). */
    static float scaledSize(float baseSp, float scale) {
        float factor = baseSp < 23f ? scale : Math.min(scale, Math.max(1.4f, 40f / baseSp));
        return Math.round(baseSp * factor * 10f) / 10f;
    }

    /** A screen's current palette and text scale, read from MayaSettings. */
    static final class Style {
        final Palette p;
        final boolean dark;
        final String colour;
        final String textSize;
        final float scale;

        Style(Palette p, boolean dark, String colour, String textSize, float scale) {
            this.p = p;
            this.dark = dark;
            this.colour = colour;
            this.textSize = textSize;
            this.scale = scale;
        }
    }

    static Style style(Context c) {
        boolean dark = isDark(c);
        String colour = MayaSettings.colour(c);
        String textSize = MayaSettings.textSize(c);
        return new Style(palette(dark, colour), dark, colour, textSize, scaleFor(textSize));
    }

    /** Dark when the user chose Dark, never when they chose Light, else follow the phone. */
    static boolean isDark(Context c) {
        String mode = MayaSettings.mode(c);
        if (MayaSettings.MODE_DARK.equals(mode)) return true;
        if (MayaSettings.MODE_LIGHT.equals(mode)) return false;
        return (c.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
    }

    /** Keep Maya's own status and navigation bars in step with the chosen mode. Safe with null (stub test). */
    static void apply(Activity activity) {
        if (activity == null) return;
        Style s = style(activity);
        Window w = activity.getWindow();
        if (w == null) return;
        w.setStatusBarColor(s.p.bg);
        w.setNavigationBarColor(s.p.bg);
        int flags = w.getDecorView().getSystemUiVisibility();
        if (s.dark) flags &= ~(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        else flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        w.getDecorView().setSystemUiVisibility(flags);
    }

    /**
     * True when the screen must keep FLAG_SECURE: an unknown or deleted chat counts as private, and the
     * flag is cleared only for a chat known to be non-private.
     */
    static boolean needsSecure(boolean chatKnown, boolean isPrivate) {
        return !chatKnown || isPrivate;
    }

    /** Sets or clears FLAG_SECURE (no screenshots or recent-apps preview) using {@link #needsSecure}. */
    static void secureWindow(Window w, boolean chatKnown, boolean isPrivate) {
        if (w == null) return;
        if (needsSecure(chatKnown, isPrivate)) w.addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        else w.clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
    }

    /** Sets or clears FLAG_SECURE on an activity, using {@link #needsSecure}. */
    static void secureScreen(Activity activity, boolean chatKnown, boolean isPrivate) {
        if (activity == null) return;
        secureWindow(activity.getWindow(), chatKnown, isPrivate);
    }

    /** Sets or clears FLAG_SECURE on a dialog's own window, using the screen's known/private answer. */
    static void secureDialog(AlertDialog dialog, boolean chatKnown, boolean isPrivate) {
        if (dialog != null) secureWindow(dialog.getWindow(), chatKnown, isPrivate);
    }

    // ------------------------------------------------------------------ measurements and shared drawables

    static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    private static GradientDrawable rounded(int fill, int stroke, int strokeWidthPx, float radiusPx) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.RECTANGLE);
        d.setColor(fill);
        d.setCornerRadius(radiusPx);
        if (strokeWidthPx > 0) d.setStroke(strokeWidthPx, stroke);
        return d;
    }

    private static GradientDrawable oval(int fill) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(fill);
        return d;
    }

    private static int rippleColor(Style s) {
        return s.dark ? 0x33FFFFFF : 0x33171A21;
    }

    private static Drawable ripple(int fill, int stroke, int strokeWidthPx, float radiusPx, int rippleColor) {
        Drawable content = rounded(fill, stroke, strokeWidthPx, radiusPx);
        Drawable mask = rounded(0xFFFFFFFF, 0, 0, radiusPx);
        return new RippleDrawable(ColorStateList.valueOf(rippleColor), content, mask);
    }

    static Drawable selectable(Context c, boolean borderless) {
        TypedValue tv = new TypedValue();
        int attr = borderless ? android.R.attr.selectableItemBackgroundBorderless : android.R.attr.selectableItemBackground;
        if (c.getTheme().resolveAttribute(attr, tv, true) && tv.resourceId != 0) return c.getDrawable(tv.resourceId);
        return null;
    }

    /** A filled rounded card background with the shared ripple, for tappable highlighted cards. */
    static Drawable roundedRipple(Context c, Style s, int fill, int radiusDp) {
        return ripple(fill, 0, 0, dp(c, radiusDp), rippleColor(s));
    }

    /** A transparent drawable with a real width/height, so LinearLayout's divider slots act as gaps. */
    private static final class Gap extends Drawable {
        private final int px;

        Gap(int px) {
            this.px = px;
        }

        @Override
        public int getIntrinsicWidth() {
            return px;
        }

        @Override
        public int getIntrinsicHeight() {
            return px;
        }

        @Override
        public void draw(Canvas canvas) {
        }

        @Override
        public void setAlpha(int alpha) {
        }

        @Override
        public void setColorFilter(ColorFilter colorFilter) {
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }

    static LinearLayout column(Context c, int gapDp) {
        LinearLayout v = new LinearLayout(c);
        v.setOrientation(LinearLayout.VERTICAL);
        if (gapDp > 0) {
            v.setShowDividers(LinearLayout.SHOW_DIVIDER_MIDDLE);
            v.setDividerDrawable(new Gap(dp(c, gapDp)));
        }
        return v;
    }

    static LinearLayout row(Context c, int gapDp) {
        LinearLayout v = new LinearLayout(c);
        v.setOrientation(LinearLayout.HORIZONTAL);
        v.setBaselineAligned(false);
        if (gapDp > 0) {
            v.setShowDividers(LinearLayout.SHOW_DIVIDER_MIDDLE);
            v.setDividerDrawable(new Gap(dp(c, gapDp)));
        }
        return v;
    }

    private static LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
    }

    private static LinearLayout.LayoutParams weightWrap() {
        return new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
    }

    // ------------------------------------------------------------------ text and headings

    /**
     * Pure-Java text-size choice in pixels: takes the larger of Android's platform sp size in
     * pixels (preserving Android 14+'s non-linear scaling) and Maya's own scaled size in pixels,
     * keeping the approved cap on large headings (23sp+) and never going below the 16sp reading size.
     */
    static float chosenTextSizePx(float platformSpPx, float baseSp, float mayaScale, float density) {
        float safeBase = Math.max(16f, baseSp);
        float safeDensity = density > 0f ? density : 1.0f;
        float safeMayaScale = mayaScale > 0f ? mayaScale : 1.0f;
        float mayaPx = scaledSize(safeBase, safeMayaScale) * safeDensity;
        float maxPx = safeBase < 23f ? Float.MAX_VALUE : scaledSize(safeBase, 2.0f) * safeDensity;
        float floorPx = 16f * safeDensity;
        float chosen = Math.max(platformSpPx, mayaPx);
        return Math.max(floorPx, Math.min(chosen, maxPx));
    }

    static float effectiveScale(Context c, Style s) {
        if (c == null) return s.scale;
        float sys = c.getResources().getConfiguration().fontScale;
        return Math.max(s.scale, sys > 0f ? sys : 1.0f);
    }

    private static void applyTextSize(TextView v, Context c, Style s, float baseSp) {
        float safeBase = Math.max(16f, baseSp);
        android.util.DisplayMetrics dm = c.getResources().getDisplayMetrics();
        float platformSpPx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, safeBase, dm);
        v.setTextSize(TypedValue.COMPLEX_UNIT_PX, chosenTextSizePx(platformSpPx, safeBase, s.scale, dm.density));
    }

    static TextView text(Context c, Style s, String text, float baseSp, int colour) {
        return text(c, s, text, baseSp, 400, colour);
    }

    static TextView text(Context c, Style s, String text, float baseSp, int weight, int colour) {
        TextView v = new TextView(c);
        v.setText(text);
        applyTextSize(v, c, s, baseSp);
        v.setTypeface(typeface(c, false, weight));
        v.setTextColor(colour);
        return v;
    }

    static TextView secondary(Context c, Style s, String text) {
        return text(c, s, text, 16f, 400, s.p.sub);
    }

    static TextView secondary(Context c, Style s, String text, float baseSp) {
        return text(c, s, text, Math.max(16f, baseSp), 400, s.p.sub);
    }

    static TextView sectionTitle(Context c, Style s, String text) {
        return text(c, s, text, 16f, 600, s.p.sub);
    }

    static TextView heading(Context c, Style s, String text, float baseSp) {
        TextView v = new TextView(c);
        v.setText(text);
        applyTextSize(v, c, s, baseSp);
        v.setTypeface(typeface(c, true, 700));
        v.setTextColor(s.p.ink);
        v.setAccessibilityHeading(true);
        return v;
    }

    /** A rounded pill background (card fill, subtle stroke) shared by inputs and composer containers. */
    static GradientDrawable pill(Context c, int fill, int stroke, int radiusDp) {
        return rounded(fill, stroke, stroke == 0 ? 0 : Math.max(1, dp(c, 1)), dp(c, radiusDp));
    }

    /** Maya's shared text box: ink words, sub hint, rounded card, scaled text and the same padding everywhere. */
    static EditText input(Context c, Style s, String hint, String text, int maxLines) {
        EditText v = inputBase(c, s, hint, text, maxLines);
        v.setBackground(pill(c, s.p.card, s.p.line2, 24));
        v.setPaddingRelative(dp(c, 12), dp(c, 8), dp(c, 12), dp(c, 8));
        return v;
    }

    /** A text box without its own border, for use inside a composer pill. */
    static EditText bareInput(Context c, Style s, String hint, String text, int maxLines) {
        EditText v = inputBase(c, s, hint, text, maxLines);
        v.setBackground(null);
        v.setPaddingRelative(dp(c, 4), dp(c, 8), dp(c, 4), dp(c, 8));
        return v;
    }

    private static EditText inputBase(Context c, Style s, String hint, String text, int maxLines) {
        EditText v = new EditText(c);
        v.setTextColor(s.p.ink);
        v.setHintTextColor(s.p.sub);
        applyTextSize(v, c, s, 17f);
        v.setTypeface(typeface(c, false, 500));
        v.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        // Never switch into the keyboard's full-screen extract box in landscape, which hides Maya's Send button.
        v.setImeOptions(EditorInfo.IME_FLAG_NO_EXTRACT_UI | EditorInfo.IME_FLAG_NO_FULLSCREEN);
        v.setMaxLines(Math.max(1, maxLines));
        v.setMinimumHeight(dp(c, 52));
        if (hint != null) v.setHint(hint);
        v.setText(text == null ? "" : text);
        return v;
    }

    // ------------------------------------------------------------------ screen frame

    /** Maximum height for the bottom actions bar: 46% on tall screens, or up to minRoom when tight (landscape IME). */
    static int actionsCap(int hSize, int minRoom) {
        int h = Math.max(0, hSize);
        if (h == 0) return 0;
        int share = Math.round(h * 0.46f);
        return Math.min(h, Math.max(share, Math.min(h, Math.max(0, minRoom))));
    }

    /** Root with a scrolling middle and an optional actions bar capped at 46% of screen height (kit.actions). */
    static View screen(Context c, Style s, View content, View actions) {
        FrameLayout frame = new FrameLayout(c);
        frame.setBackgroundColor(s.p.bg);
        frame.setFitsSystemWindows(true);
        LinearLayout root = new LinearLayout(c) {
            @Override
            protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
                int hMode = MeasureSpec.getMode(heightMeasureSpec);
                int hSize = MeasureSpec.getSize(heightMeasureSpec);
                if (actions != null && actions.getParent() instanceof ScrollView && hMode != MeasureSpec.UNSPECIFIED) {
                    int maxActions = actionsCap(hSize, dp(c, 220));
                    ScrollView holder = (ScrollView) actions.getParent();
                    holder.measure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(maxActions, MeasureSpec.AT_MOST));
                    View scroll = getChildAt(0);
                    int rest = Math.max(0, hSize - holder.getMeasuredHeight());
                    scroll.measure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(rest, MeasureSpec.EXACTLY));
                    setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), hSize);
                    return;
                }
                super.onMeasure(widthMeasureSpec, heightMeasureSpec);
            }
        };
        root.setOrientation(LinearLayout.VERTICAL);
        ScrollView scroll = new ScrollView(c);
        scroll.setClipToPadding(false);
        scroll.setFillViewport(false);
        scroll.addView(content, new ScrollView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(scroll, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        if (actions != null) {
            ScrollView actionScroll = new ScrollView(c);
            actionScroll.setClipToPadding(false);
            actionScroll.setBackgroundColor(s.p.bg);
            actionScroll.addView(actions, new ScrollView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            root.addView(actionScroll, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        }
        frame.addView(root, new FrameLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT));
        return frame;
    }

    /** The bottom action bar: grows with its buttons but is capped so the middle always keeps scrolling room. */
    static LinearLayout actions(Context c, Style s, View... children) {
        LinearLayout bar = column(c, 10);
        bar.setPadding(dp(c, 20), dp(c, 12), dp(c, 20), dp(c, 16));
        bar.setBackgroundColor(s.p.bg);
        for (View child : children) if (child != null) bar.addView(child, matchWrap());
        return bar;
    }

    // ------------------------------------------------------------------ buttons and icons

    private static final int BTN_MAIN = 0, BTN_SECONDARY = 1, BTN_DANGER = 2, BTN_QUIET = 3, BTN_FIELD = 4;

    static Button mainButton(Context c, Style s, String label, View.OnClickListener l) {
        return button(c, s, label, BTN_MAIN, null, l);
    }

    static Button mainButton(Context c, Style s, String label, String icon, View.OnClickListener l) {
        return button(c, s, label, BTN_MAIN, icon, l);
    }

    static Button secondaryButton(Context c, Style s, String label, View.OnClickListener l) {
        return button(c, s, label, BTN_SECONDARY, null, l);
    }

    static Button secondaryButton(Context c, Style s, String label, String icon, View.OnClickListener l) {
        return button(c, s, label, BTN_SECONDARY, icon, l);
    }

    static Button dangerButton(Context c, Style s, String label, View.OnClickListener l) {
        return button(c, s, label, BTN_DANGER, null, l);
    }

    static Button quietButton(Context c, Style s, String label, View.OnClickListener l) {
        return button(c, s, label, BTN_QUIET, null, l);
    }

    static Button fieldButton(Context c, Style s, String label, View.OnClickListener l) {
        return button(c, s, label, BTN_FIELD, null, l);
    }

    private static Button button(Context c, Style s, String label, int kind, String icon, View.OnClickListener l) {
        int bg, fg, border;
        if (kind == BTN_MAIN) {
            bg = s.p.gold; fg = s.p.onGold; border = s.p.gold;
        } else if (kind == BTN_SECONDARY) {
            bg = s.p.card; fg = s.p.ink; border = s.p.line2;
        } else if (kind == BTN_DANGER) {
            bg = s.p.redBg; fg = s.p.red; border = s.p.redBg;
        } else if (kind == BTN_FIELD) {
            bg = s.p.micBg; fg = s.p.micFg; border = s.p.micBg;
        } else {
            bg = 0x00000000; fg = s.p.blue; border = 0x00000000;
        }
        boolean large = effectiveScale(c, s) > 1.4f;
        Button b = new Button(c);
        b.setAllCaps(false);
        b.setGravity(Gravity.CENTER);
        b.setText(label);
        applyTextSize(b, c, s, 17f);
        b.setTypeface(typeface(c, false, 600));
        b.setTextColor(fg);
        int minH = dp(c, kind == BTN_QUIET ? 48 : (large ? 68 : 54));
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setPadding(dp(c, kind == BTN_QUIET ? 12 : 16), dp(c, 8), dp(c, kind == BTN_QUIET ? 12 : 16), dp(c, 8));
        float radius = dp(c, 27);
        int strokeW = border == 0 ? 0 : Math.max(1, dp(c, 1.5f));
        b.setBackground(ripple(bg, border, strokeW, radius, rippleColor(s)));
        b.setStateListAnimator(null);
        b.setMinHeight(minH);
        b.setMinimumHeight(minH);
        if (icon != null && !icon.isEmpty() && !large) {
            Drawable d = c.getDrawable(iconRes(c, icon));
            if (d != null) {
                d = d.mutate();
                d.setTint(fg);
                b.setCompoundDrawablesRelativeWithIntrinsicBounds(d, null, null, null);
                b.setCompoundDrawablePadding(dp(c, 8));
            }
        }
        b.setLayoutParams(matchWrap());
        if (l != null) b.setOnClickListener(l);
        return b;
    }

    /** A 48dp icon-only button. Every one must have a spoken label for TalkBack. */
    static ImageButton iconButton(Context c, Style s, String iconName, String spokenLabel, int sizeDp, int tint,
                                  View.OnClickListener l) {
        if (spokenLabel == null || spokenLabel.trim().isEmpty()) {
            throw new IllegalArgumentException("An icon-only button needs a spoken label for TalkBack");
        }
        ImageButton b = new ImageButton(c);
        b.setImageResource(iconRes(c, iconName));
        b.setImageTintList(ColorStateList.valueOf(tint));
        b.setScaleType(ImageView.ScaleType.FIT_CENTER);
        int size = Math.max(48, sizeDp);
        int pad = Math.max(0, dp(c, (size - 24) / 2f));
        b.setPadding(pad, pad, pad, pad);
        Drawable sb = selectable(c, true);
        b.setBackground(sb);
        b.setContentDescription(spokenLabel);
        b.setLayoutParams(new LinearLayout.LayoutParams(dp(c, size), dp(c, size)));
        b.setMinimumWidth(dp(c, size));
        b.setMinimumHeight(dp(c, size));
        if (l != null) b.setOnClickListener(l);
        return b;
    }

    /** A round filled icon-only button (the composer's send arrow). Every one needs a spoken label. */
    static ImageButton roundIconButton(Context c, Style s, String iconName, String spokenLabel, int sizeDp,
                                       int bg, int tint, View.OnClickListener l) {
        if (spokenLabel == null || spokenLabel.trim().isEmpty()) {
            throw new IllegalArgumentException("An icon-only button needs a spoken label for TalkBack");
        }
        ImageButton b = new ImageButton(c);
        b.setImageResource(iconRes(c, iconName));
        b.setImageTintList(ColorStateList.valueOf(tint));
        b.setScaleType(ImageView.ScaleType.FIT_CENTER);
        int size = Math.max(48, sizeDp);
        int pad = Math.max(0, dp(c, (size - 24) / 2f));
        b.setPadding(pad, pad, pad, pad);
        b.setBackground(ripple(bg, 0, 0, dp(c, size / 2f), rippleColor(s)));
        b.setContentDescription(spokenLabel);
        b.setLayoutParams(new LinearLayout.LayoutParams(dp(c, size), dp(c, size)));
        b.setMinimumWidth(dp(c, size));
        b.setMinimumHeight(dp(c, size));
        if (l != null) b.setOnClickListener(l);
        return b;
    }

    /** An icon that is not a button (decorative), sized in dp and tinted. */
    static ImageView iconView(Context c, String iconName, int sizeDp, int tint) {
        ImageView v = new ImageView(c);
        v.setImageResource(iconRes(c, iconName));
        v.setImageTintList(ColorStateList.valueOf(tint));
        v.setScaleType(ImageView.ScaleType.FIT_CENTER);
        v.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(c, sizeDp), dp(c, sizeDp)));
        return v;
    }

    /** The rounded 44dp colour tile beside a list row's words (decorative). */
    static FrameLayout iconTile(Context c, String iconName, int sizeDp, int bg, int fg) {
        FrameLayout f = new FrameLayout(c);
        f.setBackground(rounded(bg, 0, 0, dp(c, Math.round(sizeDp * 0.34f))));
        ImageView iv = new ImageView(c);
        iv.setImageResource(iconRes(c, iconName));
        iv.setImageTintList(ColorStateList.valueOf(fg));
        int iconSize = sizeDp < 56 ? 24 : 30;
        f.addView(iv, new FrameLayout.LayoutParams(dp(c, iconSize), dp(c, iconSize), Gravity.CENTER));
        f.setLayoutParams(new LinearLayout.LayoutParams(dp(c, sizeDp), dp(c, sizeDp)));
        f.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return f;
    }

    // ------------------------------------------------------------------ cards, fields, rows, switches

    static LinearLayout card(Context c, Style s, View... children) {
        return card(c, s, 12, children);
    }

    static LinearLayout card(Context c, Style s, int gapDp, View... children) {
        LinearLayout v = column(c, gapDp);
        v.setPadding(dp(c, 16), dp(c, 16), dp(c, 16), dp(c, 16));
        v.setBackground(rounded(s.p.card, s.p.line, Math.max(1, dp(c, 1)), dp(c, 22)));
        v.setClipToOutline(true);
        for (View child : children) if (child != null) v.addView(child, matchWrap());
        return v;
    }

    /** A list card: 10dp by 16dp padding and 8dp gaps between rows (kit.lst). */
    static LinearLayout listCard(Context c, Style s, View... children) {
        LinearLayout v = column(c, 8);
        v.setPadding(dp(c, 16), dp(c, 10), dp(c, 16), dp(c, 10));
        v.setBackground(rounded(s.p.card, s.p.line, Math.max(1, dp(c, 1)), dp(c, 22)));
        v.setClipToOutline(true);
        for (View child : children) if (child != null) v.addView(child, matchWrap());
        return v;
    }

    static View divider(Context c, Style s) {
        View v = new View(c);
        v.setBackgroundColor(s.p.line);
        v.setLayoutParams(new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, dp(c, 1))));
        return v;
    }

    /** The colour field: a top band in FIELD with rounded bottom corners (kit.field). */
    static LinearLayout field(Context c, Style s, View... children) {
        LinearLayout v = column(c, 12);
        v.setPadding(dp(c, 20), dp(c, 28), dp(c, 20), dp(c, 24));
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.RECTANGLE);
        bg.setColor(s.p.field);
        float r = dp(c, 36);
        bg.setCornerRadii(new float[]{0, 0, 0, 0, r, r, r, r});
        v.setBackground(bg);
        for (View child : children) if (child != null) v.addView(child, matchWrap());
        return v;
    }

    static LinearLayout listRow(Context c, Style s, String icon, String title, String subtext, boolean chevron,
                                View.OnClickListener l) {
        return listRow(c, s, icon, s.p.blueBg, s.p.blue, title, subtext, chevron, l);
    }

    static LinearLayout listRow(Context c, Style s, String icon, int tileBg, int tileFg, String title,
                                String subtext, boolean chevron, View.OnClickListener l) {
        LinearLayout r = row(c, 14);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setMinimumHeight(dp(c, 60));
        if (icon != null && !icon.isEmpty()) r.addView(iconTile(c, icon, 44, tileBg, tileFg));
        LinearLayout texts = column(c, 0);
        TextView t = text(c, s, title, 17f, 600, s.p.ink);
        texts.addView(t, matchWrap());
        if (subtext != null && !subtext.isEmpty()) texts.addView(secondary(c, s, subtext), matchWrap());
        r.addView(texts, weightWrap());
        if (chevron) r.addView(iconView(c, "next", 22, s.p.sub));
        if (l != null) {
            r.setClickable(true);
            r.setFocusable(true);
            Drawable sb = selectable(c, false);
            if (sb != null) r.setBackground(sb);
            r.setOnClickListener(l);
        }
        return r;
    }

    /** A row with words on the left and a 60x48dp switch on the right. Exposed as one switch to TalkBack. */
    static LinearLayout switchRow(Context c, Style s, String title, String subtext, boolean on, SwitchListener l) {
        final SwitchView sw = new SwitchView(c, s.p.green, s.p.off, on, title, l);
        sw.setClickable(false);
        sw.setFocusable(false);
        sw.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout r = new LinearLayout(c) {
            @Override
            public CharSequence getAccessibilityClassName() {
                return "android.widget.Switch";
            }

            @Override
            public void onInitializeAccessibilityNodeInfo(android.view.accessibility.AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(info);
                info.setCheckable(true);
                info.setChecked(sw.isChecked());
            }
        };
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setBaselineAligned(false);
        r.setShowDividers(LinearLayout.SHOW_DIVIDER_MIDDLE);
        r.setDividerDrawable(new Gap(dp(c, 10)));
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setMinimumHeight(dp(c, 60));
        LinearLayout texts = column(c, 2);
        texts.addView(text(c, s, title, 17f, 600, s.p.ink), matchWrap());
        if (subtext != null && !subtext.isEmpty()) texts.addView(secondary(c, s, subtext), matchWrap());
        r.addView(texts, weightWrap());
        r.addView(sw, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        r.setClickable(true);
        r.setFocusable(true);
        Drawable sb = selectable(c, false);
        if (sb != null) r.setBackground(sb);
        r.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                sw.toggle();
            }
        });
        return r;
    }

    interface SwitchListener {
        void onChecked(boolean on);
    }

    /** The 54x32 switch inside a 60x48 touch target, with TalkBack reading its label and checked state. */
    static final class SwitchView extends View implements Checkable {
        private final int onColor, offColor;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float density;
        private boolean checked;
        private SwitchListener listener;

        SwitchView(Context c, int onColor, int offColor, boolean on, String label, SwitchListener l) {
            super(c);
            this.onColor = onColor;
            this.offColor = offColor;
            this.checked = on;
            this.listener = l;
            this.density = c.getResources().getDisplayMetrics().density;
            setContentDescription(label);
            setClickable(true);
            setFocusable(true);
            setOnClickListener(new OnClickListener() {
                @Override
                public void onClick(View v) {
                    toggle();
                }
            });
        }

        @Override
        public void toggle() {
            setChecked(!checked);
            if (listener != null) listener.onChecked(checked);
        }

        @Override
        public boolean isChecked() {
            return checked;
        }

        @Override
        public void setChecked(boolean value) {
            if (checked == value) return;
            checked = value;
            invalidate();
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            setMeasuredDimension(Math.max(resolveSize(Math.round(60 * density), widthMeasureSpec), Math.round(60 * density)),
                    Math.max(resolveSize(Math.round(48 * density), heightMeasureSpec), Math.round(48 * density)));
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth(), h = getHeight();
            float trackW = 54 * density, trackH = 32 * density;
            float left = (w - trackW) / 2f, top = (h - trackH) / 2f;
            paint.setColor(checked ? onColor : offColor);
            canvas.drawRoundRect(new RectF(left, top, left + trackW, top + trackH), trackH / 2f, trackH / 2f, paint);
            float thumb = 24 * density;
            float tx = checked ? left + trackW - 4 * density - thumb : left + 4 * density;
            paint.setColor(0xFFFFFFFF);
            canvas.drawCircle(tx + thumb / 2f, top + trackH / 2f, thumb / 2f, paint);
        }

        @Override
        public CharSequence getAccessibilityClassName() {
            return "android.widget.Switch";
        }

        @Override
        public void onInitializeAccessibilityNodeInfo(android.view.accessibility.AccessibilityNodeInfo info) {
            super.onInitializeAccessibilityNodeInfo(info);
            info.setCheckable(true);
            info.setChecked(checked);
        }
    }

    // ------------------------------------------------------------------ top bar, tabs, choices

    static LinearLayout topBar(Context c, Style s, String title, String backLabel, View.OnClickListener back) {
        return topBar(c, s, title, backLabel, back, null);
    }

    static LinearLayout topBar(Context c, Style s, String title, String backLabel, View.OnClickListener back, View right) {
        LinearLayout bar = row(c, 4);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        if (back != null) {
            ImageButton ib = iconButton(c, s, "back", backLabel == null ? "" : backLabel, 48, s.p.ink, back);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(c, 48), dp(c, 48));
            lp.setMarginStart(dp(c, -12));
            bar.addView(ib, lp);
        }
        TextView t = heading(c, s, title, 24f);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        tlp.gravity = Gravity.CENTER_VERTICAL;
        bar.addView(t, tlp);
        if (right != null) bar.addView(right, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        return bar;
    }

    interface TabListener {
        void onTab(String tab);
    }

    static final String TAB_HOME = "home", TAB_ACTIVITY = "act", TAB_YOU = "you";

    /** The three-tab bar: Home, Activity, You. */
    static LinearLayout tabBar(Context c, Style s, String active, TabListener listener) {
        LinearLayout outer = column(c, 0);
        outer.setBackgroundColor(s.p.card);
        View topLine = new View(c);
        topLine.setBackgroundColor(s.p.line);
        outer.addView(topLine, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, dp(c, 1))));
        LinearLayout nav = row(c, 0);
        nav.setPadding(dp(c, 12), dp(c, 4), dp(c, 12), dp(c, 14));
        String[] ids = {TAB_HOME, TAB_ACTIVITY, TAB_YOU};
        String[] icons = {"home", "clock", "user"};
        int[] labels = {R.string.maya_tab_home, R.string.maya_tab_activity, R.string.maya_tab_you};
        for (int i = 0; i < ids.length; i++) {
            final String id = ids[i];
            boolean on = id.equals(active);
            LinearLayout tab = column(c, 2);
            tab.setGravity(Gravity.CENTER_HORIZONTAL);
            tab.setPadding(0, dp(c, 4), 0, dp(c, 4));
            tab.setMinimumHeight(dp(c, 60));
            tab.setClickable(true);
            tab.setFocusable(true);
            FrameLayout pill = new FrameLayout(c);
            pill.setBackground(rounded(on ? s.p.gold : 0x00000000, 0, 0, dp(c, 18)));
            pill.setPadding(dp(c, 22), dp(c, 4), dp(c, 22), dp(c, 4));
            ImageView icon = new ImageView(c);
            icon.setImageResource(iconRes(c, icons[i]));
            icon.setImageTintList(ColorStateList.valueOf(on ? ON_GOLD : s.p.sub));
            icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            pill.addView(icon, new FrameLayout.LayoutParams(dp(c, 24), dp(c, 24)));
            tab.addView(pill, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
            tab.addView(text(c, s, c.getString(labels[i]), 16f, on ? 700 : 600, on ? s.p.ink : s.p.sub),
                    new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
            tab.setSelected(on);
            tab.setContentDescription(c.getString(labels[i]));
            tab.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (listener != null) listener.onTab(id);
                }
            });
            nav.addView(tab, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        }
        outer.addView(nav, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        return outer;
    }

    interface ChoiceListener {
        void onChoice(int index);
    }

    /** Flow layout that wraps items like CSS flex-wrap, sharing each row's spare width evenly. */
    static final class FlowLayout extends ViewGroup {
        private final int gap;
        private final List<Row> rows = new ArrayList<>();

        private static final class Row {
            final List<View> views = new ArrayList<>();
            final List<Integer> widths = new ArrayList<>();
            final List<Integer> heights = new ArrayList<>();
            int height;
        }

        FlowLayout(Context c, int gapPx) {
            super(c);
            this.gap = gapPx;
        }

        @Override
        protected LayoutParams generateDefaultLayoutParams() {
            return new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int widthMode = MeasureSpec.getMode(widthMeasureSpec);
            int widthSize = MeasureSpec.getSize(widthMeasureSpec);
            int available = widthMode == MeasureSpec.UNSPECIFIED
                    ? 100000 : Math.max(0, widthSize - getPaddingLeft() - getPaddingRight());
            int childWidthSpec = MeasureSpec.makeMeasureSpec(available, MeasureSpec.AT_MOST);
            int childHeightSpec = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);
            rows.clear();
            Row row = null;
            int rowWidth = 0;
            for (int i = 0; i < getChildCount(); i++) {
                View child = getChildAt(i);
                if (child.getVisibility() == GONE) continue;
                child.measure(childWidthSpec, childHeightSpec);
                int cw = child.getMeasuredWidth(), ch = child.getMeasuredHeight();
                if (row != null && rowWidth + gap + cw > available) row = null;
                if (row == null) {
                    row = new Row();
                    rows.add(row);
                    rowWidth = 0;
                } else {
                    rowWidth += gap;
                }
                row.views.add(child);
                row.widths.add(cw);
                row.heights.add(ch);
                rowWidth += cw;
                row.height = Math.max(row.height, ch);
            }
            int contentW = 0;
            for (Row r : rows) {
                int n = r.views.size();
                int used = gap * Math.max(0, n - 1);
                for (int w : r.widths) used += w;
                int extra = Math.max(0, available - used);
                int add = n > 0 ? extra / n : 0;
                int rem = n > 0 ? extra % n : 0;
                int rowFinal = gap * Math.max(0, n - 1);
                for (int i = 0; i < n; i++) {
                    int fw = r.widths.get(i) + add + (i < rem ? 1 : 0);
                    r.widths.set(i, fw);
                    r.views.get(i).measure(
                            MeasureSpec.makeMeasureSpec(fw, MeasureSpec.EXACTLY),
                            MeasureSpec.makeMeasureSpec(r.height, MeasureSpec.EXACTLY));
                    rowFinal += fw;
                }
                contentW = Math.max(contentW, rowFinal);
            }
            int totalH = getPaddingTop() + getPaddingBottom();
            for (int i = 0; i < rows.size(); i++) {
                totalH += rows.get(i).height;
                if (i < rows.size() - 1) totalH += gap;
            }
            int w = widthMode == MeasureSpec.UNSPECIFIED ? contentW + getPaddingLeft() + getPaddingRight() : widthSize;
            setMeasuredDimension(w, resolveSize(totalH, heightMeasureSpec));
        }

        @Override
        protected void onLayout(boolean changed, int l, int t, int r, int b) {
            int top = getPaddingTop();
            for (Row row : rows) {
                int x = getPaddingLeft();
                for (int i = 0; i < row.views.size(); i++) {
                    View child = row.views.get(i);
                    int cw = row.widths.get(i);
                    child.layout(x, top, x + cw, top + row.height);
                    x += cw + gap;
                }
                top += row.height + gap;
            }
        }
    }

    /** Exposes a view as one radio choice in a single-select group for TalkBack. */
    static void applyRadioChoice(View view, final boolean checked, final int row, final int col) {
        if (view == null) return;
        view.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override
            public void onInitializeAccessibilityNodeInfo(View host,
                                                          android.view.accessibility.AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName("android.widget.RadioButton");
                info.setCheckable(true);
                info.setChecked(checked);
                info.setCollectionItemInfo(
                        android.view.accessibility.AccessibilityNodeInfo.CollectionItemInfo
                                .obtain(row, 1, col, 1, false, checked));
            }
        });
    }

    /** Marks a container as a single-select choice group for TalkBack. */
    static void applyChoiceGroup(View view, final int rows, final int cols) {
        if (view == null) return;
        view.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override
            public void onInitializeAccessibilityNodeInfo(View host,
                                                          android.view.accessibility.AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setCollectionInfo(
                        android.view.accessibility.AccessibilityNodeInfo.CollectionInfo
                                .obtain(rows, cols, false,
                                        android.view.accessibility.AccessibilityNodeInfo.CollectionInfo.SELECTION_MODE_SINGLE));
            }
        });
    }

    /** A segmented choice: 48dp-tall pills that wrap to the next line when the text is large. */
    static FlowLayout segmented(Context c, Style s, String[] options, int selected, ChoiceListener listener) {
        FlowLayout flow = new FlowLayout(c, dp(c, 8));
        applyChoiceGroup(flow, 1, options.length);
        for (int i = 0; i < options.length; i++) {
            final int index = i;
            boolean on = i == selected;
            Button b = new Button(c);
            b.setAllCaps(false);
            b.setGravity(Gravity.CENTER);
            b.setText(options[i]);
            applyTextSize(b, c, s, 16f);
            b.setTypeface(typeface(c, false, 600));
            b.setTextColor(s.p.ink);
            b.setMinWidth(0);
            b.setMinimumWidth(0);
            b.setMinHeight(0);
            b.setMinimumHeight(0);
            b.setPadding(dp(c, 8), 0, dp(c, 8), 0);
            int minH = dp(c, 48);
            b.setMinHeight(minH);
            b.setMinimumHeight(minH);
            float radius = dp(c, 24);
            int bg = on ? s.p.goldBg : s.p.card;
            int border = on ? s.p.ink : s.p.line2;
            b.setBackground(ripple(bg, border, dp(c, on ? 2 : 1), radius, rippleColor(s)));
            b.setSelected(on);
            applyRadioChoice(b, on, 0, i);
            b.setStateListAnimator(null);
            b.setLayoutParams(new ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            b.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (listener != null) listener.onChoice(index);
                }
            });
            flow.addView(b);
        }
        return flow;
    }

    // ------------------------------------------------------------------ Birdie

    static final String POSE_HELLO = "hello", POSE_LISTEN = "listen", POSE_WORK = "work", POSE_ASK = "ask",
            POSE_CARRY = "carry", POSE_HAPPY = "happy", POSE_SLEEP = "sleep", POSE_POINT = "point",
            POSE_OOPS = "oops", POSE_STAND = "stand", POSE_ASKFILE = "askfile", POSE_ASKPHOTO = "askphoto";

    /** Birdie as a decorative picture (hidden from TalkBack; the words carry the meaning). */
    static ImageView birdie(Context c, int widthDp, String pose) {
        ImageView v = new ImageView(c);
        v.setImageResource(birdieRes(pose));
        v.setScaleType(ImageView.ScaleType.FIT_CENTER);
        v.setContentDescription(null);
        v.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        int w = dp(c, widthDp);
        v.setLayoutParams(new LinearLayout.LayoutParams(w, Math.round(w * 1.05f)));
        return v;
    }

    /** Birdie's face inside a gold circle (Maya's small mark beside chat bubbles, kit.bird). */
    static FrameLayout birdAvatar(Context c, Style s, int sizeDp, String spokenLabel) {
        int px = dp(c, sizeDp);
        FrameLayout f = new FrameLayout(c);
        f.setBackground(oval(s.p.gold));
        f.setClipToOutline(true);
        ImageView iv = new ImageView(c);
        iv.setImageResource(R.drawable.maya_birdie_stand);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        iv.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        int pad = Math.max(0, Math.round(px * 0.08f));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(px + pad * 2, px + pad * 2, Gravity.CENTER_HORIZONTAL | Gravity.TOP);
        lp.topMargin = -Math.round(px * 0.02f);
        f.addView(iv, lp);
        f.setLayoutParams(new LinearLayout.LayoutParams(px, px));
        if (spokenLabel != null && !spokenLabel.trim().isEmpty()) {
            f.setContentDescription(spokenLabel);
        } else {
            f.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        }
        return f;
    }

    /** Step status circle used on Task and TaskFailed (0 = done check, 1 = active route, 2 = failed x). */
    static FrameLayout stepCircle(Context c, Style s, int kind) {
        int bg = kind == 0 ? s.p.greenBg : kind == 1 ? s.p.gold : s.p.redBg;
        int fg = kind == 0 ? s.p.green : kind == 1 ? ON_GOLD : s.p.red;
        String icon = kind == 0 ? "check" : kind == 1 ? "route" : "x";
        int size = dp(c, 34);
        FrameLayout f = new FrameLayout(c);
        f.setBackground(oval(bg));
        ImageView iv = new ImageView(c);
        iv.setImageResource(iconRes(c, icon));
        iv.setImageTintList(ColorStateList.valueOf(fg));
        iv.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        int iconPx = dp(c, kind == 1 ? 19 : 20);
        f.addView(iv, new FrameLayout.LayoutParams(iconPx, iconPx, Gravity.CENTER));
        f.setLayoutParams(new LinearLayout.LayoutParams(size, size));
        f.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return f;
    }

    /** Square action tile used on the Task screen (Watch, Add, Details). */
    static LinearLayout actionTile(Context c, Style s, String icon, String label, View.OnClickListener l) {
        LinearLayout tile = column(c, 6);
        tile.setGravity(Gravity.CENTER);
        tile.setMinimumHeight(dp(c, 84));
        tile.setPadding(dp(c, 6), dp(c, 10), dp(c, 6), dp(c, 10));
        tile.setBackground(ripple(s.p.card, s.p.line, Math.max(1, dp(c, 1)), dp(c, 20), rippleColor(s)));
        tile.addView(iconView(c, icon, 28, s.p.blue),
                new LinearLayout.LayoutParams(dp(c, 28), dp(c, 28)));
        TextView tv = text(c, s, label, 17f, 600, s.p.ink);
        tv.setGravity(Gravity.CENTER);
        tile.addView(tv, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        tile.setClickable(true);
        tile.setFocusable(true);
        if (l != null) tile.setOnClickListener(l);
        return tile;
    }

    /**
     * Advanced hub tile (kit.a): 104dp-tall card with a 30dp icon and a 16sp label, filling its grid cell.
     */
    static LinearLayout hubTile(Context c, Style s, String icon, String label, View.OnClickListener l) {
        LinearLayout tile = column(c, 8);
        tile.setGravity(Gravity.CENTER);
        tile.setMinimumHeight(dp(c, 104));
        tile.setPadding(dp(c, 8), dp(c, 8), dp(c, 8), dp(c, 8));
        tile.setBackground(ripple(s.p.card, s.p.line, Math.max(1, dp(c, 1)), dp(c, 20), rippleColor(s)));
        tile.addView(iconView(c, icon, 30, s.p.blue),
                new LinearLayout.LayoutParams(dp(c, 30), dp(c, 30)));
        TextView tv = text(c, s, label, 16f, 600, s.p.ink);
        tv.setGravity(Gravity.CENTER);
        tile.addView(tv, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        tile.setClickable(true);
        tile.setFocusable(true);
        if (label != null && !label.isEmpty()) tile.setContentDescription(label);
        if (l != null) tile.setOnClickListener(l);
        return tile;
    }

    /**
     * A single-select option card (kit.option_row): 76dp-tall, gold when chosen, with a check mark.
     */
    static LinearLayout choiceRow(Context c, Style s, String title, String subtext, boolean on,
                                  View.OnClickListener l) {
        LinearLayout r = row(c, 12);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setMinimumHeight(dp(c, 76));
        r.setPadding(dp(c, 16), dp(c, 10), dp(c, 16), dp(c, 10));
        int bg = on ? s.p.goldBg : s.p.card;
        int border = on ? s.p.ink : s.p.line2;
        r.setBackground(ripple(bg, border, dp(c, on ? 2 : 1), dp(c, 22), rippleColor(s)));
        LinearLayout texts = column(c, 0);
        TextView t = text(c, s, title, 19f, 700, s.p.ink);
        texts.addView(t, matchWrap());
        if (subtext != null && !subtext.isEmpty()) texts.addView(secondary(c, s, subtext), matchWrap());
        r.addView(texts, weightWrap());
        if (on) r.addView(iconView(c, "check", 22, s.p.ink));
        r.setClickable(true);
        r.setFocusable(true);
        r.setSelected(on);
        if (l != null) r.setOnClickListener(l);
        return r;
    }

    /** Subtle monospace notes card for developer details (Advanced only). */
    static LinearLayout codeCard(Context c, Style s, String content) {
        LinearLayout v = column(c, 4);
        v.setPadding(dp(c, 16), dp(c, 14), dp(c, 16), dp(c, 14));
        v.setBackground(rounded(s.p.chip, s.p.chip, 0, dp(c, 22)));
        TextView tv = new TextView(c);
        tv.setText(content);
        applyTextSize(tv, c, s, 16f);
        tv.setTypeface(Typeface.MONOSPACE);
        tv.setTextColor(s.p.ink);
        tv.setLineSpacing(0f, 1.35f);
        v.addView(tv, matchWrap());
        return v;
    }

    // ------------------------------------------------------------------ microphone button and colour preview

    /** The big "Tap and speak" microphone with Birdie peeking over it (kit.mic_perch). */
    static FrameLayout microphoneButton(Context c, Style s, int sizeDp, String label, View.OnClickListener l) {
        return microphoneButton(c, s, sizeDp, POSE_STAND, label, l);
    }

    static FrameLayout microphoneButton(Context c, Style s, int sizeDp, String pose, String label,
                                        View.OnClickListener l) {
        if (label == null || label.trim().isEmpty()) {
            throw new IllegalArgumentException("The microphone button needs a spoken label for TalkBack");
        }
        int size = Math.max(48, sizeDp);
        int S = dp(c, size);
        FrameLayout root = new FrameLayout(c);
        root.setLayoutParams(new ViewGroup.LayoutParams(S, S));
        root.setMinimumWidth(S);
        root.setMinimumHeight(S);
        root.setContentDescription(label);
        root.setClickable(true);
        root.setFocusable(true);
        if (l != null) root.setOnClickListener(l);
        root.setForeground(new RippleDrawable(ColorStateList.valueOf(rippleColor(s)), null, oval(0xFFFFFFFF)));

        View halo = new View(c);
        halo.setBackground(oval(s.p.field2));
        int haloSize = Math.round(S * 180f / 236f);
        addMicPart(root, halo, haloSize, haloSize, Math.round(S * 28f / 236f), Math.round(S * 56f / 236f));

        ImageView bird = new ImageView(c);
        bird.setImageResource(birdieRes(pose));
        bird.setScaleType(ImageView.ScaleType.FIT_CENTER);
        bird.setContentDescription(null);
        bird.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        int bw = Math.round(S * 180f / 236f);
        int bh = Math.round(S * 160.5f / 236f);
        addMicPart(root, bird, bw, bh, Math.round(S * 28f / 236f), Math.round(S * 1f / 236f));

        View disc = new View(c);
        disc.setBackground(oval(s.p.micBg));
        int discSize = Math.round(S * 144f / 236f);
        addMicPart(root, disc, discSize, discSize, Math.round(S * 46f / 236f), Math.round(S * 80f / 236f));

        // Birdie's two wing tips holding the top of the microphone disc (kit.mic_perch).
        View tips = new View(c) {
            private final Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG);

            @Override
            protected void onDraw(Canvas canvas) {
                float k = getWidth() / 236f;
                tp.setColor(0xFF5AA6D9);
                drawTip(canvas, k, 72f, 48f);
                drawTip(canvas, k, 164f, -48f);
            }

            private void drawTip(Canvas canvas, float k, float cx, float angle) {
                canvas.save();
                canvas.rotate(angle, cx * k, 93f * k);
                canvas.drawOval(new RectF((cx - 11f) * k, (93f - 17f) * k, (cx + 11f) * k, (93f + 17f) * k), tp);
                canvas.restore();
            }
        };
        tips.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        addMicPart(root, tips, S, S, 0, 0);

        ImageView mic = new ImageView(c);
        mic.setImageResource(R.drawable.maya_ic_mic);
        mic.setImageTintList(ColorStateList.valueOf(s.p.micFg));
        mic.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        int ms = Math.round(S * 76f / 236f);
        addMicPart(root, mic, ms, ms, Math.round(S * 80f / 236f), Math.round(S * 114f / 236f));
        return root;
    }

    private static void addMicPart(FrameLayout parent, View child, int w, int h, int x, int y) {
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(w, h);
        lp.leftMargin = x;
        lp.topMargin = y;
        parent.addView(child, lp);
    }

    /** A small picture of Home in the chosen colour, used by the Colours screen cards. */
    static View colourPreview(Context c, String colourName) {
        return new ColourPreview(c, light(colourName));
    }

    private static final class ColourPreview extends View {
        private final Palette p;
        private final Drawable birdie, mic;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path field = new Path();
        private final float density;

        ColourPreview(Context c, Palette p) {
            super(c);
            this.p = p;
            this.density = c.getResources().getDisplayMetrics().density;
            Drawable b = c.getDrawable(R.drawable.maya_birdie_stand);
            Drawable m = c.getDrawable(R.drawable.maya_ic_mic);
            if (m != null) {
                m = m.mutate();
                m.setTint(p.micFg);
            }
            this.birdie = b;
            this.mic = m;
            field.moveTo(0, 14);
            field.quadTo(0, 0, 14, 0);
            field.lineTo(136, 0);
            field.quadTo(150, 0, 150, 14);
            field.lineTo(150, 68);
            field.quadTo(75, 86, 0, 68);
            field.close();
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int w = MeasureSpec.getSize(widthMeasureSpec);
            if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED) w = Math.round(150 * density);
            int h = Math.round(104 * density);
            setMeasuredDimension(w, resolveSize(h, heightMeasureSpec));
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth(), h = getHeight();
            float unit = Math.min(w / (150f * density), h / (104f * density));
            float left = (w - 150f * density * unit) / 2f;
            float top = (h - 104f * density * unit) / 2f;
            canvas.save();
            canvas.translate(left, top);
            canvas.scale(density * unit, density * unit);
            paint.setColor(p.bg);
            canvas.drawRoundRect(new RectF(0, 0, 150, 104), 14, 14, paint);
            paint.setColor(p.field);
            canvas.drawPath(field, paint);
            paint.setColor(p.field2);
            canvas.drawCircle(75, 50, 30, paint);
            if (birdie != null) {
                birdie.setBounds(44, 2, 106, 58);
                birdie.draw(canvas);
            }
            paint.setColor(p.micBg);
            canvas.drawCircle(75, 52, 22, paint);
            if (mic != null) {
                mic.setBounds(63, 40, 87, 64);
                mic.draw(canvas);
            }
            paint.setColor(p.gold);
            canvas.drawRoundRect(new RectF(22, 87, 128, 96), 4.5f, 4.5f, paint);
            canvas.restore();
        }
    }

    // ------------------------------------------------------------------ kit icons and Birdie poses as resources

    private static int iconRes(Context c, String name) {
        if (name == null) throw new IllegalArgumentException("icon name is null");
        switch (name) {
            case "mic": return R.drawable.maya_ic_mic;
            case "chat": return R.drawable.maya_ic_chat;
            case "grid": return R.drawable.maya_ic_grid;
            case "clock": return R.drawable.maya_ic_clock;
            case "user": return R.drawable.maya_ic_user;
            case "home": return R.drawable.maya_ic_home;
            case "plus": return R.drawable.maya_ic_plus;
            case "send": return R.drawable.maya_ic_send;
            case "back": return R.drawable.maya_ic_back;
            case "next": return R.drawable.maya_ic_next;
            case "stop": return R.drawable.maya_ic_stop;
            case "pause": return R.drawable.maya_ic_pause;
            case "phone": return R.drawable.maya_ic_phone;
            case "mail": return R.drawable.maya_ic_mail;
            case "cart": return R.drawable.maya_ic_cart;
            case "check": return R.drawable.maya_ic_check;
            case "x": return R.drawable.maya_ic_x;
            case "photo": return R.drawable.maya_ic_photo;
            case "file": return R.drawable.maya_ic_file;
            case "camera": return R.drawable.maya_ic_camera;
            case "globe": return R.drawable.maya_ic_globe;
            case "screen": return R.drawable.maya_ic_screen;
            case "shield": return R.drawable.maya_ic_shield;
            case "spark": return R.drawable.maya_ic_spark;
            case "volume": return R.drawable.maya_ic_volume;
            case "gear": return R.drawable.maya_ic_gear;
            case "bolt": return R.drawable.maya_ic_bolt;
            case "team": return R.drawable.maya_ic_team;
            case "term": return R.drawable.maya_ic_term;
            case "plug": return R.drawable.maya_ic_plug;
            case "book": return R.drawable.maya_ic_book;
            case "disk": return R.drawable.maya_ic_disk;
            case "search": return R.drawable.maya_ic_search;
            case "hand": return R.drawable.maya_ic_hand;
            case "bell": return R.drawable.maya_ic_bell;
            case "pc": return R.drawable.maya_ic_pc;
            case "repeat": return R.drawable.maya_ic_repeat;
            case "eye": return R.drawable.maya_ic_eye;
            case "warn": return R.drawable.maya_ic_warn;
            case "wifi": return R.drawable.maya_ic_wifi;
            case "lock": return R.drawable.maya_ic_lock;
            case "refresh": return R.drawable.maya_ic_refresh;
            case "trash": return R.drawable.maya_ic_trash;
            case "info": return R.drawable.maya_ic_info;
            case "moon": return R.drawable.maya_ic_moon;
            case "aa": return R.drawable.maya_ic_aa;
            case "pin": return R.drawable.maya_ic_pin;
            case "list": return R.drawable.maya_ic_list;
            case "link": return R.drawable.maya_ic_link;
            case "key": return R.drawable.maya_ic_key;
            case "keyboard": return R.drawable.maya_ic_keyboard;
            case "fullscreen": return R.drawable.maya_ic_fullscreen;
            case "play": return R.drawable.maya_ic_play;
            case "alarm": return R.drawable.maya_ic_alarm;
            case "share": return R.drawable.maya_ic_share;
            case "flag": return R.drawable.maya_ic_flag;
            case "pencil": return R.drawable.maya_ic_pencil;
            case "route": return R.drawable.maya_ic_route;
            case "wifioff": return R.drawable.maya_ic_wifioff;
            case "sun": return R.drawable.maya_ic_sun;
            default: throw new IllegalArgumentException("unknown Maya icon: " + name);
        }
    }

    private static int birdieRes(String pose) {
        if (POSE_HELLO.equals(pose)) return R.drawable.maya_birdie_hello;
        if (POSE_LISTEN.equals(pose)) return R.drawable.maya_birdie_listen;
        if (POSE_WORK.equals(pose)) return R.drawable.maya_birdie_work;
        if (POSE_ASK.equals(pose)) return R.drawable.maya_birdie_ask;
        if (POSE_CARRY.equals(pose)) return R.drawable.maya_birdie_carry;
        if (POSE_HAPPY.equals(pose)) return R.drawable.maya_birdie_happy;
        if (POSE_SLEEP.equals(pose)) return R.drawable.maya_birdie_sleep;
        if (POSE_POINT.equals(pose)) return R.drawable.maya_birdie_point;
        if (POSE_OOPS.equals(pose)) return R.drawable.maya_birdie_oops;
        if (POSE_ASKFILE.equals(pose)) return R.drawable.maya_birdie_askfile;
        if (POSE_ASKPHOTO.equals(pose)) return R.drawable.maya_birdie_askphoto;
        return R.drawable.maya_birdie_stand;
    }

    // ------------------------------------------------------------------ screen helpers used by Look screens

    /** A string with a checked non-empty value (used by builders that must fail early). */
    static String requireLabel(String label, String what) {
        if (label == null || label.trim().isEmpty()) throw new IllegalArgumentException(what + " needs a spoken label");
        return label;
    }
}
