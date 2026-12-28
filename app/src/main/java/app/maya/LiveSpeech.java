package app.maya;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Live voice reading of long answers: plain Java rules with no Android. Spoken parts skip tables, links and lists of
 * specs, and carry at most about 300 characters in two or three short sentences. Short answers have no offer; a long
 * one can go on with "read more", "yes" or "go on" while its offer is fresh.
 */
final class LiveSpeech {
    private LiveSpeech() {
    }

    /**
     * One finished spoken utterance against the prompt, card or read-more offer it began after: plain orders only.
     * An utterance is used once, only for the prompt spoken last before it began; a card or question spoken after it
     * began cannot be answered by it, and a card that shows ends the offer.
     */
    static final class Order {
        private long prompts, cards, atPrompt, atCard, cardAtLastPrompt;
        private boolean open, used;

        void reset() {
            prompts = cards = atPrompt = atCard = cardAtLastPrompt = 0;
            open = used = false;
        }

        /** A prompt was handed to the voice (an answer, an offer, a card question): its number. */
        long promptSpoken() {
            cardAtLastPrompt = cards;
            return ++prompts;
        }

        /** A card appeared: its number. */
        long cardShown() {
            return ++cards;
        }

        /** The user began speaking now: remember which prompt and card came last before it. */
        void begin() {
            atPrompt = prompts;
            atCard = cards;
            open = true;
            used = false;
        }

        /** This finished utterance is used now; false if it was already used. */
        boolean take() {
            if (!open || used) return false;
            used = true;
            open = false;
            return true;
        }

        /** Read-more applies only to that offer and only if nothing new was spoken or shown since speech began. */
        boolean readMore(long promptAt) {
            return promptAt > 0 && atPrompt == promptAt && prompts == promptAt
                    && cards == cardAtLastPrompt && cards == atCard;
        }

        /** A spoken answer applies to a card only if the card and its prompt were last before speech began. */
        boolean answersCard(long cardAt, long promptAt) {
            if (cardAt > 0 && (atCard != cardAt || cards != cardAt)) return false;
            if (promptAt > 0 && (atPrompt != promptAt || prompts != promptAt)) return false;
            return true;
        }
    }

    static final int MAX_CHARS = 300;
    static final int MAX_SENTENCES = 3;
    /** How long after the offer its answer may be asked for (a little more than reading it aloud takes). */
    static final long FOLLOW_UP_MS = 60_000;

    /** A long answer's remaining parts while its offer is fresh. */
    static final class Reading {
        final List<String> parts;
        int next;
        long expiresAt;
        /** The prompt number when its offer was spoken last (see Order). */
        long promptAt;

        Reading(List<String> parts, long expiresAt) {
            this.parts = parts == null ? Collections.<String>emptyList() : parts;
            this.next = 1;
            this.expiresAt = expiresAt;
        }

        boolean active(long now) {
            return next < parts.size() && now <= expiresAt;
        }

        boolean hasMore() {
            return next < parts.size();
        }

        String nextPart() {
            return next < parts.size() ? parts.get(next++) : "";
        }

        void fresh(long now) {
            expiresAt = now + FOLLOW_UP_MS;
        }
    }

    /** True only for "read more", "yes" or "go on" (case and punctuation ignored); anything else is a normal message. */
    static boolean wantsMore(String words) {
        String w = words == null ? "" : words.trim().toLowerCase(Locale.ROOT)
                .replaceAll("[^\\p{L}\\p{N}\\s]", " ").replaceAll("\\s+", " ").trim();
        return w.equals("read more") || w.equals("yes") || w.equals("go on");
    }

