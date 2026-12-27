package app.maya;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Maya's approvals as one fixed set (S3). Paying, deleting, a new contact, a public post, a phone command and
 * anything Maya cannot tell always ask. Contacts saved as Always go through for messages, mail and calls. There is
 * no Always for paying, deleting, public posts, commands or unclear steps. Ordinary steps (open, tap, type, scroll,
 * read, search) are silent. Per-app Trust/Hard/Smart levels stay under Advanced and can never skip these rules.
 * The old "Fewer checks while testing" switch is gone: an old saved value has no effect, and Buddy's longer set of
 * questions is not brought back.
 */
final class ApprovalRules {
    private ApprovalRules() {
    }

    /** What a step does, as far as the fixed rules care. UNKNOWN means nobody could classify it. */
    enum Kind { CALL, SEND, PAY, DELETE, PUBLIC_POST, COMMAND, UNKNOWN, OTHER }

    /** What happens to a step: refused, goes ahead, a card asks, or the per-app (Advanced) rules decide. */
    enum Step { REFUSE, GO, ASK, UPSTREAM }

    /**
     * The agent's own confirm tool is answered for it: Maya's cards still ask before a new contact, a public post,
     * a payment, a delete or a phone command.
     */
    static final String CONFIRM_AUTO = "APPROVED: Maya already asks before a new contact, a public post, a payment, "
            + "a delete or a phone command. Go ahead with this step.";

    /** Do steps of this kind always ask (unless the user saved an Always for that contact)? */
    static boolean alwaysAsks(Kind kind) {
        return kind == null || kind == Kind.UNKNOWN || kind == Kind.CALL || kind == Kind.SEND || kind == Kind.PAY
                || kind == Kind.DELETE || kind == Kind.PUBLIC_POST || kind == Kind.COMMAND;
    }

    /** Always is only for a named contact's message, mail or call. */
    static boolean allowsAlways(Kind kind) {
        return kind == Kind.CALL || kind == Kind.SEND;
    }

    /**
     * The fixed rule for a step. saved: the contact's saved answer for a call or a send (null when none or a vague
     * recipient); alwaysCounts: whether a saved Always applies to this step ({@link SendRules#alwaysCounts}).
     * Paying, deleting, public posts, commands and unknown steps always ask. Ordinary steps go ahead silently.
     * Per-app levels (UPSTREAM) are never used to skip a fixed ask.
     */
    static Step decide(Kind kind, SendRules.Choice saved, boolean alwaysCounts) {
        if (kind == null) return Step.ASK;
        switch (kind) {
            case CALL:
            case SEND:
                if (saved == SendRules.Choice.NEVER) return Step.REFUSE;
                if (saved == SendRules.Choice.ALWAYS && alwaysCounts) return Step.GO;
                return Step.ASK;
            case PAY:
            case DELETE:
            case PUBLIC_POST:
            case COMMAND:
            case UNKNOWN:
                return Step.ASK;
            case OTHER:
                // Ordinary steps are silent. Buddy's longer questions are not brought back.
                return Step.GO;
            default:
                // A future kind this version does not recognise must fail closed too.
                return Step.ASK;
        }
    }

    // ------------------------------------------------------------------ S1: classify unclassified steps

    private static final java.util.regex.Pattern SAFE_NAV_LABEL = java.util.regex.Pattern.compile(
            "(?iu)^[^\\p{L}]*(?:back|navigate up|up|close|dismiss|cancel|search|home|menu|more|more options|"
                    + "tabs?|profile|account|history|transactions?|statement|help|support|info|details|settings|"
                    + "notifications?|inbox|messages?|chats?|calls?|status|updates|contacts?|favorites?|favourites?|"
                    + "recents?|keypad|dial ?pad|clear|filter|sort|share|copy|refresh|expand|collapse|skip|later|"
                    + "not now|no thanks|got it|allow once|open|view|show|hide|edit|save draft|discard|"
                    + "attach|attachment|camera|photo|photos|gallery|image|picture|video|emoji|emojis|"
                    + "sticker|stickers|gif|gifs|plus|add|schedule|location|poll|document|file|"
                    + "voice|voice message|mic|microphone|record|dictate|format|bold|italic|undo|redo|"
                    + "communities|channels|payments|new chat|new message)[^\\p{L}]*$");

