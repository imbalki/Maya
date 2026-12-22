package app.maya;

import android.accessibilityservice.AccessibilityService;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Point;
import android.graphics.Rect;
import android.hardware.display.DisplayManager;
import android.view.Display;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import app.maya.lite.NodeWalk;
import app.maya.lite.ShotMask;
import java.util.ArrayList;
import java.util.List;

/**
 * AP-1, phone test 13: screenshots with keys, tokens, card numbers and phone numbers blacked out (ShotMask decides
 * what; this reads the screen's items and draws). Used for the Steps screen's pictures, the screenshots agents get,
 * and the screenshot the user asks Maya to save or send (keys only there).
 */
final class ShotRedact {
    /** Items read per window (a long list is cut; what is off the screen isn't in the picture anyway). */
    private static final int MAX_NODES = 700;

    private ShotRedact() {
    }

    /** What one read of the screen found: its items' words and bounds, a lock screen, or an unreadable screen. */
    static final class Reading {
        final List<ShotMask.Item> items = new ArrayList<>();
        boolean secret;
        boolean readable = true;
    }

    /** The items of every window on [displayId] (Maya's own included), and whether the app in front is a lock screen. */
    static Reading read(MayaService svc, int displayId) {
        Reading r = new Reading();
        try {
            List<AccessibilityWindowInfo> ws;
            if (displayId == Display.DEFAULT_DISPLAY) {
                ws = svc.getWindows();
            } else {
                android.util.SparseArray<List<AccessibilityWindowInfo>> all = svc.getWindowsOnAllDisplays();
                ws = all == null ? null : all.get(displayId);
            }
            if (ws == null || ws.isEmpty()) {
                r.readable = false;
                return r;
            }
            AccessibilityWindowInfo front = null;
            for (AccessibilityWindowInfo w : ws) {
                if (w != null && w.getType() == AccessibilityWindowInfo.TYPE_APPLICATION
                        && (front == null || w.getLayer() > front.getLayer())) front = w;
            }
            for (AccessibilityWindowInfo w : ws) {
                if (w == null) continue;
                AccessibilityNodeInfo root = w.getRoot();
                if (root == null) {
                    if (w == front) r.readable = false; // the app in front can't be read: what it shows is unknown
                    continue;
                }
                CharSequence pkgCs = root.getPackageName();
                String pkg = pkgCs == null ? null : pkgCs.toString();
                if (app.maya.approvals.CardButtons.lockPackage(pkg)) r.secret = true;
                boolean isFront = w == front && !svc.getPackageName().equals(pkg);
                List<String> texts = new ArrayList<>();
                boolean[] password = {false};
                NodeWalk.breadthFirst(root, MAX_NODES, MAX_NODES * 2, n -> {
                    int count = n.getChildCount();
                    List<AccessibilityNodeInfo> kids = new ArrayList<>(count);
                    for (int i = 0; i < count; i++) kids.add(n.getChild(i));
                    return kids;
                }, n -> {
                    CharSequence text = n.getText(), desc = n.getContentDescription(), hint = n.getHintText();
                    if (isFront) {
                        if (n.isPassword() && n.isVisibleToUser()) password[0] = true;
                        if (text != null) texts.add(text.toString());
                        if (desc != null) texts.add(desc.toString());
                    }
                    if (!n.isVisibleToUser() || (text == null && desc == null && hint == null)) return;
                    Rect b = new Rect();
                    n.getBoundsInScreen(b);
                    if (b.isEmpty()) return;
                    for (CharSequence cs : new CharSequence[]{text, desc, hint}) {
                        if (cs != null && cs.length() > 0) r.items.add(new ShotMask.Item(cs.toString(), b.left, b.top, b.right, b.bottom));
                    }
                });
                if (isFront) {
                    CharSequence title = w.getTitle();
                    if (app.maya.approvals.CardButtons.secretScreen(pkg, title == null ? null : title.toString(), texts, password[0]))
                        r.secret = true;
                }
            }
        } catch (RuntimeException e) { // windows gone meanwhile: Maya can't tell what the picture shows
            r.readable = false;
        }
        return r;
    }

