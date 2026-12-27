package app.maya;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.locks.ReentrantLock;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A text or a call Maya makes itself, without the Messages or Phone app: who it goes to, the card, and going out once.
 * Pure Java; the phone's part is DirectPhone. What it answers the agent never holds a number or a phone-book name.
 */
final class DirectRules {
    private DirectRules() {
    }

    // ------------------------------------------------------------------ who it goes to

    /** The most choices one card shows. */
    static final int MAX_CHOICES = 8;

    /** One number to text or call. name: null when no single contact has it. */
    static final class Target {
        final String name, number;
        /** One certain contact, by its whole name or its number: only then may an Always or Never be saved or count. */
        final boolean sure;
        /** It is that contact's only number: only then does an Always saved for the name count. */
        final boolean only;

        Target(String name, String number, boolean sure, boolean only) {
            this.name = name;
            this.number = number;
            this.sure = sure;
            this.only = only;
        }
    }

    /** One target, several to pick from, or none and why. */
    static final class Found {
        final List<Target> targets;
        final String why;

        private Found(List<Target> targets, String why) {
            this.targets = targets;
            this.why = why;
        }

        static Found none(String why) {
            return new Found(Collections.<Target>emptyList(), why);
        }
    }

    static final String NOBODY = "no contact with a phone number has that name. Ask the user who they mean, or for the number.";
    static final String NO_ACCESS = "Maya may not read the contacts, so it can't tell the number. Ask the user for the number.";
    static final String UNREAD = "Maya couldn't read all the contacts, so it can't be sure who this is. Ask the user for the number.";
    static final String TOO_MANY = "many contacts fit that name. Ask the user for the full name.";
    static final String NOT_GIVEN = "that number is neither in the user's own words nor in the contacts. Ask the user who it is for.";

    /** read: null when Maya may not read the contacts. own: the user's own words for this task, or null. */
    static Found find(String to, ContactNames.Read read, String own, ContactNames.NumberNorm norm, String region) {
        String who = to == null ? "" : to.trim();
        List<ContactNames.Person> people = read == null ? Collections.<ContactNames.Person>emptyList() : read.people;
        if (SendRules.digits(who) != null) {
            List<Target> has = new ArrayList<>();
            for (Target t : all(people, norm, region)) if (same(t.number, who, norm, region)) has.add(t);
            if (has.size() == 1) {
                Target t = has.get(0);
                return new Found(Collections.singletonList(read.complete ? t : new Target(t.name, t.number, false, false)), null);
            }
            if (!has.isEmpty()) return new Found(Collections.singletonList(new Target(null, has.get(0).number, false, false)), null);
            String given = given(who, own, norm, region);
            return given == null ? Found.none(NOT_GIVEN)
                    : new Found(Collections.singletonList(new Target(null, given, false, false)), null);
        }
        if (read == null) return Found.none(NO_ACCESS);
        if (!read.complete) return Found.none(UNREAD);
        String name = SendRules.normName(SendRules.visiblePrefix(who));
        if (name.length() < 2) return Found.none(NOBODY);
        List<Target> whole = new ArrayList<>(), begins = new ArrayList<>();
        for (Target t : all(people, norm, region)) {
            String n = SendRules.normName(t.name);
            if (n.equals(name) && !SendRules.cutShort(who)) whole.add(t);
            else if (n.startsWith(name)) begins.add(new Target(t.name, t.number, false, false)); // a part of a name is never the person
        }
        List<Target> fit = whole.isEmpty() ? begins : whole;
        if (fit.isEmpty()) return Found.none(NOBODY);
        return fit.size() > MAX_CHOICES ? Found.none(TOO_MANY) : new Found(fit, null);
    }