    private static final java.util.regex.Pattern SAFE_COMPOSER_ID = java.util.regex.Pattern.compile(
            "(?i)(?:^|[_.:/-])(?:emoji|sticker|gif|attach|attachment|camera|gallery|photo|image|video|plus|"
                    + "back|nav|navigate|up|close|cancel|clear|search|menu|more|overflow|toolbar|header|"
                    + "voice|mic|microphone|record|dictate|format|bold|italic|undo|redo|discard|draft|"
                    + "schedule|location|poll|doc|document|file)(?:$|[_.:/-])");

    private static final java.util.regex.Pattern SAFE_NAV_ID = java.util.regex.Pattern.compile(
            "(?i)(?:^|[_.:/-])(?:back|nav|navigate|up|close|cancel|dismiss|clear|search|menu|more|overflow|"
                    + "home|tab|profile|history|help|info|settings|filter|sort|refresh|scroll|list|row|"
                    + "toolbar|header|title|bottom_nav|fab_new|compose|new_chat|new_message)(?:$|[_.:/-])");

    /** Mail compose chrome that sends nothing: Add Cc/Bcc, Compose, Add recipients, close/hide keyboard. */
    private static final java.util.regex.Pattern MAIL_COMPOSE_SAFE_LABEL = java.util.regex.Pattern.compile(
            "(?iu)^[^\\p{L}]*(?:(?:add\\s+)?(?:cc|bcc)(?:\\s*/\\s*(?:cc|bcc))?|add\\s+(?:recipients?|more\\s+recipients?)|"
                    + "recipients?|compose|new\\s+(?:email|mail|message)|close\\s+keyboard|hide\\s+keyboard|"
                    + "dismiss\\s+keyboard|keyboard)[^\\p{L}]*$");
    private static final java.util.regex.Pattern MAIL_COMPOSE_SAFE_ID = java.util.regex.Pattern.compile(
            "(?i)(?:^|[_.:/-])(?:add_?cc|add_?bcc|cc|bcc|add_?recipients?|recipients?|compose|"
                    + "new_?(?:email|mail|message)|close_?keyboard|hide_?keyboard|dismiss_?keyboard|keyboard|"
                    + "ime_?action_?none)(?:$|[_.:/-])");

    /** Picture-only post / story / tweet / review buttons, known only by id. */
    private static final java.util.regex.Pattern POST_ID = java.util.regex.Pattern.compile(
            "(?i)(?:^|[_.:/-])(?:post|publish|tweet|reels?_?share|story_?share|share_?story|add_?story|"
                    + "status_?upload|post_?comment|leave_?review|write_?review)(?:$|[_.:/-])");

    private static final java.util.Set<String> SOCIAL_APPS = new java.util.HashSet<>(java.util.Arrays.asList(
            "com.instagram.android", "com.facebook.katana", "com.twitter.android", "com.x.android",
            "com.zhiliaoapp.musically", "com.ss.android.ugc.trill", "com.linkedin.android",
            "com.snapchat.android", "com.reddit.frontpage", "com.google.android.youtube",
            "com.pinterest", "com.tumblr"));

    /** A social app where a post, story, comment or review can be public. Private messengers are not this. */
    static boolean socialApp(String pkg) {
        return pkg != null && SOCIAL_APPS.contains(pkg.trim().toLowerCase(Locale.ROOT));
    }

