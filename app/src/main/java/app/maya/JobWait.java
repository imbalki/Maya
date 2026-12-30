package app.maya;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Saved per-chat list of requests written or spoken while a job runs.
 * Single source of truth: each item has an id, full text (newlines preserved), timestamp, and state.
 * Pure Java so all queue rules, classification, and crash recovery are JVM-tested.
 */
final class JobWait {
    enum Kind { CHANGE, NEW, UNCLEAR }

    enum State {
        UNCLEAR("unclear"),
        WAITING("waiting"),
        RUNNING("running"),
        DONE("done"),
        REMOVED("removed"),
        NOT_FINISHED("not_finished");

        final String wire;

        State(String wire) {
            this.wire = wire;
        }

        static State fromWire(String s) {
            if (s != null) {
                for (State st : values()) if (st.wire.equals(s)) return st;
            }
            return null;
        }
    }

    static final class Item {
        final String id;
        final String text;
        final long at;
        State state;
        final boolean spoken;
        /** False only while waiting for disk save confirmation before showing in the live block. */
        transient boolean persisted = true;

        Item(String id, String text, long at, State state, boolean spoken) {
            this.id = id;
            this.text = text;
            this.at = at;
            this.state = state;
            this.spoken = spoken;
        }

        boolean visible() {
            return persisted && (state == State.RUNNING || state == State.NOT_FINISHED
                    || state == State.UNCLEAR || state == State.WAITING);
        }
    }

    static final class Loaded {
        final List<Item> items;
        final boolean paused;

        Loaded(List<Item> items, boolean paused) {
            this.items = items;
            this.paused = paused;
        }
    }

    /** Few, exact phrases that clearly mean a change to the currently running job. */
    private static final Pattern CLEAR_CHANGE = Pattern.compile(
            "(?i)(?:^(?:stop|cancel|abort|never\\s*mind|skip\\s+this|change\\s+this)(?:$|\\b)"
                    + "|(?<![\\p{L}-])(?:instead|actually|change\\s+this\\s+job|change\\s+this\\s+task"
                    + "|cancel\\s+this|stop\\s+this|skip\\s+this|not\\s+that\\s+one)(?!\\p{L}))");

    /** Few, exact phrases that clearly mean a separate new job to wait until this one ends. */
    private static final Pattern CLEAR_NEW = Pattern.compile(
            "(?i)(?:^(?:next(?:\\s*[,:\\-]|\\s+)|and\\s+next(?:\\s*[,:\\-]|\\s+))"
                    + "|(?<!\\p{L})(?:after\\s+that|after\\s+this|afterwards|when\\s+you(?:'|’)?re\\s+done"
                    + "|when\\s+you\\s+are\\s+done|when\\s+done|then\\s+also\\s+do|then\\s+also"
                    + "|a\\s+new\\s+job|another\\s+job|separately)(?!\\p{L}))");

    /** Marker prefix for Maya's own live-voice caveat text (never classified as owner words). */
    private static final String APP_MIC_NOTE = "\n\n(These words came through a microphone";
    private static final String APP_LIVE_NOTE = "\n\n(This message was spoken in a live voice call.";

    private JobWait() {
    }

    /** Strips app-added live-voice wrappers so classification inspects only the owner's own words. */
    static String ownerWordsOnly(String raw) {
        if (raw == null) return "";
        String s = raw;
        int mic = s.indexOf(APP_MIC_NOTE);
        if (mic >= 0) s = s.substring(0, mic);
        int live = s.indexOf(APP_LIVE_NOTE);
        if (live >= 0) s = s.substring(0, live);
        if (s.startsWith("[Live voice call] ")) s = s.substring("[Live voice call] ".length());
        return s.trim();
    }

    /** Classifies the owner's own words while a job runs. When in doubt, returns UNCLEAR. */
    static Kind classify(String raw) {
        String t = ownerWordsOnly(raw);
        if (t.isEmpty()) return Kind.UNCLEAR;
        boolean change = CLEAR_CHANGE.matcher(t).find();
        boolean neu = CLEAR_NEW.matcher(t).find();
        if (change && neu) return Kind.UNCLEAR;
        if (change) return Kind.CHANGE;
        if (neu) return Kind.NEW;
        return Kind.UNCLEAR;
    }