    /** The answer as words worth reading aloud: tables, links, lists of specs and markdown marks skipped. */
    static String speakable(String answer) {
        if (answer == null) return "";
        String s = answer.replace("\r\n", "\n").replace('\r', '\n');
        s = s.replaceAll("(?s)```.*?```", "\n"); // code blocks are not read out
        StringBuilder out = new StringBuilder();
        for (String raw : s.split("\n", -1)) {
            String line = raw.trim();
            if (line.isEmpty()) continue;
            if (line.startsWith("|") || line.matches("^[\\s|:.-]+$") && line.contains("-")
                    || line.indexOf('|') >= 0) continue; // tables and separator rows
            if (line.matches("^</?(?:table|tr|td|th|thead|tbody)[^>]*>.*") && line.matches("^<[^>]+>$")) continue;
            if (line.matches("^([-*_])\\1{2,}$")) continue; // horizontal rule
            line = line.replaceAll("!\\[[^\\]]*\\]\\([^)]*\\)", "");
            line = line.replaceAll("\\[([^\\]]+)\\]\\([^)]*\\)", "$1");
            line = line.replaceAll("\\[([^\\]]+)\\]\\[[^\\]]*\\]", "$1");
            line = line.replaceAll("(?i)<https?://[^>]+>", "");
            line = line.replaceAll("(?i)\\b(?:https?://|www\\.)\\S+", "");
            boolean bullet = line.matches("^(?:[-*+\\u2022]|\\d+[.)])\\s+.*");
            if (bullet) {
                String body = line.replaceFirst("^(?:[-*+\\u2022]|\\d+[.)])\\s+", "").trim();
                if (looksLikeSpec(body)) continue;
                line = body;
            }
            line = line.replaceFirst("^#{1,6}\\s*", "").replaceFirst("^>\\s?", "");
            line = line.replaceAll("\\*\\*([^*]+)\\*\\*", "$1")
                    .replaceAll("__([^_]+)__", "$1")
                    .replaceAll("~~([^~]+)~~", "$1")
                    .replaceAll("(?<!\\*)\\*(?!\\*)([^*]+)\\*", "$1")
                    .replaceAll("(?<!_)_([^_]+)_(?!_)", "$1")
                    .replaceAll("`([^`]+)`", "$1")
                    .replaceAll("\\\\([\\\\`*_{}\\[\\]()#+\\-.!])", "$1");
            line = line.replace('|', ' ').replaceAll("\\s+", " ").trim();
            if (line.isEmpty()) continue;
            if (out.length() > 0) out.append(' ');
            out.append(line);
        }
        return out.toString().replaceAll("\\s+", " ").trim();
    }

    private static boolean looksLikeSpec(String body) {
        if (body == null) return false;
        String b = body.trim();
        if (b.isEmpty()) return false;
        if (b.contains(":") || b.contains("=")) return true;
        if (b.matches(".*\\d.*")) return true; // sizes, prices, counts
        return b.split("\\s+").length <= 4; // a short list entry, not a sentence
    }

    /** The speakable answer in parts of at most 3 short sentences and about 300 characters each. */
    static List<String> chunks(String answer) {
        String text = speakable(answer);
        if (text.isEmpty()) return Collections.emptyList();
        String[] sentences = text.split("(?<=[.!?])\\s+");
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        int count = 0;
        for (String raw : sentences) {
            String s = raw == null ? "" : raw.trim();
            if (s.isEmpty()) continue;
            while (s.length() > MAX_CHARS) {
                if (cur.length() > 0) {
                    out.add(cur.toString().trim());
                    cur.setLength(0);
                    count = 0;
                }
                int cut = s.lastIndexOf(' ', MAX_CHARS);
                if (cut < MAX_CHARS / 2) cut = MAX_CHARS;
                out.add(s.substring(0, cut).trim());
                s = s.substring(cut).trim();
            }
            if (s.isEmpty()) continue;
            if (cur.length() > 0 && (count >= MAX_SENTENCES || cur.length() + 1 + s.length() > MAX_CHARS)) {
                out.add(cur.toString().trim());
                cur.setLength(0);
                count = 0;
            }
            if (cur.length() > 0) cur.append(' ');
            cur.append(s);
            count++;
        }
        if (cur.length() > 0) out.add(cur.toString().trim());
        return out;
    }
}