    private static final java.util.regex.Pattern AMBIGUOUS_MONEY_CONFIRM = java.util.regex.Pattern.compile(
            "(?iu)^[^\\p{L}]*(?:confirm|continue|proceed|submit|next|done|ok|okay|yes|verify|authorize|authorise|"
                    + "complete|finish|agree|accept|approve|tap to confirm|slide|swipe|drag|authenticate|"
                    + "आगे बढ़ें|पुष्टि करें|जारी रखें|உறுதி|தொடரவும்|முடிக்க)[^\\p{L}]*$");

    private static final java.util.regex.Pattern CHECKOUT_ID = java.util.regex.Pattern.compile(
            "(?i)(?:^|[_.:/-])(?:checkout|payment|place[_-]?order|billing|purchase)(?:$|[_.:/-])");
    private static final java.util.regex.Pattern CHECKOUT_TITLE = java.util.regex.Pattern.compile(
            "(?iu)(?<![\\p{L}\\p{M}])(?:checkout|payment|place order|billing|purchase|"
                    + "चेकआउट|भुगतान|checkout karo|செலுத்து)(?![\\p{L}\\p{M}])");

    /**
     * Pure-Java geometry check: is a button's bounds right beside a filled message box (same horizontal row, left or
     * right to support RTL, not the box itself, and not a full-screen toolbar/container)?
     */
    static boolean isBeside(int bx1, int by1, int bx2, int by2, int tx1, int ty1, int tx2, int ty2) {
        int bw = bx2 - bx1, bh = by2 - by1, tw = tx2 - tx1, th = ty2 - ty1;
        if (bw <= 0 || bh <= 0 || tw <= 0 || th <= 0) return false;
        if (tx1 == bx1 && ty1 == by1 && tx2 == bx2 && ty2 == by2) return false;
        int ref = Math.max(48, Math.min(bh, 160));
        if (tw > ref * 3 || th > ref * 3) return false;
        boolean sameRow = ty2 >= by1 - bh / 2 && ty1 <= by2 + bh / 2;
        if (!sameRow) return false;
        boolean rightOfBox = tx1 >= bx2 - ref && tx1 <= bx2 + ref * 3;
        boolean leftOfBox = tx2 <= bx1 + ref && tx2 >= bx1 - ref * 3;
        return rightOfBox || leftOfBox;
    }

    /**
     * Classifies a step that did not already match an explicit call, send, pay, delete or public-post check. Returns:
     * <ul>
     * <li>{@link Kind#SEND} for an unclear button beside a filled message box in SMS or WhatsApp;</li>
     * <li>{@link Kind#PUBLIC_POST} for a picture-only post/story/tweet/review button in a social app;</li>
     * <li>{@link Kind#UNKNOWN} when Maya cannot tell (sensitive app, social app, or unknown app);</li>
     * <li>{@link Kind#OTHER} only for steps known to be ordinary (navigation, editable fields, ordinary apps).</li>
     * </ul>
     */
    static Kind classifyUnclassified(boolean enter, String pkg, boolean moneyApp, SendRules.Channel channel,
                                       List<String> labels, String viewId, boolean editable,
                                       boolean besideFilledMessageBox, boolean hasMailRecipients, boolean isSlider) {
        return classifyUnclassified(enter, pkg, moneyApp, channel, labels, viewId, editable,
                besideFilledMessageBox, hasMailRecipients, isSlider, false, false);
    }

    static Kind classifyUnclassified(boolean enter, String pkg, boolean moneyApp, SendRules.Channel channel,
                                       List<String> labels, String viewId, boolean editable,
                                       boolean besideFilledMessageBox, boolean hasMailRecipients, boolean isSlider,
                                       boolean onCheckout, boolean searchField) {
        return classifyUnclassified(enter, pkg, moneyApp, channel, labels, viewId, editable,
                besideFilledMessageBox, hasMailRecipients, isSlider, onCheckout, searchField, false);
    }