    /** Adds a new item (full text preserved) to the single list as WAITING (NEW) or UNCLEAR. */
    static Item add(List<Item> list, String fullText, long nowMs, boolean spoken, Kind kind) {
        String clean = ownerWordsOnly(fullText);
        if (clean.isEmpty()) return null;
        State st = kind == Kind.NEW ? State.WAITING : State.UNCLEAR;
        String id = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        Item item = new Item(id, clean, nowMs, st, spoken);
        list.add(item);
        return item;
    }

    static Item find(List<Item> list, String id) {
        if (list == null || id == null || id.isEmpty()) return null;
        for (Item it : list) if (id.equals(it.id)) return it;
        return null;
    }

    /** Marks an item removed by id (never by parallel array index). Running items cannot be removed mid-run. */
    static boolean remove(List<Item> list, String id) {
        Item it = find(list, id);
        if (it == null || it.state == State.RUNNING || it.state == State.DONE || it.state == State.REMOVED) {
            return false;
        }
        it.state = State.REMOVED;
        return true;
    }

    /**
     * Owner tapped "Change this job" on an UNCLEAR item.
     * If the job is still running, marks the item DONE (handed to running job) and returns it.
     * If the job already ended, moves it to WAITING and returns it so the caller can tell the owner.
     */
    static Item chooseChange(List<Item> list, String id, boolean jobStillRunning) {
        Item it = find(list, id);
        if (it == null || it.state != State.UNCLEAR) return null;
        it.state = jobStillRunning ? State.DONE : State.WAITING;
        return it;
    }

    /** Owner tapped "Do it after" on an UNCLEAR item: moves it to WAITING. */
    static boolean chooseAfter(List<Item> list, String id) {
        Item it = find(list, id);
        if (it == null || it.state != State.UNCLEAR) return false;
        it.state = State.WAITING;
        return true;
    }

    /** When the current job ends before the owner chooses, any UNCLEAR items become WAITING. */
    static boolean promoteUnclearOnJobEnd(List<Item> list) {
        if (list == null) return false;
        boolean changed = false;
        for (Item it : list) {
            if (it.state == State.UNCLEAR) {
                it.state = State.WAITING;
                changed = true;
            }
        }
        return changed;
    }

    /** Marks any RUNNING item DONE (normal end) or NOT_FINISHED (stop, error, crash). */
    static boolean finishRunning(List<Item> list, boolean completedNormally) {
        if (list == null) return false;
        boolean changed = false;
        for (Item it : list) {
            if (it.state == State.RUNNING) {
                it.state = completedNormally ? State.DONE : State.NOT_FINISHED;
                changed = true;
            }
        }
        return changed;
    }

    /**
     * Claims the first WAITING item as RUNNING (never more than one, never joining several).
     * Refuses to start when paused, stopped, or another job is already running.
     */
    static Item startNextWaiting(List<Item> list, boolean paused, boolean stopped, boolean running) {
        if (list == null || paused || stopped || running) return null;
        for (Item it : list) {
            if (it.state == State.RUNNING) return null;
        }
        for (Item it : list) {
            if (it.persisted && it.state == State.WAITING) {
                it.state = State.RUNNING;
                return it;
            }
        }
        return null;
    }

    static List<Item> visible(List<Item> list) {
        List<Item> out = new ArrayList<>();
        if (list == null) return out;
        for (Item it : list) if (it.visible()) out.add(it);
        return out;
    }

    static boolean hasWaiting(List<Item> list) {
        if (list == null) return false;
        for (Item it : list) if (it.persisted && it.state == State.WAITING) return true;
        return false;
    }

    static boolean hasUnclear(List<Item> list) {
        if (list == null) return false;
        for (Item it : list) if (it.persisted && it.state == State.UNCLEAR) return true;
        return false;
    }

    static boolean hasActive(List<Item> list) {
        return !visible(list).isEmpty();
    }