    /** Every contact's numbers, each once (one person is often saved twice). */
    private static List<Target> all(List<ContactNames.Person> people, ContactNames.NumberNorm norm, String region) {
        List<String[]> rows = new ArrayList<>(); // name, compared name, number
        Map<String, List<String>> numbers = new HashMap<>();
        Map<String, Integer> persons = new HashMap<>();
        for (ContactNames.Person p : people) {
            if (p == null || p.name == null) continue;
            String key = SendRules.normName(p.name);
            List<String> known = numbers.computeIfAbsent(key, k -> new ArrayList<>());
            boolean added = false;
            for (String number : p.numbers) {
                if (SendRules.digits(number) == null) continue;
                boolean had = false;
                for (String k : known) had |= same(k, number, norm, region);
                if (had) continue;
                rows.add(new String[]{p.name.trim(), key, number});
                known.add(number);
                added = true;
            }
            if (added) persons.merge(key, 1, Integer::sum);
        }
        List<Target> out = new ArrayList<>();
        for (String[] r : rows) {
            boolean sure = persons.get(r[1]) == 1 && !SendRules.vague(r[0]);
            out.add(new Target(r[0], r[2], sure, sure && numbers.get(r[1]).size() == 1));
        }
        return out;
    }

    private static boolean same(String a, String b, ContactNames.NumberNorm norm, String region) {
        if (!tail(a).equals(tail(b))) return false;
        String x = norm.toE164(a, region), y = norm.toE164(b, region);
        if (x != null && y != null) return x.equals(y);
        return plain(a).equals(plain(b));
    }

    private static String tail(String number) {
        String d = plain(number);
        return d.length() > 7 ? d.substring(d.length() - 7) : d;
    }

    /** What is dialled: the digits, and the + in front. */
    static String plain(String number) {
        String t = number == null ? "" : number.trim();
        return (t.startsWith("+") ? "+" : "") + t.replaceAll("[^0-9]", "");
    }

    private static final Pattern NUMBER = Pattern.compile("\\+?\\d[\\d \\-().\u00a0]{5,}\\d");

    /** This number as the user wrote it, or null. */
    private static String given(String number, String own, ContactNames.NumberNorm norm, String region) {
        Matcher m = NUMBER.matcher(own == null ? "" : own);
        while (m.find()) if (SendRules.digits(m.group()) != null && same(m.group(), number, norm, region)) return m.group();
        return null;
    }

    // ------------------------------------------------------------------ what the user said no to, and what went out

    static final long OUTSIDE_MS = 10 * 60_000L;

    /**
     * Per chat, since the user last wrote something: who they said no to, and what was sent or called. In memory only.
     * mark: which words of the user were the last (null: not known now, so nothing is forgotten).
     */
    static final class Memory {
        private static final class Run {
            String mark;
            long at;
            final Set<String> no = new HashSet<>(), done = new HashSet<>();
            final StringBuilder said = new StringBuilder();
        }

        private final Map<String, Run> runs = new HashMap<>();

        private Run run(String chat, String mark, long now) {
            String k = chat == null ? "" : chat;
            Run r = runs.get(k);
            // (a session outside Maya: the user's words there can't be seen)
            boolean old = r != null && (chat == null ? now - r.at > OUTSIDE_MS : mark != null && r.mark != null && !mark.equals(r.mark));
            if (r == null || old) {
                r = new Run();
                r.at = now;
                runs.put(k, r);
            }
            if (mark != null) r.mark = mark;
            return r;
        }

        /** The user's own answer to a question of the agent's: new words, which may hold a number. */
        synchronized void said(String chat, String mark, String words, long now) {
            Run r = run(chat, mark, now);
            r.no.clear();
            r.done.clear();
            r.said.append('\n').append(words);
        }

        synchronized String words(String chat, String mark, String own, long now) {
            String more = run(chat, mark, now).said.toString();
            return more.isEmpty() ? own : (own == null ? "" : own) + more;
        }

        private static boolean unknown(String who) {
            return who == null || who.trim().isEmpty() || SendRules.cutShort(who);
        }

        /** The user said no. who: the names and numbers it goes by; none known: it could be anyone. */
        synchronized void no(String chat, String mark, SendRules.Channel ch, long now, String... who) {
            Set<String> no = run(chat, mark, now).no;
            boolean any = false;
            for (String w : who) {
                if (unknown(w)) continue;
                no.add(ch + "|" + SendRules.key(w));
                any = true;
            }
            if (!any) no.add(ch + "|");
        }