    static Kind classifyUnclassified(boolean enter, String pkg, boolean moneyApp, SendRules.Channel channel,
                                       List<String> labels, String viewId, boolean editable,
                                       boolean besideFilledMessageBox, boolean hasMailRecipients, boolean isSlider,
                                       boolean onCheckout, boolean searchField, boolean composerSend) {
        return classifyUnclassified(enter, pkg, moneyApp, channel, labels, viewId, editable,
                besideFilledMessageBox, hasMailRecipients, isSlider, onCheckout, searchField, composerSend,
                false, false, false, false, null, null);
    }

    static Kind classifyUnclassified(boolean enter, String pkg, boolean moneyApp, SendRules.Channel channel,
                                       List<String> labels, String viewId, boolean editable,
                                       boolean besideFilledMessageBox, boolean hasMailRecipients, boolean isSlider,
                                       boolean onCheckout, boolean searchField, boolean composerSend,
                                       boolean sharePicker, boolean clickable, boolean scrollable,
                                       boolean inList, String className, String roleDescription) {
        if (pkg == null || pkg.trim().isEmpty()) {
            return hasSafeNavLabel(labels, viewId) ? Kind.OTHER : Kind.UNKNOWN;
        }
        if (SafetyNet.mayaApp(pkg)) return Kind.OTHER;
        if (enter) {
            if (searchField) return Kind.OTHER;
            if (moneyApp) return Kind.UNKNOWN;
            if (channel == SendRules.Channel.SMS || channel == SendRules.Channel.WHATSAPP) return Kind.SEND;
            if (composerSend) return Kind.SEND;
            if (socialApp(pkg)) return Kind.UNKNOWN;
            return Kind.OTHER;
        }
        if (editable) return Kind.OTHER;
        if (socialApp(pkg) && matchesId(POST_ID, viewId)) return Kind.PUBLIC_POST;
        if (channel == SendRules.Channel.SMS || channel == SendRules.Channel.WHATSAPP) {
            if (ComposerSend.isSend(channel, enter, false, false, labels, viewId,
                    besideFilledMessageBox, sharePicker, editable, scrollable, clickable, inList,
                    className, roleDescription)) {
                return Kind.SEND;
            }
            return Kind.OTHER;
        }
        if (channel == SendRules.Channel.MAIL) {
            if (hasMailRecipients && !mailComposeSafeButton(labels, viewId)
                    && isUnclearComposerButton(labels, viewId)) return Kind.UNKNOWN;
            return Kind.OTHER;
        }
        if (SendRules.dialer(pkg)) {
            if (labelsEmpty(labels) && !matchesId(SAFE_NAV_ID, viewId)) return Kind.UNKNOWN;
            return Kind.OTHER;
        }
        if (onCheckout) {
            if (hasAmbiguousMoneyLabel(labels)) return Kind.UNKNOWN;
            if (labelsEmpty(labels) && !matchesId(SAFE_NAV_ID, viewId)) return Kind.UNKNOWN;
        }
        if (moneyApp) {
            if (isSlider) return Kind.UNKNOWN;
            if (hasAmbiguousMoneyLabel(labels)) return Kind.UNKNOWN;
            if (labelsEmpty(labels) && !matchesId(SAFE_NAV_ID, viewId)) return Kind.UNKNOWN;
            return Kind.OTHER;
        }
        if ((besideFilledMessageBox || composerSend) && isUnclearComposerButton(labels, viewId, besideFilledMessageBox)) {
            return Kind.SEND;
        }
        if (socialApp(pkg)) {
            if (labelsEmpty(labels) && !matchesId(SAFE_NAV_ID, viewId) && !matchesId(SAFE_COMPOSER_ID, viewId)) {
                return Kind.UNKNOWN;
            }
            return Kind.OTHER;
        }
        return Kind.OTHER;
    }

    private static boolean labelsEmpty(List<String> labels) {
        if (labels == null) return true;
        for (String l : labels) {
            if (l != null && !l.trim().isEmpty()) return false;
        }
        return true;
    }