    /** The width in pixels of display [id] (a chat's hidden screen), or 0 when unknown. */
    static int displayWidth(AccessibilityService svc, int id) {
        try {
            Display d = svc.getSystemService(DisplayManager.class).getDisplay(id);
            if (d == null) return 0;
            Point p = new Point();
            d.getRealSize(p);
            return p.x;
        } catch (RuntimeException e) {
            return 0;
        }
    }

    /**
     * [pic] with a black box, and the masked words, over each item ShotMask covers. [scale]: picture pixels per screen
     * pixel; [phones]: phone numbers too. Returns the picture to use: [pic] itself, or a copy (then [pic] is recycled).
     */
    static Bitmap redact(Bitmap pic, List<ShotMask.Item> items, float scale, boolean phones) {
        return redact(pic, items, scale, phones, null);
    }

    /** The same, keeping readable what the user typed in their own message ([said]: the task; AP-1, phone test 21). */
    static Bitmap redact(Bitmap pic, List<ShotMask.Item> items, float scale, boolean phones, String said) {
        List<ShotMask.Box> boxes = ShotMask.boxes(items, scale, pic.getWidth(), pic.getHeight(), phones, said);
        if (boxes.isEmpty()) return pic;
        Bitmap out = pic;
        if (!pic.isMutable() || pic.getConfig() == Bitmap.Config.HARDWARE) {
            out = pic.copy(Bitmap.Config.ARGB_8888, true);
            pic.recycle();
        }
        Canvas c = new Canvas(out);
        Paint black = new Paint();
        black.setColor(Color.BLACK);
        Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG);
        ink.setColor(Color.WHITE);
        for (ShotMask.Box b : boxes) {
            c.drawRect(b.getLeft(), b.getTop(), b.getRight(), b.getBottom(), black);
            int w = b.getRight() - b.getLeft(), h = b.getBottom() - b.getTop();
            float size = Math.min(h * 0.6f, 48f);
            if (size < 6f) continue;
            ink.setTextSize(size);
            while (size > 6f && ink.measureText(b.getLabel()) > w - 4) ink.setTextSize(size -= 1f);
            c.save();
            c.clipRect(b.getLeft(), b.getTop(), b.getRight(), b.getBottom());
            c.drawText(b.getLabel(), b.getLeft() + 2, b.getTop() + (h + size * 0.7f) / 2f, ink);
            c.restore();
        }
        return out;
    }

    /** A plain picture of this size saying the screen wasn't kept (a lock screen, or a screen Maya couldn't read). */
    static Bitmap placeholder(int w, int h) {
        Bitmap out = Bitmap.createBitmap(Math.max(1, w), Math.max(1, h), Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(out);
        c.drawColor(Color.rgb(43, 43, 43));
        Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG);
        ink.setColor(Color.rgb(200, 200, 200));
        float size = Math.max(10f, w / 20f);
        ink.setTextSize(size);
        while (size > 8f && ink.measureText(ShotMask.PLACEHOLDER) > w - 16) ink.setTextSize(size -= 1f);
        float tw = ink.measureText(ShotMask.PLACEHOLDER);
        c.drawText(ShotMask.PLACEHOLDER, (w - tw) / 2f, h / 2f, ink);
        return out;
    }

    /**
     * The screen as read now, its items blacked out of [pic] (a screenshot of the default display, [scale] picture
     * pixels per screen pixel). No placeholder: for an agent's screenshot and the one the user asked for.
     */
    static Bitmap redactNow(MayaService svc, Bitmap pic, float scale, boolean phones) {
        try {
            Reading r = read(svc, Display.DEFAULT_DISPLAY);
            return redact(pic, r.items, scale, phones);
        } catch (RuntimeException e) {
            return pic;
        }
    }
}
