package app.maya;

import android.content.SharedPreferences;

import java.util.Locale;

/** Decisions shared by the three Home styles. */
final class MayaHomeLogic {
    private static final String STYLE_KEY = "maya_home_style";

    enum Style {
        TALK("talk", R.string.maya_first_talk),
        CHAT("chat", R.string.maya_first_chat),
        CARDS("cards", R.string.maya_first_cards);

        final String key;
        final int label;

        Style(String key, int label) {
            this.key = key;
            this.label = label;
        }
    }

    enum Availability { READY, OFFLINE, FREE_BUSY, NO_BRAIN, NO_ACCESS }

    enum Greeting { MORNING, AFTERNOON, EVENING }

    private MayaHomeLogic() { }

    static Greeting greeting(int hourOfDay) {
        if (hourOfDay < 12) return Greeting.MORNING;
        if (hourOfDay < 18) return Greeting.AFTERNOON;
        return Greeting.EVENING;
    }

    static boolean compact(float effectiveScale, int screenWidthDp) {
        return effectiveScale >= 1.6f || screenWidthDp < 360;
    }

    static int cardColumns(float effectiveScale, int screenWidthDp) {
        return compact(effectiveScale, screenWidthDp) ? 1 : 2;
    }

    static int addColumns(float effectiveScale, int screenWidthDp) {
        return compact(effectiveScale, screenWidthDp) ? 2 : 4;
    }

    static int sheetMaxHeightPx(int screenHeightPx) {
        return screenHeightPx <= 0 ? 0 : Math.round(screenHeightPx * 0.88f);
    }

    static boolean isValidTarget(boolean exists, boolean isPrivate, boolean archived) {
        return exists && !isPrivate && !archived;
    }

    static String pickDraftTarget(String draftTarget, String visibleTarget, boolean draftTargetValid) {
        return draftTarget != null && draftTargetValid ? draftTarget : visibleTarget;
    }

    static String attachmentTarget(String draftTarget, String visibleTarget, boolean forTeam) {
        if (forTeam) return null;
        return draftTarget != null ? draftTarget : visibleTarget;
    }

    static boolean shouldChooseCurrentChat(Style style, String draft, String draftTarget) {
        boolean empty = draft == null || draft.isEmpty();
        return style == Style.CHAT && empty && draftTarget == null;
    }

    static boolean shouldClearDraftAfterHandoff(boolean intentCreated, String draft) {
        return intentCreated && draft != null && !draft.isEmpty();
    }

    static boolean shouldResetSettingsAction(boolean micAllowed, boolean isOpenAppSettingsAction) {
        return micAllowed && isOpenAppSettingsAction;
    }

    static String appendSuggestion(String existing, String suggestion) {
        if (suggestion == null || suggestion.isEmpty()) return existing == null ? "" : existing;
        if (existing == null || existing.isEmpty()) return suggestion;
        return existing + "\n" + suggestion;
    }

    static Style style(String value) {
        switch (MayaFirstRunLogic.homeStyle(value)) {
            case "chat": return Style.CHAT;
            case "cards": return Style.CARDS;
            default: return Style.TALK;
        }
    }

    static Style readStyle(SharedPreferences prefs) {
        return style(prefs.getString(STYLE_KEY, null));
    }

    static void writeStyle(SharedPreferences prefs, String value) {
        prefs.edit().putString(STYLE_KEY, style(value).key).apply();
    }

    static Availability availability(boolean online, boolean local, boolean agentReady,
                                     boolean serviceOn, boolean freeBusy) {
        if (!online && !local) return Availability.OFFLINE;
        if (!agentReady) return Availability.NO_BRAIN;
        if (!serviceOn) return Availability.NO_ACCESS;
        return freeBusy ? Availability.FREE_BUSY : Availability.READY;
    }

    /** Free AI can be retried with Send. Drafts elsewhere remain editable. */
    static boolean canSend(Availability availability, String draft) {
        return (availability == Availability.READY || availability == Availability.FREE_BUSY)
                && draft != null && !draft.trim().isEmpty();
    }

    /** Keep the text the person had before speaking and replace only this recording's partial result. */
    static String dictatedDraft(String before, String heard) {
        if (heard == null || heard.trim().isEmpty()) return before;
        if (before.trim().isEmpty()) return heard;
        return before + (Character.isWhitespace(before.charAt(before.length() - 1)) ? "" : " ") + heard;
    }

    /** A dictation session is really running only in these three states. */
    static boolean voiceSessionActive(TapToTalk.State state) {
        return state == TapToTalk.State.LISTENING || state == TapToTalk.State.HEARD
                || state == TapToTalk.State.WORKING;
    }

    /**
     * Keep the words typed before a mic tap while the permission wait emits READY. Clear them only once a real
     * listening session finishes (READY after an active state), is cancelled, or fails in another state.
     */
    static boolean shouldClearBeforeSpeech(TapToTalk.State previous, TapToTalk.State next) {
        if (next == null) return true;
        if (voiceSessionActive(next)) return false;
        if (next == TapToTalk.State.READY) return voiceSessionActive(previous);
        return true;
    }

    /** Spoken words count only once a real listening session has started for this tap. */
    static boolean voiceCanDictate(TapToTalk.State previous, TapToTalk.State next) {
        return voiceSessionActive(previous) || voiceSessionActive(next);
    }