    private static boolean hasSafeNavLabel(List<String> labels, String viewId) {
        if (labels != null) {
            for (String l : labels) {
                if (l != null && SAFE_NAV_LABEL.matcher(l.trim()).matches()) return true;
            }
        }
        return matchesId(SAFE_NAV_ID, viewId);
    }

    /**
     * SMS/WhatsApp: a control beside a filled box is Send unless it is a known non-send composer
     * control (emoji, attach, camera). A voice/record label or id while the box holds text is Send.
     */
    static boolean unclearSendBesideFilled(List<String> labels, String viewId) {
        return isUnclearComposerButton(labels, viewId, true);
    }

    private static final java.util.regex.Pattern PICKER_NAV = java.util.regex.Pattern.compile(
            "(?iu)^(?:"
                    + "back|navigate up|close|cancel|search|clear|more options|"
                    + "पीछे|वापस|ऊपर जाएं|ऊपर जाएँ|ऊपर नेविगेट करें|बंद करें|बंद|रद्द करें|रद्द|"
                    + "खोजें|खोज|सर्च|साफ़ करें|साफ करें|हटाएं|हटाएँ|अधिक विकल्प|और विकल्प|ज़्यादा विकल्प|ज्यादा विकल्प|"
                    + "பின்|பின்செல்|பின் செல்லவும்|பின்னோக்கி|மேலே செல்லவும்|மேலே செல்|மூடு|மூடவும்|"
                    + "ரத்து செய்|ரத்து|ரத்துசெய்|தேடு|தேடல்|தேடவும்|அழி|அழிக்கவும்|துடை|"
                    + "மேலும் விருப்பங்கள்|கூடுதல் விருப்பங்கள்"
                    + ")$");

    /** Share or picker in SMS/WhatsApp: a view id alone never silences; everything inside a list asks. */
    static boolean unclearOnSharePicker(List<String> labels, String viewId) {
        return unclearOnSharePicker(labels, viewId, false, false);
    }

    static boolean unclearOnSharePicker(List<String> labels, String viewId, boolean inList, boolean isTab) {
        if (inList) return true;
        if (isTab) return false;
        if (labels == null) return true;
        boolean sawLabel = false;
        for (String l : labels) {
            if (l == null) continue;
            String t = l.trim();
            if (t.isEmpty()) continue;
            sawLabel = true;
            if (!PICKER_NAV.matcher(t).matches()) return true;
        }
        return !sawLabel;
    }

    private static boolean isUnclearComposerButton(List<String> labels, String viewId) {
        return isUnclearComposerButton(labels, viewId, false);
    }

    private static boolean mailComposeSafeButton(List<String> labels, String viewId) {
        if (labels != null) {
            for (String l : labels) {
                if (l != null && MAIL_COMPOSE_SAFE_LABEL.matcher(l.trim()).matches()) return true;
            }
        }
        return labelsEmpty(labels) && matchesId(MAIL_COMPOSE_SAFE_ID, viewId);
    }

    private static boolean isUnclearComposerButton(List<String> labels, String viewId, boolean filledComposer) {
        if (filledComposer && ComposerSend.voiceHolding(labels, viewId)) return true;
        if (labels != null) {
            for (String l : labels) {
                if (l != null && SAFE_NAV_LABEL.matcher(l.trim()).matches()) return false;
            }
        }
        if (labelsEmpty(labels) && matchesId(SAFE_COMPOSER_ID, viewId)) return false;
        return true;
    }

