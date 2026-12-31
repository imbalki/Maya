package app.maya;

import android.Manifest;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Looper;
import android.provider.ContactsContract;
import android.telephony.SmsManager;
import android.telephony.SubscriptionManager;
import android.telephony.TelephonyManager;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.json.JSONArray;

/**
 * send_text and call_contact on the phone: the contacts, Maya's cards, Android's permission and SIM, SmsManager and the
 * call. The rules are DirectRules. Nothing here writes a number or the words anywhere.
 */
final class DirectPhone implements DirectRules.Phone {
    static final String TEXT = "send_text", CALL = "call_contact", SEARCH = "contacts_search",
            OPEN_CHAT = OpenChat.NAME;
    private static final long SENT_MS = 60_000L;
    static final long START_MS = 30_000L;
    /** How long after the step begins the call waits before reporting UNSURE (never "Not sent", never a retry). */
    static final long FINISH_MS = 15_000L;

    private final MayaService svc;
    private final String chat = McpServer.CALLER_CHAT.get(), run = McpServer.CALLER_RUN.get(),
            key = McpServer.CALLER_KEY.get();
    private final java.util.function.BooleanSupplier gone = McpServer.CALLER_GONE.get();
    private volatile boolean sawGone;
    /** The SIM the text goes from (see ready). */
    private int sim = SubscriptionManager.INVALID_SUBSCRIPTION_ID;

    private DirectPhone(MayaService svc) {
        this.svc = svc;
    }

    static void list(JSONArray t) throws org.json.JSONException {
        t.put(Tools.tool(TEXT, "Send a text message (SMS). For a text use this first, never the Messages app's screen. "
                + "Maya finds the contact, shows the user the person and the exact words, and sends only after their OK: "
                + "don't call confirm or ask before it. For \"text Asha\" call it at once with that name: ask only for missing words, "
                + "never for the number, and don't open Contacts first. (WhatsApp and mail: in their apps, as before.)",
                Tools.props().put("to", Tools.strProp("The contact's name as the user said it, or the number the user gave"))
                        .put("text", Tools.strProp("The exact words to send")),
                "to", "text"));
        t.put(Tools.tool(CALL, "Place a phone call, only when the user asked for a call. For a call use this first, never "
                + "the Phone app's screen. Maya finds the contact and asks the user on its own card: don't call confirm before it.",
                Tools.props().put("to", Tools.strProp("The contact's name as the user said it, or the number the user gave")), "to"));
        t.put(Tools.tool(SEARCH, "Search the phone's saved contacts for a person. Use this first when you need to find someone, "
                + "never the Contacts app or a chat app. Returns whether one, several or none match; it never returns numbers. "
                + "Several or none match: ask the user, never guess or use a name from a page. Messages still only go to approved contacts.",
                Tools.props().put("name", Tools.strProp("The name as the user said it, or the number they gave")), "name"));
        t.put(Tools.tool(OPEN_CHAT, "Open a WhatsApp or WhatsApp Business chat directly for a named contact or number, "
                + "with optional pre-filled text or picture. Use this first for any reply, text or picture to a named "
                + "contact in WhatsApp instead of opening the app and searching. Finds the contact with the saved contacts "
                + "(several matches ask the user; no match says so). NEVER sends: check the fresh screen (to reply, read "
                + "the last messages first) and tap Send when ready (Maya asks on a card)." + FreshScreen.NOTE,
                Tools.props().put("app", Tools.strProp("App: \"whatsapp\" (default) or \"whatsapp_business\""))
                        .put("to", Tools.strProp("The contact's name as the user said it, or the number they gave"))
                        .put("text", Tools.strProp("Optional: message text to pre-fill (or caption with a picture)"))
                        .put("picture", Tools.strProp("Optional: path of a picture kept or shown in this chat, or in /root/.maya/work")),
                "app", "to"));
    }

    static String run(MayaService svc, SendRules.Channel ch, String to, String text) throws InterruptedException {
        // as with the Messages and Phone apps' screens: nothing goes out while the phone is locked
        if (Triggers.locked(svc)) {
            String wait = Schedules.awaitUnlock(svc, McpServer.CALLER_CHAT.get(), ch == SendRules.Channel.CALL ? CALL : TEXT);
            if (wait != null) return wait;
            if (Triggers.locked(svc)) return "Phone is locked: nothing was sent or called. Tell the user to unlock the phone, or stop here.";
        }
        return DirectRules.run(new DirectPhone(svc), Tools.contactRules(svc), DirectRules.MEMORY, ch, to, text);
    }