        /** Did they say no to this one already (or to someone who may be this one)? */
        synchronized boolean refused(String chat, String mark, SendRules.Channel ch, long now, String... who) {
            Set<String> no = run(chat, mark, now).no;
            if (no.contains(ch + "|")) return true;
            boolean known = false;
            for (String w : who) {
                if (unknown(w)) continue;
                known = true;
                if (no.contains(ch + "|" + SendRules.key(w))) return true;
            }
            if (!known) for (String n : no) if (n.startsWith(ch + "|")) return true;
            return false;
        }

        /** Uses up the approval: true once for these words to this number, then false until the user writes again. */
        synchronized boolean claim(String chat, String mark, SendRules.Channel ch, long now, String number, String text) {
            return run(chat, mark, now).done.add(what(ch, number, text));
        }

        /** Were these very words to this number approved already, whatever came of it? */
        synchronized boolean claimed(String chat, String mark, SendRules.Channel ch, long now, String number, String text) {
            return run(chat, mark, now).done.contains(what(ch, number, text));
        }

        private static String what(SendRules.Channel ch, String number, String text) {
            return ch + "|" + plain(number) + "|" + (text == null ? "" : text);
        }
    }

    static final Memory MEMORY = new Memory();

    // ------------------------------------------------------------------ the way from the request to the phone

    enum Pick { THIS_TIME, ALWAYS, NEVER, CHANGE, ONE, WORDS, NO }

    /** What the user answered on a card. words: their own, for WORDS; index: which, for ONE. */
    static final class Answer {
        final Pick pick;
        final String words;
        final int index;
        final CardAnswer.Origin origin;

        Answer(Pick pick, String words, int index, CardAnswer.Origin origin) {
            this.pick = pick;
            this.words = words;
            this.index = index;
            this.origin = origin;
        }
    }

    /** How it went. OUT: every part was passed on (a call: the phone was asked to place it). */
    enum Went { OUT, FAILED, UNSURE }

    interface Phone {
        /** The chat, or null for a session outside Maya. */
        String chat();

        String mark() throws InterruptedException;

        /** The user's words as the call rule reads them. */
        String taskWords() throws InterruptedException;

        /** The user's own words only: none that the agent or another person wrote. */
        String ownWords() throws InterruptedException;

        /** Null: Maya may not read them. ask: Android may ask the user first. */
        ContactNames.Read contacts(boolean ask) throws InterruptedException;

        ContactNames.NumberNorm numbers();

        String region();

        Answer choose(SendRules.Channel ch, List<Target> from) throws InterruptedException;

        /** Android's own permission and the SIM: null when ready, else why not. */
        String ready(SendRules.Channel ch) throws InterruptedException;

        Answer card(SendRules.Channel ch, Target t, String text) throws InterruptedException;

        /** The second tap: one of ApprovalRules.confirmOptions() in words, or null. */
        Answer always(SendRules.Channel ch, Target t) throws InterruptedException;

        Answer newWords(Target t, String text) throws InterruptedException;

        /** The user stopped the task, or nobody waits for this answer any more. */
        boolean over();

        /** Only asks the phone; never tries twice. */
        Went go(SendRules.Channel ch, String number, String text);

        long now();
    }

    /** One text or call at a time: a second one asked for meanwhile first hears what the user said to this one. */
    private static final ReentrantLock ONE = new ReentrantLock();

    static String run(Phone p, SendRules.Store rules, Memory memory, SendRules.Channel ch, String to, String text)
            throws InterruptedException {
        boolean call = ch == SendRules.Channel.CALL;
        if (to == null || to.trim().isEmpty()) return not(ch) + "say who it goes to.";
        if (!call && (text == null || text.trim().isEmpty())) return not(ch) + "give the words of the text.";
        ONE.lockInterruptibly();
        try {
            return run1(p, rules, memory, ch, to.trim(), call ? null : text);
        } finally {
            ONE.unlock();
        }
    }