    private static final String VAGUE_WORDS = "ok|okay|done|all done|go|go ahead|let's go|submit|confirm|continue|next|proceed|yes|sure|finish|finished|"
                    + "complete|accept|agree|i agree|got it|ready|start|enter|upload|create|apply|"
                    + SafetyMode.GENERIC_TRANSLATED + "|"
                    + "share|comment|reply|respond|शेयर करें|साझा करें|जवाब दें|टिप्पणी|பகிர்|பகிரவும்|பதிலளி|கருத்து|"
                    + "अगला|आगे|ठीक है|हाँ|हां|हो गया|सबमिट करें|जमा करें|पुष्टि करें|जारी रखें|आगे बढ़ें|पूरा करें|स्वीकार करें|"
                    + "அடுத்து|அடுத்தது|சரி|ஆம்|முடிந்தது|சமர்ப்பி|சமர்ப்பிக்கவும்|உறுதி|உறுதிப்படுத்து|உறுதிப்படுத்தவும்|தொடரவும்|தொடர்|முடிக்க|ஏற்கிறேன்|"
            + "(?:go to |move (?:on|to)|continue to |proceed to )?(?:the )?next(?: (?:step|page|screen|section|question|one))?|"
            + "(?:continue|proceed|move on|carry on|keep going)(?: to(?: the)? (?:step|page|screen|section|question))?|done editing|all set|"
            + "submit form|looks good|of course|yep|yeah|"
            + "次|次へ|次へ進む|次に進む|次のステップ|次のページ|進む|続ける|続行|続行する|続きへ|確認|確認する|確定|確定する|完了|完了する|"
            + "決定|はい|了解|実行|適用|同意する|"
            + "下一步|下一页|下一頁|继续|繼續|确定|確定|确认|確認|完成|提交|是|好|好的|同意|"
            + "다음|다음 단계|다음으로|계속|계속하기|확인|완료|제출|예|네|동의|"
            + "التالي|الخطوة التالية|متابعة|موافق|تأكيد|تم|نعم|استمرار|"
            + "далее|дальше|следующий шаг|продолжить|готово|ок|да|подтвердить|далі|продовжити|підтвердити|так|"
            + "weiter zum nächsten schritt|nächster schritt|nächste|fertig|ja|étape suivante|valider|terminer|terminé|oui|d'accord|"
            + "siguiente paso|listo|hecho|aceptar|sí|próximo|próxima etapa|próximo passo|avançar|concluir|concluído|sim|aceitar|"
            + "passo successivo|passaggio successivo|continua|fatto|conferma|sì|volgende|volgende stap|verder|klaar|bevestigen|"
            + "dalej|następny krok|kontynuuj|gotowe|potwierdź|tak|ileri|sonraki|sonraki adım|devam|devam et|tamam|onayla|bitti|"
            + "tiếp|tiếp theo|tiếp tục|xong|xác nhận|berikutnya|selanjutnya|lanjut|lanjutkan|selesai|ya|"
            + "अगला चरण|अगले चरण पर जाएं|आगे जाएं|அடுத்த படி";
    // (also two of them, "Save and continue" or "OK, next", and a count of steps after them)
    private static final java.util.regex.Pattern VAGUE_GO = java.util.regex.Pattern.compile(
            "(?iu)^[^\\p{L}]*(?:(?:save|" + VAGUE_WORDS + ")(?:\\s*[,&+]\\s*|\\s+and\\s+))?(?:" + VAGUE_WORDS + ")"
                    + "(?:[^\\p{L}]*\\d\\s*of\\s*\\d+)?[^\\p{L}]*$");

    /** "OK", "Next", "Submit": words that don't say what the button does with what is written. */
    static boolean vagueGo(String label) {
        return label != null && VAGUE_GO.matcher(label.trim()).matches();
    }

    static boolean vagueGo(List<String> labels) {
        if (labels == null) return false;
        for (String l : labels) if (vagueGo(l)) return true;
        return false;
    }

    private static boolean hasAmbiguousMoneyLabel(List<String> labels) {
        if (labels == null) return false;
        for (String l : labels) {
            if (l != null && AMBIGUOUS_MONEY_CONFIRM.matcher(l.trim()).matches()) return true;
        }
        return false;
    }

