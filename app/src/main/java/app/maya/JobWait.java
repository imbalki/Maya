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
 * Pure Java so all list rules, classification, and crash recovery are JVM-tested; ChatHub only carries them out.
 *
 * <pre>
 * The life of an item. The code below follows this table, and nothing else moves an item.
 *
 * from           | what happens                                                  | to
 * ---------------+---------------------------------------------------------------+-----------------------------------
 * (new words)    | said or typed while the agent's question card is open         | not listed: they answer that card
 * (new words)    | a plain answer ("yes", "no", "ok", "stop", "don't") while an    | not listed: kept in the message box
 *                | approval card is open                                         | (such a card takes a tap)
 * (new words)    | anything longer while an approval card is open                | UNCLEAR
 * (new words)    | clearly a change to the running job                           | not listed: a note to that job
 * (new words)    | clearly a separate new job                                    | WAITING
 * (new words)    | anything else                                                 | UNCLEAR
 * (new words)    | empty once Maya's own added lines are cut away                | not listed: kept in the message box
 * UNCLEAR        | "Change this job" while its job still runs                    | DONE (the words go to that job)
 * UNCLEAR        | "Do it after" while its job still runs                        | WAITING
 * UNCLEAR        | its job ends first (any end), or Maya restarts                | UNCLEAR, job over: choices become
 *                |                                                               | "Do it" and "Remove"; never runs alone
 * UNCLEAR (over) | "Do it" (the owner's tap)                                     | RUNNING now, or WAITING if a job runs
 * WAITING        | a job ends normally, the list is not paused                   | RUNNING (the first waiting one only)
 * WAITING        | Continue (the owner's tap), whatever the last job's outcome   | RUNNING (the first waiting one only)
 * RUNNING        | its job ends normally (done, or the finds wrapped up)         | DONE
 * RUNNING        | its job ends otherwise (Stop, error, limit with no other AI   | NOT_FINISHED, and the list pauses
 *                | left, Maya restarts, it could not start)                      |
 * RUNNING        | handed to another AI, or waits for one                        | RUNNING (not an end)
 * UNCLEAR,       | Remove                                                        | REMOVED
 * WAITING,       |                                                               |
 * NOT_FINISHED   |                                                               |
 * DONE, REMOVED  | the next save                                                 | dropped
 *
 * Paused: set by Stop, by an end that was not normal and by a restart, while items are left; cleared by Continue
 * and once nothing is left. While paused nothing starts by itself. Continue shows while the list is paused, no job
 * runs and an item waits; it hides once an item has started or none is left.
 * Every end of a job (done, wrap-up, error, limit, Stop, its give-up, a wait for another AI given up) reaches the
 * list through one place, ChatHub.jobEnded, which calls jobEnded below. A restart reaches it through fromJson.
 * Own words of a list item's job (whom the owner named, see DirectRules): that item's words, the changes the owner
 * made to it while it ran (a clear change, or "Change this job") and the answers given on question cards during it,
 * nothing else.
 * </pre>
 */
final class JobWait {
    enum Kind { CHANGE, NEW, UNCLEAR }

    /** Where words said or typed while a job runs go (KEEP: back in the message box; IGNORE: a short background scrap). */
    enum Route { QUESTION, KEEP, CHANGE, LIST, IGNORE }

    /** Where words handed to ChatHub.addNote actually went (keeps the box/card up and picks the matching message). */
    enum NotePlace { SENT, QUESTION, CHANGE, WAITING, UNCLEAR, KEPT, IGNORED, CARD_CHANGED }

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
        /** UNCLEAR only: the job it was said during has ended, so its choices are "Do it" and "Remove". */
        boolean jobOver;
        /** RUNNING only: the owner's changes to its job and answers on question cards during it (never saved). */
        final List<String> answers = new ArrayList<>();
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

    /** Phrases that clearly correct the running job (even while a send/approval card waits). */
    private static final String CORRECTION_RE = "(?<![\\p{L}])(?:correction|i\\s+meant|i\\s+mean)(?![\\p{L}])"
            + "|(?<![\\p{L}])change\\s+(?:it|this|that\\s+one|to\\b|(?:the\\s+)?(?:subject|body|message|text|mail|"
            + "e-?mail|recipient|address|time|date|name|title|word)\\s+(?:to|as|into))(?![\\p{L}])"
            + "|(?<![\\p{L}])put\\s+(?:the\\s+)?(?:subject|body|message|text|time|date)\\s+(?:as|to)(?![\\p{L}])"
            + "|(?<![\\p{L}])(?:the\\s+)?(?:subject|body|message|text)\\s+(?:should\\s+be|must\\s+be|should\\s+say|"
            + "needs\\s+to\\s+be)(?![\\p{L}])"
            + "|(?<![\\p{L}])not\\s+(?:a\\s+|an\\s+|the\\s+)?[^.,;!?\\n]{1,48}\\s+but\\s+(?:a\\s+|an\\s+|the\\s+)?"
            + "[^.,;!?\\n]{1,48}";
    private static final Pattern CORRECTION_CLEAR = Pattern.compile("(?i)(?:" + CORRECTION_RE + ")");

    /** Few, exact phrases that clearly mean a change to the currently running job. */
    private static final Pattern CLEAR_CHANGE = Pattern.compile(
            "(?i)(?:^(?:stop|cancel|abort|pause|resume|continue|never\\s*mind|skip\\s+this|change\\s+this)(?:$|\\b)"
                    + "|(?<![\\p{L}-])(?:instead|actually|change\\s+this\\s+job|change\\s+this\\s+task"
                    + "|cancel\\s+this|stop\\s+this|skip\\s+this|not\\s+that\\s+one)(?!\\p{L})"
                    + "|" + CORRECTION_RE + ")");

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

    /**
     * One or two words that are not a control word: background chatter while a job runs. Ignored, never a job.
     * A short answer ("yes", "no"), stop/pause/continue, or anything while a question card is open is not a scrap.
     */
    static boolean isScrap(String raw) {
        String t = VoiceAnswers.clean(ownerWordsOnly(raw));
        if (t.isEmpty()) return false;
        if (clearCorrection(raw)) return false; // "correction" alone is a correction, never a scrap
        int words = t.split(" ").length;
        return words <= 2 && !isControlWords(t);
    }

    /** Words that clearly correct the running job (even while a card waits). */
    static boolean clearCorrection(String raw) {
        return CORRECTION_CLEAR.matcher(ownerWordsOnly(raw)).find() && classify(raw) == Kind.CHANGE;
    }

    /** An approval/answer card is open and these words clearly correct what it is about: close it as CHANGES. */
    static boolean cardCorrection(String raw, boolean approvalOpen) {
        return approvalOpen && clearCorrection(raw);
    }

    /** Stop, pause, continue, resume, yes or no (and their short spoken forms). */
    static boolean isControlWords(String raw) {
        String t = VoiceAnswers.clean(ownerWordsOnly(raw));
        if (t.isEmpty()) return false;
        if (t.matches("(?:stop|pause|continue|resume)(?:\\s+(?:it|now|please))?")) return true;
        VoiceAnswers.Heard h = VoiceAnswers.parse(t);
        return h == VoiceAnswers.Heard.YES || h == VoiceAnswers.Heard.NO || h == VoiceAnswers.Heard.ONCE
                || VoiceAnswers.refuses(t);
    }

    /**
     * Words said or typed while a job runs: an open question card of the chat takes them first (never the list); while
     * an approval card is open a plain answer stays in the message box; a one- or two-word background scrap that is
     * not stop/pause/continue/yes/no is ignored; then a clear change goes to the job, and the rest to the list
     * (when the chat has one).
     */
    static Route route(String raw, boolean questionOpen, boolean approvalOpen, boolean listOn) {
        if (questionOpen) return Route.QUESTION;
        if (approvalOpen && listOn && plainAnswer(raw)) return Route.KEEP;
        if (clearCorrection(raw)) return Route.CHANGE; // before isScrap, even for lone "correction" and a waiting card
        if (approvalOpen && listOn) return Route.LIST; // approval card words stay off the scrap filter
        if (!approvalOpen && isScrap(raw)) return Route.IGNORE;
        if (!listOn || classify(raw) == Kind.CHANGE) return Route.CHANGE;
        return Route.LIST;
    }

    /** How words routed to the list are listed: always UNCLEAR while an approval card is open. */
    static Kind kindFor(String raw, boolean approvalOpen) {
        if (approvalOpen) return Kind.UNCLEAR;
        Kind k = classify(raw);
        return k == Kind.CHANGE ? Kind.UNCLEAR : k;
    }

    /** Resolves where words went while a job ran, so the composer keeps the box/card and toasts match reality. */
    static NotePlace notePlace(Route route, String raw, boolean approvalOpen, boolean questionAnswered) {
        if (route == null) return NotePlace.KEPT;
        switch (route) {
            case IGNORE:
                return NotePlace.IGNORED;
            case QUESTION:
                return questionAnswered ? NotePlace.QUESTION : NotePlace.KEPT;
            case KEEP:
                return NotePlace.KEPT;
            case LIST:
                if (ownerWordsOnly(raw).isEmpty()) return NotePlace.KEPT;
                return kindFor(raw, approvalOpen) == Kind.NEW ? NotePlace.WAITING : NotePlace.UNCLEAR;
            default:
                return NotePlace.CHANGE;
        }
    }

    /** True when Bubble.send() / ChatActivity must keep the words in the box and leave an open approval card up. */
    static boolean keepsComposerAndCard(NotePlace place) {
        return place == NotePlace.KEPT;
    }

    /** Picks the short notice matching where a note actually went (null when nothing should be toasted). */
    static String toastFor(NotePlace place, String changeMsg, String waitingMsg, String unclearMsg, String keptMsg) {
        if (place == null) return null;
        switch (place) {
            case CHANGE:
                return changeMsg;
            case WAITING:
                return waitingMsg;
            case UNCLEAR:
                return unclearMsg;
            case KEPT:
                return keptMsg;
            default:
                return null;
        }
    }

    /** Keeps unsent words in a composer box without doubling them when the box already holds the same text. */
    static String mergeUnsent(String now, String text) {
        String t = text == null ? "" : text.trim();
        String n = now == null ? "" : now.trim();
        if (t.isEmpty()) return now == null ? "" : now;
        if (n.isEmpty() || n.equals(t)) return t;
        return now + "\n" + t;
    }

    /** Stable signature of the visible waiting list and its paused state so Bubble redraws on every change. */
    static String listKey(List<Item> list, boolean paused) {
        StringBuilder sb = new StringBuilder();
        sb.append(paused ? 'P' : 'A');
        if (list != null) {
            for (Item it : list) {
                if (it == null || !it.visible()) continue;
                sb.append('|').append(it.id).append(':').append(it.state.wire).append(':').append(it.jobOver ? '1' : '0');
            }
        }
        return sb.toString();
    }

    /** Plain answers to a card, such as "yes", "no", "ok", "stop", "don't" (up to three words). */
    private static final java.util.Set<String> PLAIN = new java.util.HashSet<>(java.util.Arrays.asList(
            "always", "never", "wait", "hold on", "send", "send it", "allow", "fine", "right", "correct",
            "wrong", "change", "change it", "edit", "skip", "later", "not now", "thanks", "thank you", "alright"));

    static boolean plainAnswer(String raw) {
        String c = VoiceAnswers.clean(ownerWordsOnly(raw));
        if (c.isEmpty() || c.split(" ").length > 3) return false;
        VoiceAnswers.Heard h = VoiceAnswers.parse(c);
        return h == VoiceAnswers.Heard.YES || h == VoiceAnswers.Heard.NO || h == VoiceAnswers.Heard.ONCE
                || PLAIN.contains(c) || PLAIN.contains(c.replaceFirst("^(please|ok|okay) ", ""));
    }

    /**
     * Adds a new item (full text preserved) to the single list as WAITING (NEW) or UNCLEAR. Null when nothing is
     * left once Maya's own lines are cut away: the caller keeps the original words in the message box.
     */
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
     * If its job is still running, marks the item DONE (handed to the running job) and returns it.
     * If that job already ended (a tap that crossed the end), moves it to WAITING, as "Do it" does.
     */
    static Item chooseChange(List<Item> list, String id, boolean jobStillRunning) {
        Item it = find(list, id);
        if (it == null || it.state != State.UNCLEAR) return null;
        it.state = jobStillRunning && !it.jobOver ? State.DONE : State.WAITING;
        return it;
    }

    /** Owner tapped "Do it after" on an UNCLEAR item: moves it to WAITING. */
    static boolean chooseAfter(List<Item> list, String id) {
        Item it = find(list, id);
        if (it == null || it.state != State.UNCLEAR) return false;
        it.state = State.WAITING;
        return true;
    }

    /** Owner tapped "Do it" on an UNCLEAR item whose job ended: WAITING, for ownerStart (or the next normal end). */
    static Item chooseDoIt(List<Item> list, String id) {
        Item it = find(list, id);
        if (it == null || it.state != State.UNCLEAR) return null;
        it.state = State.WAITING;
        return it;
    }

    /**
     * A job ended (normal: it finished or its finds were wrapped up; else Stop, error, limit, could not start).
     * RUNNING becomes DONE or NOT_FINISHED; UNCLEAR stays UNCLEAR and its job is over (it never runs by itself).
     * Returns whether the list is paused now.
     */
    static boolean jobEnded(List<Item> list, boolean paused, boolean normal) {
        if (list == null) return paused;
        for (Item it : list) {
            if (it.state == State.RUNNING) it.state = normal ? State.DONE : State.NOT_FINISHED;
            else if (it.state == State.UNCLEAR) it.jobOver = true;
        }
        if (!hasActive(list)) return false;
        return paused || !normal;
    }

    /** After jobEnded: whether the first waiting item starts by itself now. */
    static boolean startsByItself(List<Item> list, boolean paused, boolean normal) {
        return normal && !paused && hasWaiting(list);
    }

    /**
     * Claims the first WAITING item as RUNNING (never more than one, never joining several), by itself after a
     * normal end. Refuses to start when paused, stopped, or another job is already running.
     */
    static Item startNextWaiting(List<Item> list, boolean paused, boolean stopped, boolean running) {
        if (paused || stopped) return null;
        return ownerStart(list, null, running);
    }

    /**
     * The owner's tap (Continue: id null, the first waiting item; "Do it": that item) claims it as RUNNING,
     * whatever the last job's outcome and the pause. Never while a job runs or another item runs.
     */
    static Item ownerStart(List<Item> list, String id, boolean running) {
        if (list == null || running) return null;
        for (Item it : list) {
            if (it.state == State.RUNNING) return null;
        }
        for (Item it : list) {
            if (it.persisted && it.state == State.WAITING && (id == null || id.equals(it.id))) {
                it.state = State.RUNNING;
                it.answers.clear();
                return it;
            }
        }
        return null;
    }

    /** The owner answered a question card while a list item's job runs: those words are that job's too. */
    static boolean cardAnswered(List<Item> list, String answer) {
        if (list == null || answer == null) return false;
        String a = answer.trim();
        if (!a.startsWith("ANSWER")) return false; // (NO ANSWER, closed or stopped: nothing the owner said)
        int open = a.indexOf('\u201c'), close = a.lastIndexOf('\u201d');
        if (open >= 0 && close > open) a = a.substring(open + 1, close);
        else a = a.substring(a.indexOf(':') + 1);
        a = a.trim();
        if (a.isEmpty()) return false;
        for (Item it : list) {
            if (it.state == State.RUNNING) {
                it.answers.add(a);
                return true;
            }
        }
        return false;
    }

    /** The owner changed the running list item's job (a clear change, or "Change this job"): their own words for it. */
    static boolean ownerChanged(List<Item> list, String words) {
        if (list == null) return false;
        String w = ownerWordsOnly(words);
        if (w.isEmpty()) return false;
        for (Item it : list) {
            if (it.state == State.RUNNING) {
                it.answers.add(w);
                return true;
            }
        }
        return false;
    }

    /** The owner's own words of the job of the running list item, or null when no list item runs. */
    static String ownWords(List<Item> list) {
        if (list == null) return null;
        for (Item it : list) {
            if (it.state != State.RUNNING) continue;
            List<String> words = new ArrayList<>();
            words.add(it.text);
            words.addAll(it.answers);
            return String.join("\n", words);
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
     * Restart rule (see the table): any RUNNING item becomes NOT_FINISHED, an UNCLEAR item stays UNCLEAR with its
     * job over (it waits for the owner's tap), and if any active item exists the list starts paused so nothing runs
     * by itself after restart.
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
                    Item item = new Item(id, text, at, st, spoken);
                    item.jobOver = st == State.UNCLEAR;
                    items.add(item);
                }
            }
            if (!items.isEmpty()) paused = true;
            return new Loaded(items, paused);
        } catch (Throwable ignored) {
            return new Loaded(new ArrayList<>(), false);
        }
    }
}