    static String search(MayaService svc, String name) throws InterruptedException {
        if (Triggers.locked(svc)) {
            return "Phone is locked: Maya cannot search contacts while locked. Tell the user to unlock the phone, or stop here.";
        }
        DirectPhone p = new DirectPhone(svc);
        String words = DirectRules.MEMORY.words(p.chat(), p.mark(), p.ownWords());
        return DirectRules.search(name, p.contacts(true), words, p.numbers(), p.region());
    }

    /** Resolved contact for {@code open_chat}: either one target or an error message (never leaking numbers/names). */
    static final class ChatTarget {
        final DirectRules.Target target;
        final String error;

        ChatTarget(DirectRules.Target target, String error) {
            this.target = target;
            this.error = error;
        }
    }

    /**
     * Resolves a contact for {@code open_chat} using the same contact lookup rules as {@code send_text}:
     * several matches ask the owner on Maya's choice card; no match says so; numbers without a country code use the
     * phone's country (SIM, network, or locale).
     */
    static ChatTarget resolveForChat(MayaService svc, String to, String appLabel) throws InterruptedException {
        if (to == null || to.trim().isEmpty()) {
            return new ChatTarget(null, "Not opened: say who the chat is for (contact name or number).");
        }
        DirectPhone p = new DirectPhone(svc);
        if (p.over()) return new ChatTarget(null, "Not opened: the task was stopped.");
        String region = p.chatRegion();
        ContactNames.NumberNorm norm = ContactNames.e164(region);
        String mark = p.mark();
        String words = DirectRules.MEMORY.words(p.chat(), mark, p.ownWords());
        DirectRules.Found f = DirectRules.find(to.trim(), p.contacts(SendRules.digits(to.trim()) == null), words, norm, region);
        if (f.why != null) return new ChatTarget(null, "Not opened: " + f.why);
        if (f.targets.size() == 1) return new ChatTarget(f.targets.get(0), null);
        List<String> names = new ArrayList<>();
        for (DirectRules.Target t : f.targets) names.add(p.who(t));
        DirectRules.Answer a = p.ask(MayaCards.Action.MESSAGE,
                svc.getString(R.string.maya_open_chat_which, appLabel), names, f.targets);
        if (a.pick == DirectRules.Pick.ONE && a.index >= 0 && a.index < f.targets.size()) {
            return new ChatTarget(f.targets.get(a.index), null);
        }
        if (a.pick == DirectRules.Pick.WORDS && !VoiceAnswers.refuses(a.words)) {
            DirectRules.MEMORY.said(p.chat(), mark, a.words);
            return new ChatTarget(null, "Not opened: " + DirectRules.OWN_WORDS + " " + a.words
                    + " Do what they say; if it's unclear, ask them.");
        }
        return new ChatTarget(null, "Not opened: the user did not choose a contact. Stop here and ask them.");
    }

    private String chatRegion() {
        String net = null;
        try {
            TelephonyManager tm = svc.getSystemService(TelephonyManager.class);
            if (tm != null) net = tm.getNetworkCountryIso();
        } catch (RuntimeException ignored) {
        }
        return OpenChat.pickRegion(region(), net, java.util.Locale.getDefault().getCountry());
    }

    // ------------------------------------------------------------------ the user's words, and what they said no to

    /** {the user's own words, which were the last}, read on the main thread; nulls when they can't be read now. */
    private static String[] own(MayaService svc, String chat) throws InterruptedException {
        final String[][] out = {{null, null}};
        if (chat == null) return out[0];
        if (Looper.myLooper() == Looper.getMainLooper()) return ChatHub.get(svc).ownWords(chat);
        CountDownLatch got = new CountDownLatch(1);
        svc.runOnMain(() -> {
            try {
                out[0] = ChatHub.get(svc).ownWords(chat);
            } finally {
                got.countDown();
            }
        });
        return got.await(2, TimeUnit.SECONDS) ? out[0] : new String[]{null, null};
    }

