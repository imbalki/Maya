package app.maya;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/** What Maya can tell of a thing that has no name: what it looks like and where it is, for the card about it. */
final class NamelessSpot {
    /** Apps whose player only plays: pressing its picture pauses it or shows its buttons. */
    private static final Set<String> VIDEO_APPS = new HashSet<>(Arrays.asList("com.google.android.youtube"));

    private static final Pattern PLAYER = Pattern.compile(
            "(?i)(?:^|[^a-z])(?:video|watch|reel|shorts)?[ _-]?(?:player|video)(?:[ _-]?(?:view|surface|container|page|area|overlay))?(?:$|[^a-z])");
    /** An id that says a press does more than play. */
    private static final Pattern ACTING_ID = Pattern.compile(
            "(?i)send|share|post(?!er)|publish|delete|remove|invite|call|message|comment|reply|subscribe|join|buy|pay|shop|product|ad_|cta|upload|record|camera");

    /** "the middle of the video", "a button near the top right of the screen". x, y: where the finger goes. */
    static String words(ScreenWalk.N target, ScreenWalk.N hit, List<ScreenWalk.Win> windows, int x, int y, int screenW,
                        int screenH, long deadlineNs) {
        ScreenWalk.N on = hit != null ? hit : target;
        if (on == null) return null;
        ScreenWalk.N press = ScreenWalk.press(on), thing = press != null ? press : on;
        if (large(thing, screenW, screenH) && player(thing, windows, screenW, screenH, deadlineNs)) {
            return "the " + part(x, y, thing.l(), thing.t(), thing.r(), thing.b()) + " of the video";
        }
        String cls = last(thing.className()) + " " + last(on.className());
        String at = "near the " + part(x, y, 0, 0, screenW, screenH) + " of the screen";
        if (thing.editable()) return "a box to write in " + at;
        if (large(thing, screenW, screenH)) {
            return cls.contains("image") ? "the " + part(x, y, thing.l(), thing.t(), thing.r(), thing.b()) + " of a picture"
                    : "a spot " + at;
        }
        return (press != null || cls.contains("button") ? "a button " : "a spot ") + at;
    }

    /** The part of the box the point is in, by thirds: "top left", "middle", "bottom". */
    static String part(int x, int y, int l, int t, int r, int b) {
        int col = third(x - l, r - l), row = third(y - t, b - t);
        String v = row == 0 ? "top" : row == 2 ? "bottom" : "", h = col == 0 ? "left" : col == 2 ? "right" : "";
        return v.isEmpty() && h.isEmpty() ? "middle" : (v + " " + h).trim();
    }

    private static int third(int at, int size) {
        return size <= 0 ? 1 : Math.max(0, Math.min(2, at * 3 / size));
    }

    /**
     * A press on the picture of a video player, which plays, pauses or shows the player's buttons: it sends nothing.
     * Only in the listed app's own screen, on the big picture itself with no name on it, with no words waiting in
     * any box, and on a screen that was read to the end. Everything else keeps its question.
     */
    static boolean plainVideoPress(ScreenWalk.N target, ScreenWalk.N hit, List<ScreenWalk.Win> windows, int screenW,
                                   int screenH, long deadlineNs) {
        ScreenWalk.N on = hit != null ? hit : target;
        if (target == null || !VIDEO_APPS.contains(target.pkg()) || !target.pkg().equals(on.pkg())) return false;
        ScreenWalk.N press = ScreenWalk.press(on), thing = press != null ? press : on;
        ScreenWalk.N aimed = ScreenWalk.press(target);
        // (the thing aimed at is the one the finger lands on)
        if (aimed == null ? press != null : press == null || !aimed.sameAs(press)) return false;
        for (ScreenWalk.N n : new ScreenWalk.N[]{target, on, thing}) {
            String id = n.viewId() == null ? "" : n.viewId();
            if (n.editable() || n.ranged() || !ScreenWalk.appOwn(n) || !ScreenWalk.nameless(n)
                    || ScreenWalk.isSliderLike(n) || ScreenWalk.isSwitchLike(n) || ScreenWalk.isDraggable(n)
                    || ACTING_ID.matcher(id.substring(id.lastIndexOf('/') + 1)).find()) return false;
        }
        if (!large(thing, screenW, screenH) || !player(thing, windows, screenW, screenH, deadlineNs)) return false;
        return !ScreenWalk.unsentWords(windows, deadlineNs);
    }

    /** Most of the screen's width, and a good part of its height. */
    private static boolean large(ScreenWalk.N n, int screenW, int screenH) {
        long w = n.r() - n.l(), h = n.b() - n.t();
        return w > 0 && h > 0 && w * 2 >= screenW && w * h * 7 >= (long) screenW * screenH;
    }

    /**
     * Is this big thing a video's picture? It is called a player, lies in one of about its own size, or has the bar of
     * a player's time along it. False too when the window couldn't be read to the end.
     */
    private static boolean player(ScreenWalk.N thing, List<ScreenWalk.Win> windows, int screenW, int screenH, long deadlineNs) {
        if (calledPlayer(thing) || ScreenWalk.webViewClass(thing)) return !ScreenWalk.webViewClass(thing);
        ScreenWalk.N root = thing;
        for (int i = 0; i < 60 && root.parent() != null; i++) root = root.parent();
        List<ScreenWalk.N> todo = new ArrayList<>();
        todo.add(root);
        boolean found = false;
        for (int seen = 0; !todo.isEmpty(); seen++) {
            if (seen > ScreenDecision.MAX_VISIT || System.nanoTime() - deadlineNs > 0) return false;
            ScreenWalk.N n = todo.remove(todo.size() - 1);
            if (!n.visible()) continue;
            if (calledPlayer(n) && around(n, thing)) found = true;
            if ((n.ranged() || last(n.className()).contains("seekbar")) && along(n, thing, screenH)) found = true;
            for (int i = 0; i < n.childCount(); i++) if (n.child(i) != null) todo.add(n.child(i));
        }
        return found;
    }

    private static boolean calledPlayer(ScreenWalk.N n) {
        String id = n.viewId() == null ? "" : n.viewId(), cls = last(n.className()), d = n.desc() == null ? "" : n.desc();
        return PLAYER.matcher(id.substring(id.lastIndexOf('/') + 1)).find() || (d.length() <= 30 && PLAYER.matcher(d).find())
                || cls.contains("playerview") || cls.equals("videoview");
    }

    /** The player holds the thing, and is hardly bigger than it: a small button on a video is not its picture. */
    private static boolean around(ScreenWalk.N player, ScreenWalk.N thing) {
        long big = (long) (player.r() - player.l()) * (player.b() - player.t()), own = (long) (thing.r() - thing.l()) * (thing.b() - thing.t());
        return player.l() <= thing.l() && player.t() <= thing.t() && player.r() >= thing.r() && player.b() >= thing.b() && own * 2 >= big;
    }

    /** The time bar runs along the lower edge of the thing, over nearly its whole width. */
    private static boolean along(ScreenWalk.N bar, ScreenWalk.N thing, int screenH) {
        int w = Math.min(bar.r(), thing.r()) - Math.max(bar.l(), thing.l()), y = (bar.t() + bar.b()) / 2;
        return w * 10 >= (thing.r() - thing.l()) * 8 && Math.abs(y - thing.b()) * 25 <= screenH;
    }

    private static String last(String cls) {
        String c = cls == null ? "" : cls;
        return c.substring(c.lastIndexOf('.') + 1).toLowerCase(java.util.Locale.ROOT);
    }

    private NamelessSpot() {
    }
}
