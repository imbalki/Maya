package app.maya;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/**
 * The screen as it is after an action, given with the action's own answer, so the agent doesn't spend a call and a
 * turn of its model on read_screen. The decisions and the words; Tools reads the screen.
 */
final class FreshScreen {
    private FreshScreen() {
    }

    /** What the tools' descriptions say about it. A lite chat gets none, and its descriptions say so (see lite). */
    static final String NOTE = " The answer ends with the fresh screen and new element ids: no read_screen needed after it.";
    private static final String LITE_NOTE = " Call read_screen to see the result.";

    private static final Set<String> TOOLS = new HashSet<>(Arrays.asList("tap", "long_press", "type_text", "scroll",
            "swipe", "press", "open_app", "open_url", "wait_for", "find", "do_steps"));

    /** Answers after which there is nothing new to show, or the agent has to stop, wait or ask first. */
    private static final String[] NOTHING_TO_SHOW = {"BLOCKED", "DENIED", "STOPPED", "PAUSED", "SCREEN CHANGED",
            "HANDED BACK", // (that answer has the screen in it)
            "The user tapped Stop", "Phone is locked", "No installed app matches ", "Several apps match ",
            "Could not open ", "Not opened", "Say what to wait for", "Maya doesn't press Send", "That's not a link"};

    static boolean tool(String name) {
        return TOOLS.contains(name);
    }

    /** Does this answer get the screen? mayRead: the caller may read the screen now; lite: a small model's chat. */
    static boolean wanted(String tool, String said, boolean lite, boolean mayRead) {
        if (!tool(tool) || lite || !mayRead || said == null) return false;
        for (String s : NOTHING_TO_SHOW) if (said.startsWith(s)) return false;
        return !Tools.MAIL_OPENED.equals(said); // (the person's own draft: Maya's part is done)
    }

    /** Under a screen whose web page has nothing on it yet: never passed off as finished. */
    static final String EMPTY_PAGE = "\n(The web page is still loading: nothing on it can be read yet. Use wait_for with a text you expect.)\n";

    /** The answer without its "call read_screen": the screen comes with it. */
    static String trim(String said) {
        return said.replaceAll(" ?Call read_screen (?:to (?:see (?:the result|the new content|it)|act on it)|before going on)\\.", "")
                .replace("Call read_screen and do the step again", "Do the step again from the screen below")
                .replace(" Call read_screen again.", "")
                .replace(": check it with read_screen.", ": check it below.");
    }

    /**
     * What goes after the answer. body: the screen now; last: what this chat was given last (null: nothing it can go
     * by); extra: a toast and notes; ready: it had come to rest.
     */
    static String part(String body, String last, String extra, boolean ready) {
        String wait = ready ? "" : "(It was still loading or moving when this was read. To wait for something on it, use wait_for.)\n";
        if (same(body, last)) return "\nNOTHING CHANGED on the screen since you last got it: its element ids still work.\n" + wait + extra;
        return "\nThe screen now (use these element ids, the earlier ones are gone):\n" + wait + body + extra;
    }

    /** The same screen, whatever numbers its elements have (they go on counting from one to the next). */
    static boolean same(String body, String last) {
        return last != null && bare(body).equals(bare(last));
    }

    private static String bare(String body) {
        return body.replaceAll("(?m)^( *)\\[\\d+\\]", "$1[]");
    }

    /** A lite chat's tools: their answers don't bring the screen (it would fill a small model), so they don't say so. */
    static JSONArray lite(JSONArray tools) throws JSONException {
        JSONArray out = new JSONArray();
        for (int i = 0; i < tools.length(); i++) {
            JSONObject t = tools.getJSONObject(i);
            String d = t.optString("description");
            out.put(d.contains(NOTE) ? new JSONObject(t.toString()).put("description", d.replace(NOTE, LITE_NOTE)) : t);
        }
        return out;
    }

    /** A step of do_steps that went through but not as meant: the steps after it were planned for something else. */
    static boolean unexpected(String action, String said) {
        if ("type".equals(action)) return said.contains(" The field now reads “") || said.startsWith("Not typed")
                || said.contains(" Enter action not supported here");
        return said.startsWith("Element is not visible");
    }
}