    /** The answer to the agent's own question: words that are none of its options are the user's own. */
    static String heard(MayaService svc, String answer, List<String> options) throws InterruptedException {
        DirectRules.Answer a = read(new MayaService.QuestionAnswer(answer, null), options);
        if (a.pick == DirectRules.Pick.WORDS) {
            String chat = McpServer.CALLER_CHAT.get();
            DirectRules.MEMORY.said(chat, own(svc, chat)[1], a.words);
        }
        return answer;
    }

    /** The owner's own answers on question cards in this job (never card options, page text, or other people's messages). */
    static String cardWords(MayaService svc, String chat) throws InterruptedException {
        if (chat == null) return "";
        String mark = own(svc, chat)[1];
        return DirectRules.MEMORY.words(chat, mark, "");
    }

    @Override
    public String chat() {
        return chat;
    }

    @Override
    public String mark() throws InterruptedException {
        return own(svc, chat)[1];
    }

    @Override
    public String ownWords() throws InterruptedException {
        return own(svc, chat)[0];
    }

    @Override
    public String taskWords() throws InterruptedException {
        if (chat == null) return null;
        final String[] out = new String[1];
        CountDownLatch got = new CountDownLatch(1);
        svc.runOnMain(() -> {
            try {
                out[0] = ChatHub.get(svc).userWords(chat);
            } finally {
                got.countDown();
            }
        });
        got.await(2, TimeUnit.SECONDS);
        return out[0];
    }

    /** Pure decision helper for {@link #over()}: never reads a socket on the main thread. */
    static boolean isOver(boolean controlRevoked, boolean runOver, boolean chatStopped, boolean outsideStopped,
                          boolean onMainThread, java.util.function.BooleanSupplier gone, boolean sawGone) {
        if (controlRevoked || runOver || chatStopped || outsideStopped || sawGone) return true;
        if (gone == null) return false;
        return onMainThread ? McpServer.lastKnownGone(gone) : gone.getAsBoolean();
    }

    @Override
    public boolean over() {
        boolean onMain = Looper.myLooper() == Looper.getMainLooper();
        boolean revoked = svc.controlRevoked() != null;
        boolean runOver = McpServer.over(run);
        boolean chatStopped = chat != null && ChatHub.get(svc).isRunStopped(chat, run);
        boolean outStopped = Background.outside(key) && Background.outsideStopped(key) != null;
        if (revoked || runOver || chatStopped || outStopped || sawGone) return true;
        if (isOver(false, false, false, false, onMain, gone, false)) {
            sawGone = true;
            return true;
        }
        return false;
    }

    @Override
    public boolean locked() {
        return Triggers.locked(svc);
    }

    @Override
    public boolean paused() {
        return svc.paused();
    }