    /**
     * "New chat" with words in Home's box: words tied to an existing chat move into that chat; words not tied
     * to any chat stay in the box for the fresh new chat. Returns the chat id to move them to, or null.
     */
    static String newChatDraftTarget(String draft, String draftTarget, String visibleTarget,
                                     boolean targetExists) {
        if (draft == null || draft.isEmpty()) return null;
        String target = draftTarget != null ? draftTarget : visibleTarget;
        return target != null && targetExists ? target : null;
    }

    /** What Maya said last to the last request (its answer, or why it didn't work); -1: nothing yet. */
    static int answerIndex(java.util.List<MayaChats.EntryKind> kinds, java.util.List<String> texts, boolean running) {
        int last = -1;
        for (int i = Math.min(kinds.size(), texts.size()) - 1; i >= 0; i--) {
            MayaChats.EntryKind k = kinds.get(i);
            if (k == MayaChats.EntryKind.USER) break;
            String text = texts.get(i);
            if (text == null || text.trim().isEmpty()) continue;
            if (k != MayaChats.EntryKind.STEP) {
                // Live voice notices are status notes, not the answer: keep the last real reply on the card.
                if (k == MayaChats.EntryKind.NOTE && isLiveVoiceNote(text)) continue;
                return i;
            }
            if (last < 0) last = i;
        }
        return running ? -1 : last; // it ended without a word: its last step says how (stopped, cut off)
    }

    /** Status notes from live voice (started, ended, why) never replace a real answer on Home's card. */
    static boolean isLiveVoiceNote(String text) {
        if (text == null) return false;
        String t = text.trim().toLowerCase(Locale.ROOT);
        return t.startsWith("live voice") || t.startsWith("live voice ended");
    }

    /**
     * Plain readable words for Home's answer card: bold/italic/code marks gone, links as their name, no table bars or
     * heading marks. Keeps paragraphs, list text and code output; pure Java for the JVM tests.
     */
    static String plainAnswer(String text) {
        if (text == null) return "";
        String s = text.replace("\r\n", "\n").replace('\r', '\n');
        StringBuilder out = new StringBuilder();
        String[] lines = s.split("\n", -1);
        boolean code = false;
        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.startsWith("```")) {
                code = !code;
                continue;
            }
            if (code) {
                appendAnswerLine(out, line);
                continue;
            }
            if (trimmed.matches("^[\\s|:.-]+$") && trimmed.contains("-")) continue; // table rule line
            if (trimmed.matches("^([-*_])\\1{2,}$")) continue; // horizontal rule
            String clean = line.replaceFirst("^\\s{0,3}#{1,6}\\s*", "")
                    .replaceFirst("^\\s{0,3}>\\s?", "");
            if (clean.trim().contains("|")) {
                String inner = clean.trim();
                if (inner.startsWith("|")) inner = inner.substring(1);
                if (inner.endsWith("|")) inner = inner.substring(0, inner.length() - 1);
                StringBuilder row = new StringBuilder();
                for (String cell : inner.split("\\|", -1)) {
                    String c = inlinePlain(cell.trim());
                    if (c.isEmpty()) continue;
                    if (row.length() > 0) row.append(" \u00b7 ");
                    row.append(c);
                }
                clean = row.toString();
            } else {
                clean = inlinePlain(clean);
            }
            appendAnswerLine(out, clean);
        }
        return out.toString().trim().replaceAll("\\n{3,}", "\n\n");
    }

    private static void appendAnswerLine(StringBuilder out, String line) {
        String l = line == null ? "" : line.trim();
        if (l.isEmpty()) {
            if (out.length() > 0 && out.charAt(out.length() - 1) != '\n') out.append('\n');
            return;
        }
        if (out.length() > 0 && out.charAt(out.length() - 1) != '\n') out.append('\n');
        out.append(l).append('\n');
    }

    private static String inlinePlain(String s) {
        if (s == null || s.isEmpty()) return "";
        String t = s;
        t = t.replaceAll("!\\[([^\\]]*)\\]\\([^)]*\\)", "$1");
        t = t.replaceAll("\\[([^\\]]+)\\]\\([^)]*\\)", "$1");
        t = t.replaceAll("\\[([^\\]]+)\\]\\[[^\\]]*\\]", "$1");
        t = t.replaceAll("\\*\\*([^*]+)\\*\\*", "$1");
        t = t.replaceAll("__([^_]+)__", "$1");
        t = t.replaceAll("~~([^~]+)~~", "$1");
        t = t.replaceAll("(?<!\\*)\\*(?!\\*)([^*]+)\\*", "$1");
        t = t.replaceAll("`([^`]+)`", "$1");
        t = t.replaceAll("\\\\([\\\\`*_{}\\[\\]()#+\\-.!])", "$1");
        return t.replaceAll("[ \\t]{2,}", " ").trim();
    }

    /** The chat Home currently shows, which should be marked viewed: only Chat style while resumed. */
    static String viewedChat(Style style, String chatId, boolean resumed) {
        if (!resumed || style != Style.CHAT || chatId == null || chatId.isEmpty()) return null;
        return chatId;
    }
}
