package app.maya;

import java.net.URLEncoder;
import java.util.Locale;

/**
 * Pure-Java rules for {@code open_chat}: opens a WhatsApp or WhatsApp Business chat directly by intent with
 * optional pre-filled text or picture, checks that the chat is open afterwards, and never sends.
 */
final class OpenChat {
    static final String NAME = "open_chat";
    static final String WHATSAPP = "com.whatsapp";
    static final String WHATSAPP_BUSINESS = "com.whatsapp.w4b";

    private OpenChat() {
    }

    /** Maps a requested app name or package to WhatsApp or WhatsApp Business, else null. */
    static String resolvePackage(String app) {
        if (app == null || app.trim().isEmpty()) return WHATSAPP;
        String a = app.trim().toLowerCase(Locale.ROOT).replace('_', ' ').replace('-', ' ').replaceAll("\\s+", " ");
        if ("whatsapp".equals(a) || "wa".equals(a) || "whats app".equals(a) || WHATSAPP.equals(a)) return WHATSAPP;
        if ("whatsapp business".equals(a) || "wa business".equals(a) || "whats app business".equals(a)
                || "w4b".equals(a) || WHATSAPP_BUSINESS.equals(a)) return WHATSAPP_BUSINESS;
        return null;
    }

    static String appLabel(String pkg) {
        if (WHATSAPP_BUSINESS.equals(pkg)) return "WhatsApp Business";
        if (WHATSAPP.equals(pkg)) return "WhatsApp";
        return pkg == null ? "" : pkg;
    }

    /** First valid 2-letter ISO country code: SIM, then network, then phone locale. */
    static String pickRegion(String simCountry, String networkCountry, String localeCountry) {
        for (String c : new String[]{simCountry, networkCountry, localeCountry}) {
            if (c == null) continue;
            String t = c.trim().toUpperCase(Locale.US);
            if (t.length() == 2 && Character.isLetter(t.charAt(0)) && Character.isLetter(t.charAt(1))) return t;
        }
        return null;
    }

    /** International digits without '+' (7 to 15 digits), else null. */
    static String waDigits(String e164) {
        if (e164 == null) return null;
        String t = e164.trim();
        if (!t.startsWith("+")) return null;
        String d = t.replaceAll("[^0-9]", "");
        return d.length() >= 7 && d.length() <= 15 ? d : null;
    }

    /** WhatsApp JID extra for ACTION_SEND with a picture: {@code <digits>@s.whatsapp.net}. */
    static String waJid(String e164) {
        String d = waDigits(e164);
        return d == null ? null : d + "@s.whatsapp.net";
    }

    /** WhatsApp VIEW link for opening a chat (with optional pre-filled text). */
    static String waMeUrl(String e164, String text) {
        String d = waDigits(e164);
        if (d == null) return null;
        if (text == null || text.isEmpty()) return "https://wa.me/" + d;
        try {
            return "https://wa.me/" + d + "?text=" + URLEncoder.encode(text, "UTF-8").replace("+", "%20");
        } catch (Exception e) {
            return "https://wa.me/" + d;
        }
    }

    /** What the Android side needs to fire the intent (never logged). */
    static final class Plan {
        final String pkg, appName, waUrl, jid, text, picture;
        final boolean withPicture;

        Plan(String pkg, String appName, String waUrl, String jid, String text, String picture, boolean withPicture) {
            this.pkg = pkg;
            this.appName = appName;
            this.waUrl = waUrl;
            this.jid = jid;
            this.text = text;
            this.picture = picture;
            this.withPicture = withPicture;
        }
    }

    static Plan buildPlan(String app, String e164, String text, String picture) {
        String pkg = resolvePackage(app);
        if (pkg == null) return null;
        String cleanText = text == null ? "" : text;
        String cleanPic = picture == null ? "" : picture.trim();
        if (!cleanPic.isEmpty()) {
            String jid = waJid(e164);
            if (jid == null) return null;
            return new Plan(pkg, appLabel(pkg), null, jid, cleanText, cleanPic, true);
        }
        String url = waMeUrl(e164, cleanText);
        if (url == null) return null;
        return new Plan(pkg, appLabel(pkg), url, null, cleanText, null, false);
    }

    /** Result of checking the screen after firing the intent. */
    static final class Check {
        final boolean ok;
        final String message;

        Check(boolean ok, String message) {
            this.ok = ok;
            this.message = message;
        }
    }