    /** Android's own quick look-up by number (this runs right before the send, on the main thread). */
    @Override
    public boolean has(DirectRules.Target t) {
        if (t.name == null) return true;
        Uri by = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(t.number));
        String region = region();
        ContactNames.NumberNorm norm = ContactNames.e164(region);
        try (Cursor c = svc.getContentResolver().query(by, new String[]{ContactsContract.PhoneLookup.DISPLAY_NAME,
                ContactsContract.PhoneLookup.NUMBER}, null, null, null)) {
            while (c != null && c.moveToNext()) {
                if (t.name.equals(String.valueOf(c.getString(0)).trim()) && DirectRules.same(t.number, c.getString(1), norm, region)) return true;
            }
        } catch (RuntimeException ignored) { // (can't be read: not known to be so)
        }
        return false;
    }

    // ------------------------------------------------------------------ contacts, permission, SIM

    @Override
    public ContactNames.NumberNorm numbers() {
        return ContactNames.e164(region());
    }

    /** The country of the phone's SIMs, for numbers saved without one; null when they differ or it isn't known. */
    @Override
    public String region() {
        String one = null;
        try {
            TelephonyManager tm = svc.getSystemService(TelephonyManager.class);
            SubscriptionManager subs = svc.getSystemService(SubscriptionManager.class);
            for (int slot = 0; slot < tm.getActiveModemCount(); slot++) {
                if (tm.getSimState(slot) != TelephonyManager.SIM_STATE_READY) continue;
                int[] of = subs.getSubscriptionIds(slot);
                String country = of == null || of.length == 0 ? null : tm.createForSubscriptionId(of[0]).getSimCountryIso();
                if (country == null || country.trim().isEmpty() || one != null && !one.equalsIgnoreCase(country.trim())) return null;
                one = country.trim().toUpperCase(java.util.Locale.US);
            }
        } catch (RuntimeException e) { // (Android won't tell Maya about the SIMs)
            return null;
        }
        return one;
    }

    private boolean may(String permission) {
        return svc.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
    }

    @Override
    public ContactNames.Read contacts(boolean ask) throws InterruptedException {
        if (!may(Manifest.permission.READ_CONTACTS) && ask && !ContactNames.askedThisTask()) {
            ContactNames.markAskedThisTask();
            PhoneToolActivity.run(svc, PhoneToolActivity.CONTACTS_PERMISSION, null, 120);
        }
        return may(Manifest.permission.READ_CONTACTS) ? ContactNames.all(svc) : null;
    }

    @Override
    public String ready(SendRules.Channel ch) throws InterruptedException {
        boolean call = ch == SendRules.Channel.CALL;
        String permission = call ? Manifest.permission.CALL_PHONE : Manifest.permission.SEND_SMS;
        if (!may(permission)) {
            PhoneToolActivity.run(svc, call ? PhoneToolActivity.CALL_PERMISSION : PhoneToolActivity.SMS_PERMISSION, null, 120);
            if (!may(permission)) {
                return "Android doesn't allow Maya to " + (call ? "place calls" : "send texts") + ", because the user didn't allow it. "
                        + "Stop here and tell them: they can allow it in the phone's Settings > Apps > Maya > Permissions.";
            }
        }
        return call ? null : pickSim();
    }

    /** The phone's own choice of SIM for texts; with none set and two SIMs, the user's. */
    private String pickSim() throws InterruptedException {
        try {
            int usual = SubscriptionManager.getDefaultSmsSubscriptionId();
            if (SubscriptionManager.isValidSubscriptionId(usual) && SubscriptionManager.getSlotIndex(usual) >= 0) {
                sim = usual;
                return null;
            }
            TelephonyManager tm = svc.getSystemService(TelephonyManager.class);
            SubscriptionManager subs = svc.getSystemService(SubscriptionManager.class);
            List<Integer> ids = new ArrayList<>();
            List<String> names = new ArrayList<>();
            for (int slot = 0; tm != null && subs != null && slot < tm.getActiveModemCount(); slot++) {
                int[] of = tm.getSimState(slot) == TelephonyManager.SIM_STATE_READY ? subs.getSubscriptionIds(slot) : null;
                if (of == null || of.length == 0) continue;
                String net = tm.createForSubscriptionId(of[0]).getSimOperatorName();
                ids.add(of[0]);
                names.add(net == null || net.trim().isEmpty() ? svc.getString(R.string.maya_direct_sim, slot + 1)
                        : svc.getString(R.string.maya_direct_sim_of, slot + 1, net.trim()));
            }
            if (ids.isEmpty()) return "the phone has no SIM that Maya can text from. Tell the user.";
            int which = 0;
            if (ids.size() > 1) {
                DirectRules.Answer a = ask(MayaCards.Action.MESSAGE, svc.getString(R.string.maya_direct_which_sim), names, java.util.Collections.emptyList());
                if (a.pick != DirectRules.Pick.ONE) return "the user didn't choose a SIM. Stop here and tell them.";
                which = a.index;
            }
            sim = ids.get(which);
            return null;
        } catch (RuntimeException e) { // (Android won't tell Maya about the SIMs)
            return "Maya can't tell which SIM to use. Ask the user to choose a SIM for texts in the phone's Settings, under SIMs.";
        }
    }

    // ------------------------------------------------------------------ the cards

    /** about: whom the card is about, as far as it is known. */
    private DirectRules.Answer ask(MayaCards.Action action, String question, List<String> options, List<DirectRules.Target> about)
            throws InterruptedException {
        MayaCards.next(action);
        if (chat != null) MayaCards.unless(() -> {
            String mark = ChatHub.get(svc).ownWords(chat)[1];
            boolean refused = false;
            for (DirectRules.Target t : about) refused |= DirectRules.MEMORY.refused(chat, mark, t.number);
            return refused;
        });
        return read(svc.askQuestionWithOrigin(question, options, false, null), options);
    }

    /** ONE with its index for an option, WORDS for the user's own words, else NO (skipped, not answered, stopped). */
    private static DirectRules.Answer read(MayaService.QuestionAnswer a, List<String> options) {
        String t = a.text == null ? "" : a.text;
        int from = t.indexOf('\u201c'), to = t.lastIndexOf('\u201d');
        if (!t.startsWith("ANSWER") || from < 0 || to <= from) return new DirectRules.Answer(DirectRules.Pick.NO, null, -1);
        String said = t.substring(from + 1, to);
        int i = t.startsWith("ANSWER: ") ? options.indexOf(said) : -1;
        return i >= 0 ? new DirectRules.Answer(DirectRules.Pick.ONE, null, i, a.origin == CardAnswer.Origin.TAP)
                : new DirectRules.Answer(DirectRules.Pick.WORDS, said, -1);
    }

    private static DirectRules.Answer as(DirectRules.Answer a, DirectRules.Pick... order) {
        return a.pick != DirectRules.Pick.ONE ? a : new DirectRules.Answer(order[a.index], null, a.index, a.tapped);
    }

    private static MayaCards.Action action(SendRules.Channel ch) {
        return ch == SendRules.Channel.CALL ? MayaCards.Action.CALL : MayaCards.Action.MESSAGE;
    }

    private String who(DirectRules.Target t) {
        return t.name == null ? t.number : svc.getString(R.string.maya_direct_who, t.name, t.number);
    }

    @Override
    public DirectRules.Answer choose(SendRules.Channel ch, List<DirectRules.Target> from) throws InterruptedException {
        List<String> names = new ArrayList<>();
        for (DirectRules.Target t : from) names.add(who(t));
        return ask(action(ch), svc.getString(ch == SendRules.Channel.CALL ? R.string.maya_direct_which_call
                : R.string.maya_direct_which_sms), names, from);
    }

    @Override
    public boolean hasCode(String text) {
        return OtpCopy.textHasCode(svc, text);
    }

    @Override
    public DirectRules.Answer card(SendRules.Channel ch, DirectRules.Target t, String text, DirectRules.Went earlier) throws InterruptedException {
        List<DirectRules.Target> about = java.util.Collections.singletonList(t);
        boolean call = ch == SendRules.Channel.CALL;
        boolean codeWarn = !call && hasCode(text);
        String before = earlier == DirectRules.Went.OUT ? svc.getString(R.string.maya_direct_again) + "\n"
                : earlier == DirectRules.Went.UNSURE ? svc.getString(R.string.maya_direct_maybe) + "\n" : "";
        String question = call ? svc.getString(R.string.maya_contact_card_call, who(t))
                : before + svc.getString(R.string.maya_direct_card, who(t), text);
        if (codeWarn) question = OtpRules.withScamWarning(svc.getString(R.string.card_otp_scam_warning), question);
        List<String> options = new ArrayList<>();
        List<DirectRules.Pick> picks = new ArrayList<>();
        add(options, picks, R.string.maya_contact_this_time, DirectRules.Pick.THIS_TIME);
        if (!codeWarn && DirectRules.offersAlways(DirectRules.ASK_EVERY_MESSAGE, ch, t)) {
            add(options, picks, R.string.maya_contact_always_this, DirectRules.Pick.ALWAYS);
        }
        if (!call) add(options, picks, R.string.maya_direct_change, DirectRules.Pick.CHANGE);
        add(options, picks, R.string.maya_contact_dont, DirectRules.Pick.NO);
        add(options, picks, R.string.maya_contact_never, DirectRules.Pick.NEVER);
        DirectRules.Answer a = as(ask(action(ch), question, options, about), picks.toArray(new DirectRules.Pick[0]));
        // said aloud, "always" is a yes for now: only a finger keeps it
        return a.pick == DirectRules.Pick.ALWAYS && !a.tapped
                ? new DirectRules.Answer(DirectRules.Pick.THIS_TIME, null, a.index) : a;
    }

    private void add(List<String> options, List<DirectRules.Pick> picks, int label, DirectRules.Pick pick) {
        options.add(svc.getString(label));
        picks.add(pick);
    }

    /** Do these answers belong to the card that asks for a text's new words? */
    static boolean asksNewWords(Context c, List<String> options) {
        return options != null && options.contains(c.getString(R.string.maya_direct_keep));
    }

    @Override
    public DirectRules.Answer newWords(DirectRules.Target t, String text) throws InterruptedException {
        return as(ask(MayaCards.Action.MESSAGE, svc.getString(R.string.maya_direct_new_words, who(t), text),
                Arrays.asList(svc.getString(R.string.maya_direct_keep), svc.getString(R.string.maya_direct_dont_send)), java.util.Collections.singletonList(t)),
                DirectRules.Pick.ONE, DirectRules.Pick.NO);
    }

    // ------------------------------------------------------------------ out

    /** Fresh socket hang-up check on a background thread (at most 500 ms) directly before committing a send or call. */
    private boolean finalGone() {
        if (sawGone) return true;
        if (McpServer.freshGone(gone, McpServer.FINAL_GONE_TIMEOUT_MS)) {
            sawGone = true;
            return true;
        }
        return false;
    }

    /** Runs step on the posted thread after still, a fresh background gone probe (500 ms max), and a final over check. */
    static DirectRules.Went runFinalStep(java.util.function.Consumer<Runnable> post,
                                         java.util.function.BooleanSupplier still,
                                         java.util.function.BooleanSupplier cancelled,
                                         java.util.function.BooleanSupplier freshGoneCheck,
                                         java.util.function.BooleanSupplier stillNotOver,
                                         DirectRules.Went[] how,
                                         Runnable step) throws InterruptedException {
        NewNote.Start start = NewNote.start(post, () -> {
            if (still.getAsBoolean() && !freshGoneCheck.getAsBoolean() && stillNotOver.getAsBoolean()) step.run();
            else how[0] = DirectRules.Went.CHANGED;
        }, START_MS, FINISH_MS, cancelled);
        if (start == NewNote.Start.TOO_LATE) {
            return cancelled.getAsBoolean() ? DirectRules.Went.CHANGED : DirectRules.Went.FAILED; // (it doesn't start any more)
        }
        return start == NewNote.Start.UNSURE ? DirectRules.Went.UNSURE : how[0];
    }

    /** Runs step on the main thread, where still is asked and step goes in one go; step leaves in how what is known of it. */
    private DirectRules.Went now(DirectRules.Went[] how, java.util.function.BooleanSupplier still, Runnable step) throws InterruptedException {
        java.util.function.BooleanSupplier cancelled = () -> over() || paused() || locked();
        return runFinalStep(svc::runOnMain, still, cancelled, this::finalGone, () -> !over(), how, step);
    }

    @Override
    public void notedAlways(SendRules.Channel ch, DirectRules.Target t, String text) {
        if (chat == null) return;
        String who = DirectRules.alwaysWho(t);
        String app = svc.getString(ch == SendRules.Channel.CALL ? R.string.maya_saved_calls : R.string.maya_saved_texts);
        final String line = ch == SendRules.Channel.CALL
                ? svc.getString(R.string.maya_direct_always_called, who, app)
                : svc.getString(R.string.maya_direct_always_sent, who, app, text == null ? "" : text);
        svc.runOnMain(() -> {
            ChatHub hub = ChatHub.get(svc);
            Sessions.Session s = hub.sessions.find(chat);
            if (s != null) hub.note(s, Bubble.Kind.STEP, line);
        });
    }

    @Override
    public void notedNever(SendRules.Channel ch, DirectRules.Target t) {
        if (chat == null) return;
        String who = DirectRules.alwaysWho(t);
        final String line = svc.getString(ch == SendRules.Channel.CALL
                ? R.string.maya_direct_never_call : R.string.maya_direct_never_text, who);
        svc.runOnMain(() -> {
            ChatHub hub = ChatHub.get(svc);
            Sessions.Session s = hub.sessions.find(chat);
            if (s != null) hub.note(s, Bubble.Kind.STEP, line);
        });
    }

    @Override
    public DirectRules.Went go(SendRules.Channel ch, String number, String text, java.util.function.BooleanSupplier still)
            throws InterruptedException {
        final DirectRules.Went[] how = {DirectRules.Went.FAILED}; // nothing was handed to the phone yet
        if (ch == SendRules.Channel.CALL) {
            Intent call = new Intent(Intent.ACTION_CALL, Uri.fromParts("tel", number, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            return now(how, still, () -> {
                how[0] = DirectRules.Went.UNSURE;
                try {
                    svc.startActivity(call);
                    how[0] = DirectRules.Went.OUT;
                } catch (SecurityException | android.content.ActivityNotFoundException e) {
                    how[0] = DirectRules.Went.FAILED;
                }
            });
        }
        return send(number, text, still, how);
    }

    private boolean simReady() {
        int slot = SubscriptionManager.getSlotIndex(sim);
        TelephonyManager tm = svc.getSystemService(TelephonyManager.class);
        return slot >= 0 && tm != null && tm.getSimState(slot) == TelephonyManager.SIM_STATE_READY;
    }

    /** Android's reasons that mean a part never left the phone (no signal, airplane mode, a blocked number...). */
    private static final List<Integer> NEVER_LEFT = Arrays.asList(SmsManager.RESULT_ERROR_RADIO_OFF, SmsManager.RESULT_ERROR_NULL_PDU,
            SmsManager.RESULT_ERROR_NO_SERVICE, SmsManager.RESULT_ERROR_LIMIT_EXCEEDED, SmsManager.RESULT_ERROR_FDN_CHECK_FAILURE,
            SmsManager.RESULT_ERROR_SHORT_CODE_NOT_ALLOWED, SmsManager.RESULT_ERROR_SHORT_CODE_NEVER_ALLOWED);

    private DirectRules.Went send(String number, String text, java.util.function.BooleanSupplier still, DirectRules.Went[] how)
            throws InterruptedException {
        final int[] count = new int[3]; // parts that went, that never left, that the network did not take
        final long since = System.currentTimeMillis();
        final SmsManager sms;
        final ArrayList<String> parts;
        try {
            sms = SmsManager.getSmsManagerForSubscriptionId(sim);
            parts = sms.divideMessage(text);
        } catch (RuntimeException e) {
            return how[0];
        }
        if (!DirectRules.whole(parts, text)) return DirectRules.Went.ALTERED;
        final CountDownLatch all = new CountDownLatch(parts.size());
        final String action = "app.maya.TEXT_WENT." + UUID.randomUUID();
        final ArrayList<PendingIntent> went = new ArrayList<>();
        for (int i = 0; i < parts.size(); i++) {
            went.add(PendingIntent.getBroadcast(svc, i, new Intent(action).setPackage(svc.getPackageName()),
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_ONE_SHOT));
        }
        BroadcastReceiver told = new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent i) {
                synchronized (count) {
                    if (getResultCode() == android.app.Activity.RESULT_OK) count[0]++;
                    else if (NEVER_LEFT.contains(getResultCode())) count[1]++;
                    else count[2]++;
                }
                all.countDown();
            }
        };
        IntentFilter f = new IntentFilter(action);
        if (Build.VERSION.SDK_INT >= 33) svc.registerReceiver(told, f, Context.RECEIVER_NOT_EXPORTED);
        else svc.registerReceiver(told, f);
        try {
            DirectRules.Went handed = now(how, still, () -> {
                if (!simReady()) return;
                how[0] = DirectRules.Went.UNSURE;
                try {
                    sms.sendMultipartTextMessage(number, null, parts, went, null);
                    how[0] = DirectRules.Went.OUT;
                } catch (SecurityException | IllegalArgumentException e) { // refused before anything went
                    how[0] = DirectRules.Went.FAILED;
                }
            });
            if (handed != DirectRules.Went.OUT) return handed;
            all.await(SENT_MS, TimeUnit.MILLISECONDS);
            DirectRules.Went w;
            synchronized (count) {
                w = DirectRules.parts(parts.size(), count[0], count[1], count[2]);
            }
            if (w != DirectRules.Went.UNSURE && w != DirectRules.Went.NOT_TAKEN) return w;
            DirectRules.Went listed = null; // the phone's own list knows best, where Maya may read it
            for (int i = 0; listed == null && i < 3 && !over(); i++) {
                if (i > 0) Thread.sleep(1500);
                listed = DirectRules.listed(new PhoneTools(svc).textType(number, text, since - 2000, numbers(), region()));
            }
            return listed == null ? w : listed;
        } finally {
            svc.unregisterReceiver(told);
        }
    }
}