    private static String run1(Phone p, SendRules.Store rules, Memory memory, SendRules.Channel ch, String to, String text)
            throws InterruptedException {
        String chat = p.chat(), mark = p.mark(), task = p.taskWords();
        if (ch == SendRules.Channel.CALL) {
            String no = SendRules.callRefusal(task);
            if (no != null) return no;
        }
        if (p.over()) return over(ch);
        if (memory.refused(chat, mark, ch, p.now(), to)) return again(ch);
        ContactNames.NumberNorm norm = p.numbers();
        String region = p.region();
        Found f = find(to, p.contacts(SendRules.digits(to) == null), memory.words(chat, mark, p.ownWords(), p.now()), norm, region);
        if (f.why != null) return not(ch) + f.why;
        Target t = f.targets.get(0);
        if (f.targets.size() > 1) {
            Answer a = p.choose(ch, f.targets);
            if (a.pick == Pick.WORDS) return words(ch, a.words);
            if (a.pick != Pick.ONE || a.index < 0 || a.index >= f.targets.size()) {
                List<String> who = new ArrayList<>(Collections.singletonList(to));
                for (Target o : f.targets) who.addAll(Arrays.asList(o.name, o.number));
                memory.no(chat, mark, ch, p.now(), who.toArray(new String[0]));
                return no(ch);
            }
            t = f.targets.get(a.index);
        }
        if (memory.refused(chat, mark, ch, p.now(), t.name, t.number)) return again(ch);
        if (never(rules, ch, t)) return never(ch);
        if (memory.claimed(chat, mark, ch, p.now(), t.number, text)) return ALREADY;
        String unready = p.ready(ch);
        if (unready != null) {
            memory.no(chat, mark, ch, p.now(), to, t.name, t.number); // (not asked again until the user writes)
            return not(ch) + unready;
        }
        String now = text;
        if (!alwaysCounts(rules, ch, t, task, norm, region)) {
            while (true) {
                Answer a = p.card(ch, t, now);
                if (a.pick == Pick.WORDS) return words(ch, a.words);
                if (a.pick == Pick.THIS_TIME) break;
                if (a.pick == Pick.CHANGE && ch != SendRules.Channel.CALL) {
                    Answer w = p.newWords(t, now);
                    if (w.pick == Pick.WORDS && w.words != null && !w.words.trim().isEmpty()) now = w.words;
                    if (w.pick != Pick.NO) continue; // whatever it is now is shown, and only that may go
                } else if (a.pick == Pick.ALWAYS && t.sure) {
                    if (!ApprovalRules.canConfirmAlways(a.origin)) return tap(ch);
                    Answer second = p.always(ch, t);
                    if (second.pick == Pick.WORDS) return words(ch, second.words);
                    ApprovalRules.AfterAlways after = ApprovalRules.afterAlways(second.pick == Pick.ALWAYS ? ApprovalRules.YES_ALWAYS
                            : second.pick == Pick.THIS_TIME ? ApprovalRules.JUST_THIS_TIME : null, a.origin, second.origin);
                    if (after == ApprovalRules.AfterAlways.TAP_REQUIRED) return tap(ch);
                    // kept for this very number: another number of the same name asks
                    if (after == ApprovalRules.AfterAlways.SAVE_AND_GO) rules.put(ch, t.number, SendRules.Choice.ALWAYS);
                    if (after == ApprovalRules.AfterAlways.SAVE_AND_GO || after == ApprovalRules.AfterAlways.GO_ONCE) break;
                } else if (a.pick == Pick.NEVER && t.sure) {
                    rules.put(ch, t.name, SendRules.Choice.NEVER);
                    rules.put(ch, t.number, SendRules.Choice.NEVER);
                }
                memory.no(chat, mark, ch, p.now(), to, t.name, t.number);
                return no(ch);
            }
        }
        if (p.over()) return over(ch);
        if (!memory.claim(chat, mark, ch, p.now(), t.number, now)) return ALREADY;
        return went(ch, p.go(ch, plain(t.number), now));
    }

