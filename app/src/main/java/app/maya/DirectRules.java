package app.maya;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.BooleanSupplier;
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

    /** One number to text or call, in international form: shown, compared and dialled as it is. name: null when no single contact has it. */
    static final class Target {
        final String name, number;

        Target(String name, String number) {
            this.name = name;
            this.number = number;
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
    static final String NOT_IN_CONTACTS = "that number is not in contacts. Ask the user who it is for.";
    static final String NAME_NOT_GIVEN = "that name is not in the user's own words. Ask the user who they mean; never guess or use a name from a page.";
    static final String SEVERAL = "several contacts match that name. Ask the user which one.";
    static final String FOUND_ONE = "one saved contact matches. Use send_text or call_contact with the name the user said; do not open Contacts.";

    static final String NO_CODE = "Maya can't tell which country that number is in. Ask the user for the number with its country code (like +1 ...).";

    /** read: null when Maya may not read the contacts. own: the user's own words for this task, or null. */
    static Found find(String to, ContactNames.Read read, String own, ContactNames.NumberNorm norm, String region) {
        String who = to == null ? "" : to.trim();
        List<ContactNames.Person> people = read == null ? Collections.<ContactNames.Person>emptyList() : read.people;
        if (SendRules.digits(who) != null) {
            String number = norm.toE164(who, region);
            if (number == null) return Found.none(NO_CODE);
            Map<String, String> names = new HashMap<>();
            for (ContactNames.Person p : people) {
                if (p == null || p.name == null) continue;
                for (String n : p.numbers) if (same(number, n, norm, region)) names.put(SendRules.normName(p.name), p.name.trim());
            }
            if (names.isEmpty() && !given(number, own, norm, region)) return Found.none(NOT_GIVEN);
            return new Found(Collections.singletonList(new Target(names.size() == 1 ? names.values().iterator().next() : null, number)), null);
        }
        if (read == null) return Found.none(NO_ACCESS);
        if (!read.complete) return Found.none(UNREAD);
        String name = SendRules.normName(SendRules.visiblePrefix(who));
        if (name.length() < 2) return Found.none(NOBODY);
        List<ContactNames.Person> whole = new ArrayList<>(), begins = new ArrayList<>();
        for (ContactNames.Person p : people) {
            if (p == null || p.name == null || !hasNumber(p)) continue;
            String n = SendRules.normName(p.name);
            if (n.equals(name) && !SendRules.cutShort(who)) whole.add(p);
            else if (n.startsWith(name)) begins.add(p); // (the card shows the whole name)
        }
        // each number once: one person is often saved twice
        Map<String, Target> fit = new java.util.LinkedHashMap<>();
        for (ContactNames.Person p : whole.isEmpty() ? begins : whole) {
            for (String n : p.numbers) {
                if (SendRules.digits(n) == null) continue;
                String number = norm.toE164(n, region);
                if (number == null) return Found.none(NO_CODE);
                fit.putIfAbsent(SendRules.normName(p.name) + "|" + number, new Target(p.name.trim(), number));
            }
        }
        if (fit.isEmpty()) return Found.none(NOBODY);
        return fit.size() > MAX_CHOICES ? Found.none(TOO_MANY) : new Found(new ArrayList<>(fit.values()), null);
    }

    /**
     * What the agent is told when it only looks up a person: one, several (ask), or none.
     * Never a number or a phone-book name. Two numbers of one saved person count as one person;
     * an unsaved number (target with null name) says "not in contacts".
     */
    static String lookup(Found f) {
        if (f == null || f.why != null) return f == null ? NOBODY : f.why;
        if (f.targets.isEmpty()) return NOBODY;
        Set<String> people = new HashSet<>();
        for (Target t : f.targets) {
            if (t == null || t.name == null || t.name.trim().isEmpty()) return NOT_IN_CONTACTS;
            people.add(SendRules.normName(t.name));
        }
        if (people.isEmpty()) return NOBODY;
        if (people.size() > 1) return SEVERAL;
        return FOUND_ONE;
    }

    /**
     * contacts_search rule: name must come from the owner's own words (chat or card answer);
     * an unsaved number says "not in contacts"; two numbers of one person count as one person.
     */
    static String search(String to, ContactNames.Read read, String own, ContactNames.NumberNorm norm, String region) {
        String who = to == null ? "" : to.trim();
        if (who.isEmpty()) return NOBODY;
        if (SendRules.digits(who) != null) {
            if (read == null) return NO_ACCESS;
            if (!read.complete) return UNREAD;
            String number = norm.toE164(who, region);
            if (number == null) return NO_CODE;
            Set<String> names = new HashSet<>();
            for (ContactNames.Person p : read.people) {
                if (p == null || p.name == null) continue;
                for (String n : p.numbers) {
                    if (same(number, n, norm, region)) names.add(SendRules.normName(p.name));
                }
            }
            if (names.isEmpty()) return NOT_IN_CONTACTS;
            return names.size() > 1 ? SEVERAL : FOUND_ONE;
        }
        if (!namedInOwnWords(who, own)) return NAME_NOT_GIVEN;
        return lookup(find(who, read, own, norm, region));
    }

    /** True when the searched name appears as whole word(s) in the owner's own words (never a page-scraped name). */
    static boolean namedInOwnWords(String who, String own) {
        if (who == null || own == null) return false;
        String target = wordNorm(SendRules.visiblePrefix(who));
        if (target.length() < 2) return false;
        String words = wordNorm(own);
        return (" " + words + " ").contains(" " + target + " ");
    }

    private static String wordNorm(String s) {
        if (s == null) return "";
        return SendRules.normName(s).replaceAll("[^\\p{L}\\p{N}\\p{M}]+", " ").trim().replaceAll("\\s+", " ");
    }

    private static boolean hasNumber(ContactNames.Person p) {
        for (String n : p.numbers) if (SendRules.digits(n) != null) return true;
        return false;
    }

    /** Is this, as the phone or the user wrote it, that international number? */
    static boolean same(String number, String written, ContactNames.NumberNorm norm, String region) {
        return number.equals(norm.toE164(written, region));
    }

    private static final Pattern NUMBER = Pattern.compile("\\+?\\d[\\d \\-().\u00a0]{5,}\\d");

    /** Did the user write this number themselves? */
    private static boolean given(String number, String own, ContactNames.NumberNorm norm, String region) {
        Matcher m = NUMBER.matcher(own == null ? "" : own);
        while (m.find()) if (SendRules.digits(m.group()) != null && same(number, m.group(), norm, region)) return true;
        return false;
    }

    // ------------------------------------------------------------------ what the user said no to, and what went out

    /** Per chat, in memory only. mark: which words of the user were the last (null: not known now, so nothing is forgotten). */
    static final class Memory {
        /** Since the user last wrote. */
        private static final class Run {
            String mark;
            /** The numbers they said no to. */
            final Set<String> no = new HashSet<>();
            final StringBuilder said = new StringBuilder();
        }

        private final Map<String, Run> runs = new HashMap<>();
        private final Map<String, Went> tries = new HashMap<>();
        private final Map<String, Integer> changes = new HashMap<>();
        private final Set<String> asking = new HashSet<>();

        private Run run(String chat, String mark) {
            Run r = runs.get(chat);
            if (r == null || mark != null && r.mark != null && !mark.equals(r.mark)) runs.put(chat, r = new Run());
            if (mark != null) r.mark = mark;
            return r;
        }

        /** The user's own answer to a question of the agent's: it may hold a number. */
        synchronized void said(String chat, String mark, String words) {
            if (chat != null) run(chat, mark).said.append('\n').append(words);
        }

        synchronized String words(String chat, String mark, String own) {
            String more = chat == null ? "" : run(chat, mark).said.toString();
            return more.isEmpty() ? own : (own == null ? "" : own) + more;
        }

        /** The user said no. (Sessions without a chat share none.) */
        synchronized void no(String chat, String mark, String number) {
            if (chat != null) run(chat, mark).no.add(number);
        }

        synchronized boolean refused(String chat, String mark, String number) {
            return chat != null && run(chat, mark).no.contains(number);
        }

        /** False: this very request is being asked about now. */
        synchronized boolean claim(String request) {
            return asking.add(request);
        }

        synchronized void release(String request) {
            asking.remove(request);
        }

        synchronized void changed(String chat) {
            if (chat != null) changes.merge(chat, 1, Integer::sum);
        }

        synchronized int changes(String chat) {
            return chat == null ? 0 : changes.getOrDefault(chat, 0);
        }

        /** How the last try of the same words to the same number in this chat went, or null. */
        synchronized Went tried(String chat, String what) {
            return chat == null ? null : tries.get(chat + "|" + what);
        }

        synchronized void tried(String chat, String what, Went w) {
            if (chat != null) tries.put(chat + "|" + what, w);
        }
    }

    static final Memory MEMORY = new Memory();

    // ------------------------------------------------------------------ the way from the request to the phone

    /**
     * Shipped: Always for one exact contact in one app, from a tap only. True: every message asks.
     * Tests cover both values. Pay, order, delete and security ask every time either way.
     */
    static final boolean ASK_EVERY_MESSAGE = false;

    enum Pick { THIS_TIME, ALWAYS, NEVER, CHANGE, ONE, WORDS, NO }

    /** What the user answered on a card. words: their own, for WORDS; index: which, for ONE. */
    static final class Answer {
        final Pick pick;
        final String words;
        final int index;
        /** Given with a finger on Maya's card, not said or typed. */
        final boolean tapped;

        Answer(Pick pick, String words, int index) {
            this(pick, words, index, false);
        }

        Answer(Pick pick, String words, int index, boolean tapped) {
            this.tapped = tapped;
            this.pick = pick;
            this.words = words;
            this.index = index;
        }
    }

    /**
     * How it went. OUT: every part was passed on (a call: the phone was asked to place it). FAILED: known to have failed
     * before anything went. NOT_TAKEN: the mobile network didn't take it. CHANGED: something was different just before.
     * ALTERED: the parts were not the approved words.
     */
    enum Went { OUT, FAILED, NOT_TAKEN, UNSURE, CHANGED, ALTERED }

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

        /** earlier: how the same words to the same number went before, or null. */
        Answer card(SendRules.Channel ch, Target t, String text, Went earlier) throws InterruptedException;

        Answer newWords(Target t, String text) throws InterruptedException;

        /** The user stopped the task, or nobody waits for this answer any more. */
        boolean over();

        boolean locked();

        boolean paused();

        /** Does this contact still have this number? */
        boolean has(Target t);

        /** Only asks the phone, never twice, and only if still says so in that very step. */
        Went go(SendRules.Channel ch, String number, String text, BooleanSupplier still) throws InterruptedException;

        /** A line in the chat when a message or call went without a card, so the owner sees it. */
        void notedAlways(SendRules.Channel ch, Target t, String text);

        /** A line in the chat when a contact is set to Never, saying it can be changed on Saved. */
        default void notedNever(SendRules.Channel ch, Target t) {
        }

        /** True when this outgoing text contains a one-time code (scam warning card, never skipped by Always). */
        default boolean hasCode(String text) {
            return OtpRules.needsScamWarning(text, OtpCopy.recentCodes(null));
        }
    }

    /** One text or call at a time: a second one asked for meanwhile first hears what the user said to this one. */
    private static final ReentrantLock ONE = new ReentrantLock();

    static String run(Phone p, SendRules.Store rules, Memory memory, SendRules.Channel ch, String to, String text)
            throws InterruptedException {
        boolean call = ch == SendRules.Channel.CALL;
        if (to == null || to.trim().isEmpty()) return not(ch) + "say who it goes to.";
        if (!call && (text == null || text.trim().isEmpty())) return not(ch) + "give the words of the text.";
        String chat = p.chat(), request = chat + "|" + ch + "|" + to.trim() + "|" + text;
        if (!memory.claim(request)) return not(ch) + "the user is being asked about this very request already. Wait for that answer.";
        try {
            int changes = memory.changes(chat);
            ONE.lockInterruptibly();
            try {
                if (memory.changes(chat) != changes) return not(ch) + "the user changed the words of a text meanwhile, so this request was dropped.";
                return run1(p, rules, memory, ch, to.trim(), call ? null : text);
            } finally {
                ONE.unlock();
            }
        } finally {
            memory.release(request);
        }
    }

    private static String run1(Phone p, SendRules.Store rules, Memory memory, SendRules.Channel ch, String to, String text)
            throws InterruptedException {
        boolean call = ch == SendRules.Channel.CALL;
        String chat = p.chat();
        final String mark = p.mark();
        String no = call ? SendRules.callRefusal(p.taskWords(), chat != null) : null;
        if (no != null) return no;
        if (p.over()) return over(ch);
        ContactNames.NumberNorm norm = p.numbers();
        String region = p.region();
        Found f = find(to, p.contacts(SendRules.digits(to) == null), memory.words(chat, mark, p.ownWords()), norm, region);
        if (f.why != null) return not(ch) + f.why;
        for (Target o : f.targets) if (memory.refused(chat, mark, o.number)) return again(ch);
        boolean several = f.targets.size() > 1;
        int one = 0;
        if (several) {
            Answer a = p.choose(ch, f.targets);
            if (a.pick == Pick.WORDS && !VoiceAnswers.refuses(a.words)) return words(ch, a.words);
            if (a.pick != Pick.ONE) {
                for (Target o : f.targets) memory.no(chat, mark, o.number);
                return no(ch);
            }
            one = a.index;
        }
        final Target t = f.targets.get(one);
        if (never(rules, ch, t)) {
            p.notedNever(ch, t);
            return never(ch);
        }
        String unready = p.ready(ch);
        if (unready != null) {
            memory.no(chat, mark, t.number); // (not asked again until the user writes)
            return not(ch) + unready;
        }
        String now = text, what;
        Went earlier;
        boolean changed = false;
        boolean usedAlways = false;
        while (true) {
            what = ch + "|" + t.number + "|" + now;
            earlier = memory.tried(chat, what);
            boolean codeWarn = !call && p.hasCode(now);
            usedAlways = skipByAlways(ASK_EVERY_MESSAGE, earlier, changed, ch, rules, t, false, codeWarn);
            if (usedAlways) break;
            Answer a = p.card(ch, t, now, earlier);
            if (!codeWarn && keepAlwaysFromTap(ASK_EVERY_MESSAGE, a, t, ch)) {
                rules.putAlways(ch, t.name, t.number);
                break;
            }
            if (a.pick == Pick.THIS_TIME || a.pick == Pick.ALWAYS) break;
            if (a.pick == Pick.WORDS && !VoiceAnswers.refuses(a.words)) return words(ch, a.words);
            if (a.pick == Pick.CHANGE && !call) {
                changed = true;
                Answer w = p.newWords(t, now);
                boolean no2 = w.pick == Pick.NO || w.pick == Pick.WORDS && VoiceAnswers.onlyNo(w.words);
                if (!no2 && w.pick == Pick.WORDS && !w.words.trim().isEmpty()) {
                    now = w.words;
                    memory.changed(chat);
                }
                if (!no2) continue; // whatever it is now is shown, and only that may go
            }
            if (a.pick == Pick.NEVER) {
                rules.remove(ch, "=" + t.number); // (an Always from before, this channel)
                rules.putNever(ch, t.number);
                if (t.name != null && !several) rules.putNever(ch, t.name);
                p.notedNever(ch, t);
            }
            memory.no(chat, mark, t.number);
            return no(ch) + past(ch, earlier);
        }
        if (p.over()) return over(ch);
        memory.tried(chat, what, Went.UNSURE); // until it is known better
        final boolean skipAlways = usedAlways;
        Went w = p.go(ch, t.number, now, () -> still(p, rules, memory, ch, t, mark, skipAlways));
        if (usedAlways && w == Went.OUT) p.notedAlways(ch, t, now);
        boolean nothing = w == Went.FAILED || w == Went.NOT_TAKEN || w == Went.CHANGED || w == Went.ALTERED;
        memory.tried(chat, what, nothing && earlier != null ? earlier : nothing ? Went.FAILED : w);
        return went(ch, w, !call && !now.equals(text)) + past(ch, earlier);
    }

    /** Is all as it was when the card was shown? */
    static boolean still(Phone p, SendRules.Store rules, Memory memory, SendRules.Channel ch, Target t, String mark) {
        return still(p, rules, memory, ch, t, mark, false);
    }

    static boolean still(Phone p, SendRules.Store rules, Memory memory, SendRules.Channel ch, Target t, String mark,
                         boolean usedAlways) {
        try {
            return !p.over() && !p.locked() && !p.paused() && (p.chat() == null || mark != null && mark.equals(p.mark()))
                    && !never(rules, ch, t) && !memory.refused(p.chat(), mark, t.number) && p.has(t)
                    && alwaysStillOn(ASK_EVERY_MESSAGE, usedAlways, rules, t, ch);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    /**
     * The other switch value: skip the card for a new send to one exact name, number and channel
     * or app. Groups, attachments, a missing id, an older Always without the app, a name-only
     * match, and a repeat of the same text, still ask.
     */
    static boolean skipByAlways(boolean askEvery, Went earlier, boolean changed, SendRules.Channel ch,
                                SendRules.Store rules, Target t) {
        return skipByAlways(askEvery, earlier, changed, ch, rules, t, false);
    }

    static boolean skipByAlways(boolean askEvery, Went earlier, boolean changed, SendRules.Channel ch,
                                SendRules.Store rules, Target t, boolean attached) {
        return skipByAlways(askEvery, earlier, changed, ch, rules, t, attached, false);
    }

    static boolean skipByAlways(boolean askEvery, Went earlier, boolean changed, SendRules.Channel ch,
                                SendRules.Store rules, Target t, boolean attached, boolean hasCode) {
        if (askEvery || attached || hasCode) return false;
        if (earlier != null || changed) return false;
        if (!offersAlways(false, ch, t)) return false;
        return rules != null && rules.always(ch, t.name, t.number);
    }

    /** Always is on the card only when name, number and channel can be stored exactly. */
    static boolean offersAlways(boolean askEvery, SendRules.Channel ch, Target t) {
        if (askEvery || ch == null) return false;
        return t != null && t.name != null && !t.name.isEmpty() && t.number != null && !t.number.isEmpty();
    }

    /** Always is stored only from a tap, and only when the switch allows it and the three are known. */
    static boolean keepAlwaysFromTap(boolean askEvery, Answer a, Target t, SendRules.Channel ch) {
        if (askEvery || a == null || !offersAlways(false, ch, t)) return false;
        return a.pick == Pick.ALWAYS && a.tapped;
    }

    /** A send that skipped the card because of Always must still have that Always when it goes. */
    static boolean alwaysStillOn(boolean askEvery, boolean usedAlways, SendRules.Store rules, Target t,
                                 SendRules.Channel ch) {
        if (askEvery || !usedAlways) return true;
        return t != null && rules != null && rules.always(ch, t.name, t.number);
    }

    /** Who the Always line names: the contact, or the number when the name is missing. */
    static String alwaysWho(Target t) {
        if (t == null) return "";
        if (t.name != null && !t.name.isEmpty()) return t.name;
        return t.number == null ? "" : t.number;
    }

    /** The chat line when Always sent or called without a card (to whom, which app, the text). */
    static String alwaysNote(SendRules.Channel ch, String who, String text) {
        String app = ch == SendRules.Channel.CALL ? "Calls" : "Texts";
        String name = who == null ? "" : who;
        if (ch == SendRules.Channel.CALL) return "Called " + name + " by " + app + " without a card.";
        return "Sent to " + name + " by " + app + " without a card: " + (text == null ? "" : text);
    }

    /** The chat line when a contact is set to Never: one line saying it can be changed on Saved. */
    static String neverNote(SendRules.Channel ch, String who) {
        String name = who == null ? "" : who;
        return (ch == SendRules.Channel.CALL ? "Not called: " : "Not sent: ")
                + name + " is set to Never. You can change this on Saved.";
    }

    private static boolean never(SendRules.Store rules, SendRules.Channel ch, Target t) {
        return rules.never(ch, t.number) || t.name != null && rules.never(ch, t.name);
    }

    // ------------------------------------------------------------------ what the agent is told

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

    static String never(SendRules.Channel ch) {
        return "BLOCKED by Maya: the user said never to " + (ch == SendRules.Channel.CALL ? "call" : "text")
                + " this contact (they can change that on Saved). " + (ch == SendRules.Channel.CALL ? "Nobody was called." : "Nothing was sent.") + STOP;
    }

    /** Marks an answer as private: what follows is the user's own words, kept in no record (see logged). */
    static final String OWN_WORDS = "the user answered the card in their own words instead:";

    /** A tool's answer as the step record keeps it: without what the user wrote on a card. */
    static String logged(String answer) {
        int i = answer == null ? -1 : answer.indexOf(OWN_WORDS);
        return i < 0 ? answer : answer.substring(0, i + OWN_WORDS.length() - 1) + ".";
    }

    private static String past(SendRules.Channel ch, Went earlier) {
        if (earlier == null || ch == SendRules.Channel.CALL) return "";
        return " About the earlier try of the same text: " + (earlier == Went.OUT ? "it was sent."
                : earlier == Went.FAILED ? "it was not sent." : "Maya can't tell whether it went out; it may have gone out.");
    }

    private static String words(SendRules.Channel ch, String words) {
        return not(ch) + OWN_WORDS + " " + words + " Do what they say; if it's unclear, ask them.";
    }

    private static String over(SendRules.Channel ch) {
        return not(ch) + "the task was stopped, or nobody waited for the answer any more.";
    }

    /** changed: the user wrote other words on the card, which the agent isn't told. */
    static String went(SendRules.Channel ch, Went w, boolean changed) {
        if (!changed) return went(ch, w);
        return w == Went.OUT ? "Sent, with words the user changed on the card. Don't quote the text you proposed: it isn't what was sent. "
                + "(Maya can't tell whether it has arrived.)"
                : went(ch, w) + " (The user had changed the words on the card: don't quote the text you proposed.)";
    }

    static String went(SendRules.Channel ch, Went w) {
        if (w == Went.CHANGED) {
            return not(ch) + "something changed after the user's OK (a new message from them, the contact, a lock, a pause or a stop), "
                    + "so nothing went out. If they still want it, start again: Maya shows a fresh card.";
        }
        if (w == Went.ALTERED) return "Not sent: the phone would have changed the words of this text, so nothing went out. Tell the user.";
        if (ch == SendRules.Channel.CALL) {
            return w == Went.OUT ? "The phone was asked to place the call. Maya can't tell whether anyone answers."
                    : w == Went.FAILED ? "Not called: the phone couldn't place the call. Don't try again by yourself; tell the user."
                    : "The call may have been placed. Don't call again by yourself; tell the user to look at the phone.";
        }
        if (w == Went.NOT_TAKEN) {
            return "Not sent: the mobile network didn't take it. Don't send it again by yourself: tell the user just that, and offer to "
                    + "try again (if they say yes, send_text shows a fresh card).";
        }
        return w == Went.OUT ? "Sent. (Maya can't tell whether it has arrived.)"
                : w == Went.FAILED ? "Not sent: the phone couldn't send the text, and nothing went out. Don't try again by yourself; tell the user."
                : "The text may have been sent, or only a part of it did. Don't send it again by yourself; tell the user to look in their Messages app.";
    }

    /** Are the parts, put together again, the approved words? */
    static boolean whole(List<String> parts, String text) {
        return parts != null && !parts.isEmpty() && String.join("", parts).equals(text);
    }

    /** Sent in parts: how many went, how many never left the phone, and how many the network didn't take, of all. */
    static Went parts(int all, int ok, int failed, int notTaken) {
        return ok == all ? Went.OUT : failed == all ? Went.FAILED : failed + notTaken == all ? Went.NOT_TAKEN : Went.UNSURE;
    }

    /** What the phone's own list of texts says of one (its type there: 2 sent, 5 failed, 4 and 6 on the way), or null. */
    static Went listed(Integer type) {
        return type == null ? null : type == 2 ? Went.OUT : type == 5 ? Went.NOT_TAKEN : null;
    }

    /** An answer as the chat's step keeps it: no number, and none of the user's own words, on a card for a text or a call. */
    static String noted(MayaCards.Action action, List<String> options, String answer) {
        if (action != MayaCards.Action.MESSAGE && action != MayaCards.Action.CALL || answer == null) return answer;
        if (options == null || !options.contains(answer)) return "\u2026";
        return answer.replaceAll("\\s*\u00b7?\\s*\\+?\\d[\\d \\-().\u00a0]{5,}\\d", "");
    }
}
