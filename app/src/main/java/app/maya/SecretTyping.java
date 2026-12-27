package app.maya;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/** Is a box for a password, a PIN, a card or a code? Asked before anything is typed: those are the person's to type. */
final class SecretTyping {
    /** Codes and cards that are no secret. */
    private static final Pattern HARMLESS = Pattern.compile("(?iu)(?<![\\p{L}\\p{M}])(?:(?:postal|post|zip|pin|area|country|dial(?:ing)?|promo(?:tion)?|"
            + "coupon|voucher|discount|offer|referral|product|item|bar|qr|source|colou?r|branch|course)[\\s-]*codes?|"
            + "(?:business|greeting|visiting)\\s+cards?(?!\\s*n))(?![\\p{L}\\p{M}])");
    private static final int LABEL = 80, NODES = 200;

    /** names: what the box is called (its id's name, description, hint, label); types: its input types, by all that tell one. */
    static boolean secret(List<String> names, String... types) {
        for (String t : types) if ("password".equals(t) || "pin".equals(t)) return true;
        for (String name : names) {
            if (name == null || name.trim().isEmpty()) continue;
            String plain = HARMLESS.matcher(SafetyNet.nameWords(name)).replaceAll(" ");
            if (SafetyNet.secretBox(plain, "", "", "")) return true;
        }
        return false;
    }

    /** What the box is called by itself and by the labels beside it; never what is written in it. */
    static List<String> names(ScreenWalk.N box) {
        List<String> out = new ArrayList<>();
        String id = box.viewId() == null ? "" : box.viewId();
        out.add(id.substring(id.lastIndexOf('/') + 1));
        out.add(box.desc());
        out.add(box.hint());
        ScreenWalk.N p = box.parent();
        int[] left = {NODES};
        for (int up = 0; p != null && up < 3; up++, p = p.parent()) labels(p, box, out, left, 0);
        return out;
    }

    /** The short texts right above the box, left of it or lying on it. A list beside it (a chat's messages) holds none. */
    private static void labels(ScreenWalk.N in, ScreenWalk.N box, List<String> out, int[] left, int depth) {
        for (int i = 0; i < in.childCount() && depth < 4; i++) {
            ScreenWalk.N n = in.child(i);
            if (n == null || !n.visible() || n.sameAs(box) || n.editable() || n.clickable() || n.scrollable()) continue;
            if (--left[0] < 0) return;
            if (beside(n, box)) for (String s : new String[]{n.words(), n.desc()}) if (s != null && s.length() <= LABEL) out.add(s);
            labels(n, box, out, left, depth + 1);
        }
    }

    private static boolean beside(ScreenWalk.N n, ScreenWalk.N box) {
        int h = box.b() - box.t(), mid = (n.t() + n.b()) / 2;
        boolean over = n.l() < box.r() && n.r() > box.l() && n.t() < box.t() && n.b() <= box.t() + h / 2 && box.t() - n.b() <= h;
        boolean before = mid >= box.t() && mid <= box.b() && n.l() < box.r();
        return over || before;
    }

    private SecretTyping() {
    }
}