    private static boolean never(SendRules.Store rules, SendRules.Channel ch, Target t) {
        return rules.neverApplies(ch, t.number) || t.name != null && rules.neverApplies(ch, t.name);
    }

    /** An Always saved for this number, or for the name when it has no other number. */
    static boolean alwaysCounts(SendRules.Store rules, SendRules.Channel ch, Target t, String task,
                                ContactNames.NumberNorm norm, String region) {
        if (!t.sure || never(rules, ch, t)) return false;
        if (!SendRules.alwaysCounts(ch, task, t.name) && !SendRules.alwaysCounts(ch, task, t.number)) return false;
        return rules.alwaysApplies(ch, t.number, norm, region) || t.only && rules.alwaysApplies(ch, t.name, norm, region);
    }

    // ------------------------------------------------------------------ what the agent is told

    static final String ALREADY = "BLOCKED by Maya: this already went out once and isn't repeated. Tell the user; they can ask for it again.";

    private static String not(SendRules.Channel ch) {
        return ch == SendRules.Channel.CALL ? "Not called: " : "Not sent: ";
    }

    private static final String STOP = " Stop this here: don't try again in any way, not in the Messages or Phone app either, and tell the user.";

    static String no(SendRules.Channel ch) {
        return ch == SendRules.Channel.CALL
                ? "BLOCKED by Maya: the user said no to this call (closing the card or not answering is a no). Nobody was called." + STOP
                : "BLOCKED by Maya: the user said no to this text (closing the card or not answering is a no). Nothing was sent." + STOP;
    }

    static String again(SendRules.Channel ch) {
        return "BLOCKED by Maya: this was already refused in this task, so the user isn't asked again. "
                + (ch == SendRules.Channel.CALL ? "Nobody was called." : "Nothing was sent.") + STOP;
    }

    private static String never(SendRules.Channel ch) {
        return "BLOCKED by Maya: the user said never to " + (ch == SendRules.Channel.CALL ? "call" : "text")
                + " this contact (Settings keeps that answer). " + (ch == SendRules.Channel.CALL ? "Nobody was called." : "Nothing was sent.") + STOP;
    }

    private static String tap(SendRules.Channel ch) {
        return not(ch) + "nothing was saved either: Always needs two taps on Maya's card. Ask the user to tap Always and then "
                + "Yes, always on the screen, or to approve just this time.";
    }

    private static String words(SendRules.Channel ch, String words) {
        return not(ch) + "the user answered the card in their own words instead: " + words + " Do what they say; if it's unclear, ask them.";
    }

    private static String over(SendRules.Channel ch) {
        return not(ch) + "the task was stopped, or nobody waited for the answer any more.";
    }

    static String went(SendRules.Channel ch, Went w) {
        if (ch == SendRules.Channel.CALL) {
            return w == Went.OUT ? "The phone was asked to place the call. Maya can't tell whether anyone answers."
                    : w == Went.FAILED ? "Not called: the phone refused the call. Don't try again by yourself; tell the user."
                    : "Maya can't tell whether the call was placed. Don't call again; tell the user to look at the phone.";
        }
        return w == Went.OUT ? "Sent. (Maya can't tell whether it has arrived.)"
                : w == Went.FAILED ? "Not sent: the phone couldn't send the text, and nothing went out. Don't try again by yourself; tell the user."
                : "Maya can't tell whether the text went out, or only a part of it did. Don't send it again; tell the user to look in their Messages app.";
    }

    /** Sent in parts: ok and failed say how many have reported, of all. */
    static Went parts(int all, int ok, int failed) {
        return ok == all ? Went.OUT : failed == all ? Went.FAILED : Went.UNSURE;
    }

    /** A picked option as the chat keeps it: without the number a choice of numbers shows. */
    static String noted(MayaCards.Action action, String option) {
        if (action != MayaCards.Action.MESSAGE && action != MayaCards.Action.CALL || option == null) return option;
        return option.replaceAll("\\s*\u00b7?\\s*\\+?\\d[\\d \\-().\u00a0]{5,}\\d", "");
    }
}