    /**
     * Checks that the requested WhatsApp app is in front with a chat (or media send screen for a picture) open.
     * Never sends: the AI reads the fresh screen and presses Send when ready (Maya asks on a card).
     */
    static Check verifyOpened(String frontPkg, String expectedPkg, String screenText, boolean withPicture, boolean withText) {
        String appName = appLabel(expectedPkg);
        if (expectedPkg == null || !expectedPkg.equals(frontPkg)) {
            return new Check(false, appName + " did not come to the front. Check the screen below and go the normal way.");
        }
        if (screenText == null || screenText.trim().isEmpty()) {
            return new Check(false, appName + " is in front, but Maya could not read the screen to confirm the chat is open. Check the screen below before acting.");
        }
        String low = screenText.toLowerCase(Locale.ROOT);
        if (low.contains("isn't on whatsapp") || low.contains("is not on whatsapp") || low.contains("not on whatsapp")
                || low.contains("phone number shared via url is invalid") || low.contains("invite to whatsapp")
                || low.contains("couldn't find") || low.contains("no account found")) {
            return new Check(false, appName + " opened, but this contact or number is not available on " + appName
                    + ". Check the screen below and tell the user.");
        }
        if (withPicture) {
            boolean picker = isSendToListScreen(screenText);
            boolean preview = hasPicturePreviewControls(low);
            boolean normalChat = looksLikeNormalChat(low);
            boolean mediaScreen = !picker && preview && !normalChat;
            if (!mediaScreen) {
                return new Check(false, appName + " opened, but the picture is not attached yet (no picture preview "
                        + "or caption screen is visible). Do not tap a name in a \"Send to\" list, because that can "
                        + "send right away without a Send button. Check the screen below and attach the picture from "
                        + "inside the chat or ask the user.");
            }
            return new Check(true, "Opened " + appName + " with the picture ready for that contact. Nothing has been sent yet: check the screen below and tap Send when ready (Maya asks on a card).");
        }
        boolean hasChatControls = low.contains("type a message") || low.contains("voice message")
                || low.contains("video call") || low.contains("voice call") || low.contains("attach")
                || (low.contains("emoji") && low.contains("send"))
                || (low.contains("message") && (low.contains("send") || low.contains("emoji") || low.contains("camera")));
        boolean looksLikeHomeList = low.contains("chats") && (low.contains("updates") || low.contains("status"))
                && low.contains("calls") && !hasChatControls;
        if (looksLikeHomeList || !hasChatControls) {
            return new Check(false, appName + " opened, but a chat does not appear open. Check the screen below and continue the normal way.");
        }
        return new Check(true, "Opened the chat in " + appName + (withText ? " with the text filled in" : "")
                + ". Nothing has been sent yet: read the screen below (to reply, read the last messages first) and tap Send when ready (Maya asks on a card).");
    }

    /** True when the screen shows real picture preview or caption controls (not a normal chat or Send-to picker). */
    static boolean hasPicturePreviewControls(String low) {
        if (low == null || low.isEmpty()) return false;
        if (low.contains("add a caption") || low.contains("add caption") || low.contains("write a caption")
                || low.matches("(?s).*\\bcaption\\b.*")) return true;
        if (low.contains("crop and rotate") || low.contains("view once") || low.contains("set view once")
                || low.contains("photo preview") || low.contains("image preview")
                || low.contains("remove photo") || low.contains("remove image") || low.contains("remove picture")) {
            return true;
        }
        return low.contains("crop") && (low.contains("rotate") || low.contains("draw") || low.contains("hd") || low.contains("send"));
    }

    /** True when the screen shows normal text-chat controls rather than a picture preview. */
    private static boolean looksLikeNormalChat(String low) {
        return low.contains("type a message") || low.contains("voice message")
                || low.contains("video call") || low.contains("voice call") || low.contains("attach");
    }

    /** True when the screen is a recipient picker ("Send to", "Forward to", "Frequently contacted", "Recent chats"). */
    static boolean isSendToListScreen(String screenText) {
        if (screenText == null || screenText.trim().isEmpty()) return false;
        String low = screenText.toLowerCase(Locale.ROOT);
        if (hasPicturePreviewControls(low)) return false;
        return low.contains("send to") || low.contains("forward to")
                || low.contains("frequently contacted") || low.contains("recent chats")
                || low.contains("contacts on whatsapp");
    }

    /**
     * True when tapping this item on a "Send to" / "Forward to" recipient list in a chat/share app can send without
     * a separate Send button and must therefore go through the usual send card. Harmless nav (Back/Cancel/Search)
     * and text fields stay allowed.
     */
    static boolean isSendToListTap(boolean messagingApp, String screenText, String label, String viewId, boolean textBox) {
        if (!messagingApp || textBox) return false;
        if (!isSendToListScreen(screenText)) return false;
        return !Guard.isHarmlessNav(label, viewId);
    }
}