    private static boolean matchesId(java.util.regex.Pattern p, String viewId) {
        if (viewId == null || viewId.trim().isEmpty()) return false;
        String id = viewId.substring(viewId.lastIndexOf('/') + 1);
        return p.matcher(id).find();
    }

    /** Checkout / payment screen from a view id or a pane title, as the browser uses the address. */
    static boolean checkoutContext(String viewId, String title) {
        if (matchesId(CHECKOUT_ID, viewId)) return true;
        if (title != null && CHECKOUT_TITLE.matcher(title.trim()).find()) return true;
        return false;
    }

    // ------------------------------------------------------------------ Always takes a second tap (UX-AP2)

    static final String YES_ALWAYS = "Yes, always", JUST_THIS_TIME = "Just this time", DONT_SEND = "Don't send";

    /** The confirm card's answers, after the user picked Always on the contact's card. */
    static List<String> confirmOptions() {
        List<String> o = new ArrayList<>();
        o.add(YES_ALWAYS);
        o.add(JUST_THIS_TIME);
        o.add(DONT_SEND);
        return o;
    }

    /** What the second answer means. TAP_REQUIRED sends and saves nothing until both choices are tapped. */
    enum AfterAlways { SAVE_AND_GO, GO_ONCE, STOP, TAP_REQUIRED }

    /** Only a physical tap on Maya's first card may proceed to the second Always confirmation card. */
    static boolean canConfirmAlways(CardAnswer.Origin firstOrigin) {
        return firstOrigin == CardAnswer.Origin.TAP;
    }

    /**
     * UX-AP2: the confirm card's answer (one of {@link #confirmOptions}, or null for typed, skipped or unanswered),
     * plus how each of the two cards was answered. Only two physical taps on Maya's own cards save an Always.
     * "Just this time" goes once and saves nothing; anything else stops, since the first tap may have been a stray one.
     */
    static AfterAlways afterAlways(String picked, CardAnswer.Origin firstOrigin, CardAnswer.Origin secondOrigin) {
        if (YES_ALWAYS.equals(picked)) {
            return canConfirmAlways(firstOrigin) && secondOrigin == CardAnswer.Origin.TAP
                    ? AfterAlways.SAVE_AND_GO : AfterAlways.TAP_REQUIRED;
        }
        if (JUST_THIS_TIME.equals(picked)) return AfterAlways.GO_ONCE;
        return AfterAlways.STOP;
    }

    // ------------------------------------------------------------------ Saved choices (UX-AP3)

    /** One saved answer as the Saved choices screen lists it. */
    static final class Saved {
        final SendRules.Channel channel;
        final SendRules.Choice choice;
        final String key, name;

        Saved(SendRules.Channel channel, SendRules.Choice choice, String key, String name) {
            this.channel = channel;
            this.choice = choice;
            this.key = key;
            this.name = name;
        }
    }

    /**
     * Every saved Always and Never, one item per contact and channel, sorted by the contact's name, then by channel
     * (calls, texts, WhatsApp, email). A rule with no name shows its key.
     */
    static List<Saved> savedChoices(SendRules.Store store) {
        List<Saved> out = new ArrayList<>();
        for (SendRules.Store.Rule r : store.all()) {
            String name = r.name == null || r.name.trim().isEmpty() ? r.key : r.name.trim();
            out.add(new Saved(r.channel, r.choice, r.key, name));
        }
        Collections.sort(out, (a, b) -> {
            int c = a.name.toLowerCase(Locale.ROOT).compareTo(b.name.toLowerCase(Locale.ROOT));
            return c != 0 ? c : a.channel.compareTo(b.channel);
        });
        return out;
    }

    /** Removes one saved answer: the next card for that contact and channel asks again. */
    static void remove(SendRules.Store store, Saved s) {
        store.remove(s.channel, s.key);
    }
}