    static boolean canContinue(List<Item> list, boolean paused, boolean running) {
        return paused && !running && hasWaiting(list);
    }

    /** Serializes active items and paused state into a JSONObject, or null when empty and unpaused. */
    static JSONObject toJson(List<Item> list, boolean paused) {
        JSONArray arr = new JSONArray();
        if (list != null) {
            for (Item it : list) {
                if (it == null || it.state == State.DONE || it.state == State.REMOVED) continue;
                try {
                    arr.put(new JSONObject()
                            .put("id", it.id)
                            .put("text", it.text)
                            .put("at", it.at)
                            .put("state", it.state.wire)
                            .put("spoken", it.spoken));
                } catch (Exception ignored) {
                }
            }
        }
        if (arr.length() == 0 && !paused) return null;
        try {
            return new JSONObject().put("paused", paused).put("items", arr);
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * Reads the saved list from chat JSON. Tolerates missing or damaged data without throwing.
     * Crash/restart rule: any RUNNING item becomes NOT_FINISHED, any UNCLEAR item becomes WAITING,
     * and if any active item exists the list starts paused so nothing runs by itself after restart.
     */
    static Loaded fromJson(Object raw) {
        List<Item> items = new ArrayList<>();
        if (!(raw instanceof JSONObject)) return new Loaded(items, false);
        try {
            JSONObject o = (JSONObject) raw;
            boolean paused = o.optBoolean("paused", false);
            JSONArray arr = o.optJSONArray("items");
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject it = arr.optJSONObject(i);
                    if (it == null) continue;
                    String id = it.optString("id", "").trim();
                    String text = it.optString("text", "");
                    long at = it.optLong("at", 0L);
                    State st = State.fromWire(it.optString("state", ""));
                    boolean spoken = it.optBoolean("spoken", false);
                    if (id.isEmpty() || text.isEmpty() || st == null) continue;
                    if (st == State.DONE || st == State.REMOVED) continue;
                    if (st == State.RUNNING) st = State.NOT_FINISHED;
                    else if (st == State.UNCLEAR) st = State.WAITING;
                    items.add(new Item(id, text, at, st, spoken));
                }
            }
            if (!items.isEmpty()) paused = true;
            return new Loaded(items, paused);
        } catch (Throwable ignored) {
            return new Loaded(new ArrayList<>(), false);
        }
    }

    // --- Temporary compatibility wrappers for ChatHub until Commit 2B removes d0ebdd47 callers ---

    static boolean now(String text) {
        return classify(text) != Kind.NEW;
    }

    static String wrap(String text) {
        String t = ownerWordsOnly(text);
        Kind k = classify(text);
        if (k == Kind.CHANGE) return "a change to this job: " + t;
        if (k == Kind.UNCLEAR) return "ask: is this a change to this job, or a new job to do after? " + t;
        return t;
    }

    static List<String> takeNow(List<String> notes) {
        List<String> now = new ArrayList<>();
        if (notes == null) return now;
        List<String> later = new ArrayList<>();
        for (String n : notes) {
            if (now(n)) now.add(wrap(n));
            else later.add(n);
        }
        notes.clear();
        notes.addAll(later);
        return now;
    }

    static String waitingLine(List<String> items) {
        if (items == null || items.isEmpty()) return "";
        StringBuilder b = new StringBuilder("Waiting:");
        int n = 0;
        for (String t : items) {
            String s = ownerWordsOnly(t);
            if (s.isEmpty()) continue;
            n++;
            b.append(' ').append(n).append(". ").append(s);
        }
        return n == 0 ? "" : b.toString();
    }

    static String nextJob(List<String> items) {
        if (items == null || items.isEmpty()) return "";
        StringBuilder b = new StringBuilder("Do these next, in order:");
        int n = 0;
        for (String t : items) {
            String s = ownerWordsOnly(t);
            if (s.isEmpty()) continue;
            n++;
            b.append('\n').append(n).append(". ").append(s);
        }
        return n == 0 ? "" : b.toString();
    }
}
