package app.maya;

import android.Manifest;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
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
    static final String TEXT = "send_text", CALL = "call_contact";
    private static final long SENT_MS = 60_000L, START_MS = 5000L;

    private final MayaService svc;
    private final String chat = McpServer.CALLER_CHAT.get();
    /** The SIM the text goes from (see ready). */
    private int sim = SubscriptionManager.INVALID_SUBSCRIPTION_ID;

    private DirectPhone(MayaService svc) {
        this.svc = svc;
    }

    static void list(JSONArray t) throws org.json.JSONException {
        t.put(Tools.tool(TEXT, "Send a text message (SMS). For a text use this first, never the Messages app's screen. "
                + "Maya finds the contact, shows the user the person and the exact words, and sends only after their OK: "
                + "don't call confirm or ask before it. (WhatsApp and mail: in their apps, as before.)",
                Tools.props().put("to", Tools.strProp("The contact's name as the user said it, or the number the user gave"))
                        .put("text", Tools.strProp("The exact words to send")),
                "to", "text"));
        t.put(Tools.tool(CALL, "Place a phone call, only when the user asked for a call. For a call use this first, never "
                + "the Phone app's screen. Maya finds the contact and asks the user on its own card: don't call confirm before it.",
                Tools.props().put("to", Tools.strProp("The contact's name as the user said it, or the number the user gave")), "to"));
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

    // ------------------------------------------------------------------ the user's words, and what they said no to

    /** {the user's own words, which were the last}, read on the main thread; nulls when they can't be read now. */
    private static String[] own(MayaService svc, String chat) throws InterruptedException {
        final String[][] out = {{null, null}};
        if (chat == null) return out[0];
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

    private static boolean here(SendRules.Channel ch) {
        return ch == SendRules.Channel.SMS || ch == SendRules.Channel.CALL;
    }

    /** Was a text or call to them refused already since the user last wrote? (the Messages app's Send asks this too) */
    static boolean refused(MayaService svc, SendRules.Channel ch, String... who) throws InterruptedException {
        String chat = McpServer.CALLER_CHAT.get();
        return here(ch) && DirectRules.MEMORY.refused(chat, own(svc, chat)[1], ch, SystemClock.elapsedRealtime(), who);
    }

    /** The user said no on the card of a text or call: kept. What the agent is told; usual for any other channel. */
    static String no(MayaService svc, SendRules.Channel ch, String usual, String... who) throws InterruptedException {
        if (!here(ch)) return usual;
        String chat = McpServer.CALLER_CHAT.get();
        DirectRules.MEMORY.no(chat, own(svc, chat)[1], ch, SystemClock.elapsedRealtime(), who);
        return DirectRules.no(ch);
    }

    /** The answer to the agent's own question: words that are none of its options are the user's own. */
    static String heard(MayaService svc, String answer, List<String> options) throws InterruptedException {
        DirectRules.Answer a = read(new MayaService.QuestionAnswer(answer, null), options);
        if (a.pick == DirectRules.Pick.WORDS) {
            String chat = McpServer.CALLER_CHAT.get();
            DirectRules.MEMORY.said(chat, own(svc, chat)[1], a.words, SystemClock.elapsedRealtime());
        }
        return answer;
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

    @Override
    public boolean over() {
        java.util.function.BooleanSupplier gone = McpServer.CALLER_GONE.get();
        return svc.controlRevoked() != null || McpServer.over(McpServer.CALLER_RUN.get()) || gone != null && gone.getAsBoolean();
    }

    @Override
    public long now() {
        return SystemClock.elapsedRealtime();
    }

    // ------------------------------------------------------------------ contacts, permission, SIM

    @Override
    public ContactNames.NumberNorm numbers() {
        return ContactNames.e164(region());
    }

    @Override
    public String region() {
        return ContactNames.regionOf(svc);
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
                DirectRules.Answer a = ask(MayaCards.Action.MESSAGE, svc.getString(R.string.maya_direct_which_sim), names);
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

    private DirectRules.Answer ask(MayaCards.Action action, String question, List<String> options) throws InterruptedException {
        MayaCards.next(action);
        return read(svc.askQuestionWithOrigin(question, options, false, null), options);
    }

    /** ONE with its index for an option, WORDS for the user's own words, else NO (skipped, not answered, stopped). */
    private static DirectRules.Answer read(MayaService.QuestionAnswer a, List<String> options) {
        String t = a.text == null ? "" : a.text;
        int from = t.indexOf('\u201c'), to = t.lastIndexOf('\u201d');
        if (!t.startsWith("ANSWER") || from < 0 || to <= from) return new DirectRules.Answer(DirectRules.Pick.NO, null, -1, a.origin);
        String said = t.substring(from + 1, to);
        int i = t.startsWith("ANSWER: ") ? options.indexOf(said) : -1;
        return i >= 0 ? new DirectRules.Answer(DirectRules.Pick.ONE, null, i, a.origin)
                : new DirectRules.Answer(DirectRules.Pick.WORDS, said, -1, a.origin);
    }

    private static DirectRules.Answer as(DirectRules.Answer a, DirectRules.Pick... order) {
        return a.pick != DirectRules.Pick.ONE ? a : new DirectRules.Answer(order[a.index], null, a.index, a.origin);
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
                : R.string.maya_direct_which_sms), names);
    }

    @Override
    public DirectRules.Answer card(SendRules.Channel ch, DirectRules.Target t, String text) throws InterruptedException {
        boolean call = ch == SendRules.Channel.CALL;
        List<String> shown = new ArrayList<>();
        List<DirectRules.Pick> picks = new ArrayList<>();
        shown.add(svc.getString(R.string.maya_contact_this_time));
        picks.add(DirectRules.Pick.THIS_TIME);
        if (!call) {
            shown.add(svc.getString(R.string.maya_direct_change));
            picks.add(DirectRules.Pick.CHANGE);
        }
        if (t.sure) {
            shown.add(svc.getString(R.string.maya_contact_always));
            picks.add(DirectRules.Pick.ALWAYS);
        }
        shown.add(svc.getString(t.sure ? R.string.maya_contact_never : R.string.maya_contact_dont));
        picks.add(t.sure ? DirectRules.Pick.NEVER : DirectRules.Pick.NO);
        return as(ask(action(ch), call ? svc.getString(R.string.maya_contact_card_call, who(t))
                : svc.getString(R.string.maya_direct_card, who(t), text), shown), picks.toArray(new DirectRules.Pick[0]));
    }

    @Override
    public DirectRules.Answer always(SendRules.Channel ch, DirectRules.Target t) throws InterruptedException {
        return as(ask(action(ch), svc.getString(ch == SendRules.Channel.CALL ? R.string.maya_always_confirm_call
                : R.string.maya_always_confirm_sms, who(t)), Arrays.asList(svc.getString(R.string.maya_always_confirm_yes),
                svc.getString(R.string.maya_always_confirm_once), svc.getString(R.string.maya_always_confirm_dont))),
                DirectRules.Pick.ALWAYS, DirectRules.Pick.THIS_TIME, DirectRules.Pick.NO);
    }

    @Override
    public DirectRules.Answer newWords(DirectRules.Target t, String text) throws InterruptedException {
        return as(ask(MayaCards.Action.MESSAGE, svc.getString(R.string.maya_direct_new_words, who(t), text),
                Arrays.asList(svc.getString(R.string.maya_direct_keep), svc.getString(R.string.maya_direct_dont_send))),
                DirectRules.Pick.ONE, DirectRules.Pick.NO);
    }

    // ------------------------------------------------------------------ out

    @Override
    public DirectRules.Went go(SendRules.Channel ch, String number, String text) {
        return ch == SendRules.Channel.CALL ? call(number) : send(number, text);
    }

    private DirectRules.Went call(String number) {
        Intent call = new Intent(Intent.ACTION_CALL, Uri.fromParts("tel", number, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            NewNote.Start s = NewNote.start(svc::runOnMain, () -> svc.startActivity(call), START_MS);
            return s == NewNote.Start.REQUESTED ? DirectRules.Went.OUT
                    : s == NewNote.Start.UNSURE ? DirectRules.Went.UNSURE : DirectRules.Went.FAILED;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return DirectRules.Went.UNSURE;
        }
    }

    private DirectRules.Went send(String number, String text) {
        final int[] count = new int[2]; // parts that went, parts that failed
        BroadcastReceiver told = null;
        try {
            SmsManager sms = SmsManager.getSmsManagerForSubscriptionId(sim);
            ArrayList<String> parts = sms.divideMessage(text);
            final CountDownLatch all = new CountDownLatch(parts.size());
            final String action = "app.maya.TEXT_WENT." + UUID.randomUUID();
            ArrayList<PendingIntent> went = new ArrayList<>();
            for (int i = 0; i < parts.size(); i++) {
                went.add(PendingIntent.getBroadcast(svc, i, new Intent(action).setPackage(svc.getPackageName()),
                        PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_ONE_SHOT));
            }
            told = new BroadcastReceiver() {
                @Override
                public void onReceive(Context c, Intent i) {
                    synchronized (count) {
                        count[getResultCode() == android.app.Activity.RESULT_OK ? 0 : 1]++;
                    }
                    all.countDown();
                }
            };
            IntentFilter f = new IntentFilter(action);
            Handler main = new Handler(Looper.getMainLooper());
            if (Build.VERSION.SDK_INT >= 33) svc.registerReceiver(told, f, null, main, Context.RECEIVER_NOT_EXPORTED);
            else svc.registerReceiver(told, f, null, main);
            sms.sendMultipartTextMessage(number, null, parts, went, null);
            all.await(SENT_MS, TimeUnit.MILLISECONDS);
            synchronized (count) {
                return DirectRules.parts(parts.size(), count[0], count[1]);
            }
        } catch (SecurityException | IllegalArgumentException e) { // refused before anything went
            return DirectRules.Went.FAILED;
        } catch (RuntimeException e) {
            return DirectRules.Went.UNSURE;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return DirectRules.Went.UNSURE;
        } finally {
            if (told != null) try {
                svc.unregisterReceiver(told);
            } catch (RuntimeException ignored) { // (it was never registered)
            }
        }
    }
}
