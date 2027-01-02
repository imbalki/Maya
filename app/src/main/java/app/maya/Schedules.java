package app.maya;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Scheduled tasks: a chat's "Schedule" (Chat options) sends its saved message into the chat at a time of day, on the
 * days picked, as if the user typed it: same agent, same chat options, the same approval cards. An exact alarm when
 * Android allows Maya one, otherwise an inexact one (a few minutes late at most, usually); set again at boot, after
 * an update and when the clock or time zone changes.
 *
 * At its time the task starts, also with the phone locked: the background browser and Linux tools work without the
 * screen, and a partial wake lock lets the run finish with the screen off. Only when the agent needs the screen while
 * the phone is locked does the run wait (see awaitUnlock): a notification asks the user to unlock (with "Wake the
 * phone for this task" the screen comes on too, see WakeActivity), and after an hour without that the run stops. A chat that's still working, an agent that isn't signed in, or Maya's service being
 * off skips the task, with a notification; another chat at work, a pause or no internet make it wait, for an hour at
 * most. Main thread, except awaitUnlock (a phone tool's thread).
 *
 * A schedule can also start on events instead of, or as well as, times (see Events): the charger, Wi-Fi, a Bluetooth
 * device, the first unlock of the day. Those runs take the same way, within a daily cap and 10 minutes apart.
 *
 * The agent can schedule messages to itself too (schedule_message, see agentTool): "check the price again tomorrow at
 * 9". Each is sent once, into its own chat, and runs like a scheduled task; the chat lists them above its composer,
 * where the user can cancel them.
 */
public final class Schedules extends BroadcastReceiver {
    /** A message the agent scheduled for itself in a chat: sent once, at its time. */
    static final class Later {
        final String id;
        final long at;
        final String text;
        /** A plain reminder: at its time the user gets it as a notification, and the agent doesn't run. */
        boolean remind;
        /** The run may end without a notification when there's no news (see ChatHub, QUIET). */
        boolean quiet;

        Later(String id, long at, String text) {
            this.id = id;
            this.at = at;
            this.text = text;
        }

        JSONObject toJson() {
            try {
                return new JSONObject().put("id", id).put("at", at).put("text", text).put("remind", remind).put("quiet", quiet);
            } catch (Exception e) {
                return new JSONObject();
            }
        }

        static Later of(JSONObject o) {
            if (o == null || o.optString("id").isEmpty() || o.optLong("at") <= 0 || o.optString("text").trim().isEmpty()) return null;
            Later l = new Later(o.optString("id"), o.optLong("at"), o.optString("text"));
            l.remind = o.optBoolean("remind");
            l.quiet = o.optBoolean("quiet");
            return l;
        }
    }

    /** A chat's schedule: when, and what to send. */
    static final class Plan {
        /** Days of the week as bits (1 << (Calendar.DAY_OF_WEEK - 1)), Sunday first. */
        static final int EVERY_DAY = 0x7F, WEEKDAYS = 0x3E;
        /** The times of day it runs, as minutes after midnight (the phone's time), earliest first; at least one. */
        int[] minutes = {9 * 60};
        int days = EVERY_DAY;
        /** The message, sent as the user's own. */
        String text = "";
        /**
         * Wake the phone for this task: when the run needs the screen while the phone sleeps, the screen comes on, and
         * a lock screen without a PIN, pattern or fingerprint goes (see WakeActivity). Off unless the user turns it on.
         */
        boolean wake;
        /** Only tell the user when there's news: the agent can end a run without a notification (see ChatHub, QUIET). */
        boolean quiet;
        /** Paused on the Scheduled page: kept, but doesn't run. */
        boolean paused;
        /** It runs at its times (minutes, days); off for a schedule that only starts on events. */
        boolean timed = true;
        /** The events that start it too (Events.ALL), in no order. */
        final java.util.Set<String> events = new java.util.LinkedHashSet<>();
        /** Wi-Fi connected: only this network's name ("" any); Bluetooth: only this device's address ("" any), its name. */
        String wifi = "", bt = "", btName = "";
        /** Runs from events a day at most. */
        int cap = Events.CAP_DEFAULT;

        Plan copy() {
            Plan p = new Plan();
            p.minutes = minutes.clone();
            p.days = days;
            p.text = text;
            p.wake = wake;
            p.quiet = quiet;
            p.paused = paused;
            p.timed = timed;
            p.events.addAll(events);
            p.wifi = wifi;
            p.bt = bt;
            p.btName = btName;
            p.cap = cap;
            return p;
        }

        JSONObject toJson() {
            try {
                // "minute" (the first time) is what versions before several times read
                return new JSONObject().put("minute", minutes[0]).put("minutes", new org.json.JSONArray(minutes))
                        .put("days", days).put("text", text).put("wake", wake).put("quiet", quiet).put("paused", paused)
                        .put("timed", timed).put("events", new org.json.JSONArray(events)).put("wifi", wifi).put("bt", bt)
                        .put("bt_name", btName).put("cap", cap);
            } catch (Exception e) {
                return new JSONObject();
            }
        }

        static Plan of(JSONObject o) {
            if (o == null || o.optString("text").trim().isEmpty()) return null;
            Plan p = new Plan();
            p.timed = o.optBoolean("timed", true);
            org.json.JSONArray ev = o.optJSONArray("events");
            for (int i = 0; ev != null && i < ev.length(); i++) {
                if (java.util.Arrays.asList(Events.ALL).contains(ev.optString(i))) p.events.add(ev.optString(i));
            }
            if (p.timed && (o.optInt("days") & EVERY_DAY) == 0 || !p.timed && p.events.isEmpty()) return null;
            p.wifi = o.optString("wifi");
            p.bt = o.optString("bt");
            p.btName = o.optString("bt_name", p.bt);
            p.cap = Math.max(Events.CAP_MIN, Math.min(Events.CAP_MAX, o.optInt("cap", Events.CAP_DEFAULT)));
            org.json.JSONArray ms = o.optJSONArray("minutes");
            int[] in = new int[ms == null || ms.length() == 0 ? 1 : ms.length()];
            if (ms == null || ms.length() == 0) in[0] = o.optInt("minute");
            else for (int i = 0; i < in.length; i++) in[i] = ms.optInt(i);
            p.minutes = tidy(in);
            p.days = o.optInt("days") & EVERY_DAY;
            if (p.days == 0) p.days = EVERY_DAY; // (an events-only schedule: what its times would be if switched on)
            p.text = o.optString("text");
            p.wake = o.optBoolean("wake");
            p.quiet = o.optBoolean("quiet");
            p.paused = o.optBoolean("paused");
            return p;
        }

        /** Times in range, earliest first, each once. */
        static int[] tidy(int[] in) {
            java.util.TreeSet<Integer> t = new java.util.TreeSet<>();
            for (int m : in) t.add(Math.max(0, Math.min(24 * 60 - 1, m)));
            int[] out = new int[t.size()];
            int i = 0;
            for (int m : t) out[i++] = m;
            return out;
        }

        boolean on(int dayOfWeek) {
            return (days & (1 << (dayOfWeek - 1))) != 0;
        }

        /** The first time after this moment (wall clock), or 0 with no days picked or no times at all. */
        long next(long after) {
            if (!timed) return 0;
            Calendar c = Calendar.getInstance();
            c.setTimeInMillis(after);
            for (int i = 0; i < 8; i++) {
                if (on(c.get(Calendar.DAY_OF_WEEK))) {
                    for (int minute : minutes) { // earliest first
                        c.set(Calendar.HOUR_OF_DAY, minute / 60); // each day again: a clock change can move it
                        c.set(Calendar.MINUTE, minute % 60);
                        c.set(Calendar.SECOND, 0);
                        c.set(Calendar.MILLISECOND, 0);
                        if (c.getTimeInMillis() > after) return c.getTimeInMillis();
                    }
                }
                c.add(Calendar.DAY_OF_YEAR, 1);
            }
            return 0;
        }

        /** The times of day in the user's format ("14:00", "9:00 AM, 2:00 PM"). */
        String time(Context c) {
            StringBuilder b = new StringBuilder();
            for (int minute : minutes) b.append(b.length() > 0 ? ", " : "").append(time(c, minute));
            return b.toString();
        }

        static String time(Context c, int minute) {
            Calendar t = Calendar.getInstance();
            t.set(Calendar.HOUR_OF_DAY, minute / 60);
            t.set(Calendar.MINUTE, minute % 60);
            return android.text.format.DateFormat.getTimeFormat(c).format(t.getTime());
        }

        /** Its times, then its events: "Every day at 14:00 · Charger connected". */
        String summary(Context c) {
            if (events.isEmpty()) return times(c);
            String ev = Events.summary(c, this);
            return timed ? times(c) + " · " + ev : ev;
        }

        /** "Every day at 14:00", "Weekdays at 14:00", "Mon, Thu at 14:00". */
        String times(Context c) {
            if (days == EVERY_DAY) return c.getString(R.string.schedule_summary_daily, time(c));
            if (days == WEEKDAYS) return c.getString(R.string.schedule_summary_weekdays, time(c));
            String[] names = new java.text.DateFormatSymbols(Ui.locale(c)).getShortWeekdays();
            StringBuilder b = new StringBuilder();
            for (int d : week()) if (on(d)) b.append(b.length() > 0 ? ", " : "").append(names[d]);
            return c.getString(R.string.schedule_summary_days, b.toString(), time(c));
        }

        /** For the agent: "every day at 14:00", "when the charger is connected", in English like its instructions. */
        String english() {
            StringBuilder w = new StringBuilder();
            for (String k : Events.ALL) {
                if (events.contains(k)) w.append(w.length() == 0 ? "when " : " or when ").append(Events.english(this, k));
            }
            if (!timed) return w.toString();
            return w.length() == 0 ? englishTimes() : englishTimes() + ", and " + w;
        }

        private String englishTimes() {
            StringBuilder t = new StringBuilder(" at ");
            for (int i = 0; i < minutes.length; i++) {
                t.append(i == 0 ? "" : i == minutes.length - 1 ? " and " : ", ")
                        .append(String.format(java.util.Locale.ROOT, "%02d:%02d", minutes[i] / 60, minutes[i] % 60));
            }
            String at = t.toString();
            if (days == EVERY_DAY) return "every day" + at;
            if (days == WEEKDAYS) return "on weekdays" + at;
            String[] names = new java.text.DateFormatSymbols(java.util.Locale.ENGLISH).getShortWeekdays();
            StringBuilder b = new StringBuilder("on ");
            for (int d = Calendar.SUNDAY; d <= Calendar.SATURDAY; d++) if (on(d)) b.append(b.length() > 3 ? ", " : "").append(names[d]);
            return b + at;
        }
    }

    /** The days of the week in the order of the user's calendar (Calendar.DAY_OF_WEEK values). */
    static int[] week() {
        int first = Calendar.getInstance().getFirstDayOfWeek();
        int[] out = new int[7];
        for (int i = 0; i < 7; i++) out[i] = (first - 1 + i) % 7 + 1;
        return out;
    }

    static final String ACTION_FIRE = "app.maya.SCHEDULE";
    private static final String CHANNEL = "schedules", TAG = "schedule";
    /** How long a task waits for Maya to be free, or a run for the user to unlock, before giving up. */
    private static final long WAIT_MS = 3600_000L, LOOK_MS = 30_000L, UNLOCK_WAIT_MS = 45_000L;
    private static final Handler main = new Handler(Looper.getMainLooper());
    /** Tasks whose time came while Maya was busy: chat id → when they're given up (elapsedRealtime). Main thread. */
    private static final Map<String, Long> waiting = new LinkedHashMap<>();
    /** Of those, the ones an event started: chat id → the event, for the agent ("the charger is connected"). */
    private static final Map<String, String> because = new java.util.HashMap<>();
    /** Chats in a scheduled task's run (the phone tools look them up from their own threads). */
    private static final Set<String> running = ConcurrentHashMap.newKeySet();
    /** Runs waiting for the user to unlock, by chat id: until when (elapsedRealtime). */
    private static final Map<String, Long> needScreen = new ConcurrentHashMap<>();
    private static PowerManager.WakeLock wake;
    private static Context app;
    private static boolean pumping;

    @Override
    public void onReceive(Context c, Intent i) {
        if (!ACTION_FIRE.equals(i.getAction())) return;
        if (i.getBooleanExtra("auto", false)) ChatHub.get(c.getApplicationContext()).autoWake(i.getStringExtra("id"));
        else if (i.hasExtra("later")) fireLater(c.getApplicationContext(), i.getStringExtra("id"), i.getStringExtra("later"));
        else fire(c.getApplicationContext(), i.getStringExtra("id"), i.getLongExtra("at", 0));
    }

    /** Boot, an update of Maya, a clock or time zone change, exact alarms allowed: every chat's alarm is set again. */
    public static final class Boot extends BroadcastReceiver {
        @Override
        public void onReceive(Context c, Intent i) {
            sync(c.getApplicationContext());
        }
    }

    // ---------------------------------------------------------------- alarms

    /** Sets every scheduled chat's next alarm (main thread). */
    static void sync(Context c) {
        for (Sessions.Session s : new ArrayList<>(ChatHub.get(c).sessions.all)) {
            if (s.schedule != null) set(c, s);
            for (Later l : s.later) setLater(c, s, l); // one whose time passed while the phone was off comes at once
            if (s.autoWaitAt > 0) Auto.arm(c, s); // a chat set to Auto that waits for a free agent
        }
    }

    /** Sets the chat's next alarm, or cancels it when the chat has no schedule. */
    static void set(Context c, Sessions.Session s) {
        set(c, s, System.currentTimeMillis());
    }

    private static void set(Context c, Sessions.Session s, long after) {
        long at = s.schedule == null || s.schedule.paused ? 0 : s.schedule.next(after);
        if (at == 0 && s.schedule != null && !s.schedule.paused) {
            // no time of its own (a plan of events only): no alarm, but a run an event started still waits its turn
            c.getSystemService(AlarmManager.class).cancel(alarm(c, s.id, 0));
            return;
        }
        if (at == 0) {
            cancel(c, s.id);
            return;
        }
        setAlarm(c, at, alarm(c, s.id, at));
    }

    static void setAlarm(Context c, long at, PendingIntent pi) {
        AlarmManager am = c.getSystemService(AlarmManager.class);
        if (exact(c)) {
            try {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
                return;
            } catch (SecurityException ignored) { // taken back meanwhile: the inexact one below
            }
        }
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
    }

    /** The chat's alarm goes (its schedule was removed, or the chat deleted), and whatever of it waited. */
    static void cancel(Context c, String id) {
        c.getSystemService(AlarmManager.class).cancel(alarm(c, id, 0));
        waiting.remove(id);
        because.remove(id);
        clearNotice(c, id);
    }

    /** A chat goes: its schedule's alarm, and those of the messages its agent scheduled. */
    static void cancelAll(Context c, Sessions.Session s) {
        cancel(c, s.id);
        for (Later l : s.later) cancelLater(c, s, l);
        Auto.cancel(c, s.id);
    }

    private static void setLater(Context c, Sessions.Session s, Later l) {
        setAlarm(c, l.at, laterAlarm(c, s.id, l.id));
    }

    private static void cancelLater(Context c, Sessions.Session s, Later l) {
        c.getSystemService(AlarmManager.class).cancel(laterAlarm(c, s.id, l.id));
        waiting.remove(s.id + "/" + l.id);
    }

    private static PendingIntent laterAlarm(Context c, String chat, String later) {
        Intent i = new Intent(c, Schedules.class).setAction(ACTION_FIRE).setData(Uri.parse("maya-later:" + chat + "/" + later))
                .putExtra("id", chat).putExtra("later", later);
        return PendingIntent.getBroadcast(c, 0, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    /** The user cancels one of the agent's scheduled messages (main thread). */
    static void cancelLater(Context c, Sessions.Session s, String id) {
        for (Later l : new ArrayList<>(s.later)) {
            if (!l.id.equals(id)) continue;
            cancelLater(c, s, l);
            s.later.remove(l);
            ChatHub.get(c).sessions.save(s);
            ChatHub.get(c).changed();
        }
    }

    /** Cancels one scheduled message or reminder in any chat by id (main thread). */
    static boolean cancelLaterById(Context c, String chat, String id) {
        if (chat == null || id == null) return false;
        ChatHub hub = ChatHub.get(c);
        if (hub == null) return false;
        Sessions.Session s = hub.sessions.find(chat);
        if (s == null) return false;
        Later l = laterInChat(s, id);
        if (l == null) return false;
        cancelLater(c, s, l);
        takeLater(s, id);
        hub.sessions.save(s);
        hub.changed();
        return true;
    }

    /** Removes only the reminder/message with this exact id from a chat's list; never touches its schedule. */
    static Later takeLater(Sessions.Session chat, String id) {
        if (chat == null || id == null || id.trim().isEmpty()) return null;
        String want = id.trim();
        for (int i = 0; i < chat.later.size(); i++) {
            Later l = chat.later.get(i);
            if (l != null && want.equals(l.id)) return chat.later.remove(i);
        }
        return null;
    }

    /** One reminder/message of a chat by exact id, or null (pure helper for the opened reminder screen). */
    static Later laterInChat(Sessions.Session chat, String id) {
        if (chat == null || id == null || id.trim().isEmpty()) return null;
        String want = id.trim();
        for (Later l : chat.later) if (l != null && want.equals(l.id)) return l;
        return null;
    }

    /** The reminder/message opened from Activity on its chat page, or null when it is no longer planned. */
    static Later laterById(Context c, String chatId, String id) {
        if (c == null || chatId == null || chatId.isEmpty()) return null;
        ChatHub hub = ChatHub.get(c);
        Sessions.Session chat = hub == null ? null : hub.sessions.find(chatId);
        return laterInChat(chat, id);
    }

    /** One scheduled message or reminder, with the chat it sits in. */
    static final class Scheduled {
        final Sessions.Session chat;
        final Later later;

        Scheduled(Sessions.Session chat, Later later) {
            this.chat = chat;
            this.later = later;
        }
    }

    /** Every message and reminder scheduled with schedule_message, in every chat. */
    static List<Scheduled> allLater(List<Sessions.Session> chats) {
        List<Scheduled> out = new ArrayList<>();
        if (chats == null) return out;
        for (Sessions.Session s : chats) {
            if (s == null) continue;
            for (Later l : s.later) if (l != null) out.add(new Scheduled(s, l));
        }
        return out;
    }

    /** Finds one scheduled message or reminder by exact id in any chat. */
    static Scheduled findLater(List<Sessions.Session> chats, String id) {
        if (id == null || id.trim().isEmpty()) return null;
        String want = id.trim();
        for (Scheduled s : allLater(chats)) if (want.equals(s.later.id)) return s;
        return null;
    }

    private static final java.util.regex.Pattern CANCEL_WORD = java.util.regex.Pattern.compile("(?iu)\\b(?:cancel|delete|remove)\\b");
    private static final java.util.regex.Pattern CANCEL_TARGET = java.util.regex.Pattern.compile(
            "(?iu)\\b(?:reminders?|scheduled|messages?|notes?|alerts?|it|this|that|these|those|them|one|ones)\\b");

    /** True only when the user's own typed or spoken request asks to cancel, delete or remove a reminder. */
    static boolean explicitCancelRequest(String userRequest) {
        if (userRequest == null || userRequest.trim().isEmpty()) return false;
        return CANCEL_WORD.matcher(userRequest).find() && CANCEL_TARGET.matcher(userRequest).find();
    }

    /** Scheduled jobs, notification-rule runs and helper chats may only list or cancel their own chat's reminders. */
    static boolean restrictedReminderRun(Sessions.Session session, boolean ruleRun) {
        if (session == null) return true;
        return ruleRun || session.scheduledRun || session.oneTimeCheck || !session.parent.isEmpty();
    }

    static List<Sessions.Session> visibleChats(List<Sessions.Session> all, Sessions.Session current, boolean restricted) {
        if (restricted) return current == null ? Collections.<Sessions.Session>emptyList() : Collections.singletonList(current);
        return all == null ? Collections.<Sessions.Session>emptyList() : all;
    }

    /** list_scheduled: all chats for a user chat, only this chat for a scheduled/helper/rule run. */
    static String listFor(Sessions.Session current, List<Sessions.Session> all, boolean restricted) {
        if (restricted) {
            if (current == null || current.later.isEmpty()) return "No scheduled messages or reminders in this chat.";
            StringBuilder b = new StringBuilder("Scheduled in this chat:");
            for (Later l : current.later) {
                b.append("\n").append(l.id).append(": ").append(english(l.at)).append(": ")
                        .append(l.remind ? "[reminder] " : "[message] ").append(l.text);
            }
            return b.toString();
        }
        return listAll(all);
    }

    /** list_scheduled across every chat. */
    static String listAll(List<Sessions.Session> chats) {
        List<Scheduled> all = allLater(chats);
        if (all.isEmpty()) return "No scheduled messages or reminders in any chat.";
        StringBuilder b = new StringBuilder("Scheduled in all chats:");
        for (Scheduled s : all) {
            b.append("\n").append(s.later.id).append(": ").append(s.chat.label()).append(": ")
                    .append(english(s.later.at)).append(": ")
                    .append(s.later.remind ? "[reminder] " : "[message] ").append(s.later.text);
        }
        return b.toString();
    }

    /** All reminders/messages matching an id, or (if no id matches) words from the reminder or its chat. */
    static List<Scheduled> matches(List<Sessions.Session> chats, String query) {
        List<Scheduled> out = new ArrayList<>();
        String q = query == null ? "" : query.trim();
        if (q.isEmpty()) return out;
        List<Scheduled> all = allLater(chats);
        for (Scheduled s : all) if (q.equals(s.later.id)) out.add(s);
        if (!out.isEmpty()) return out;
        String low = q.toLowerCase(java.util.Locale.ROOT);
        String[] words = low.split("[^a-z0-9]+");
        Set<String> wanted = new LinkedHashSet<>();
        for (String w : words) {
            if (w.length() < 2) continue;
            if ("reminder".equals(w) || "reminders".equals(w) || "the".equals(w) || "my".equals(w)
                    || "a".equals(w) || "an".equals(w) || "of".equals(w) || "for".equals(w) || "at".equals(w)
                    || "to".equals(w) || "cancel".equals(w) || "delete".equals(w) || "remove".equals(w)
                    || "please".equals(w) || "scheduled".equals(w) || "message".equals(w)) continue;
            wanted.add(w);
        }
        if (wanted.isEmpty()) return out;
        for (Scheduled s : all) {
            String hay = (s.later.text + " " + s.chat.label()).toLowerCase(java.util.Locale.ROOT);
            boolean allWords = true;
            for (String w : wanted) if (!hay.contains(w)) { allWords = false; break; }
            if (allWords) out.add(s);
        }
        return out;
    }

    static String noMatchReply(String query) {
        return "No scheduled message or reminder matches \"" + (query == null ? "" : query.trim())
                + "\" in the chats you may check. Nothing was cancelled. Say you couldn't find it and ask the user "
                + "which reminder they mean; do not touch Clock or Calendar.";
    }

    static String candidatesReply(List<Scheduled> candidates, String query) {
        StringBuilder b = new StringBuilder("More than one scheduled message or reminder matches \"")
                .append(query == null ? "" : query.trim()).append("\". Nothing was cancelled. Ask the user which one "
                        + "they mean, then call cancel_scheduled with its id:");
        for (Scheduled s : candidates) {
            b.append("\n").append(s.later.id).append(": ").append(s.chat.label()).append(": ")
                    .append(english(s.later.at)).append(": ")
                    .append(s.later.remind ? "[reminder] " : "[message] ").append(s.later.text);
        }
        return b.toString();
    }

    /** Marker Tools sees when the user's own request did not ask for cancellation: show an approval card first. */
    static final String CONFIRM_PREFIX = "MAYA_CONFIRM_CANCEL\u0000";

    static String confirmPayload(Scheduled s) {
        return CONFIRM_PREFIX + s.chat.id + "\u0000" + s.later.id + "\u0000" + cancelCardSummary(s);
    }

    static String cancelCardSummary(Scheduled s) {
        return "Cancel this " + (s.later.remind ? "reminder" : "scheduled message") + "?\n"
                + s.chat.label() + "\n" + english(s.later.at) + "\n" + s.later.text;
    }

    /** What the agent is told after a requested cancel, naming exactly what was cancelled. */
    static String cancelledLine(Scheduled s) {
        return "Cancelled " + s.later.id + " (" + (s.later.remind ? "reminder" : "scheduled message")
                + ") in chat \"" + s.chat.label() + "\" at " + english(s.later.at) + ": " + s.later.text
                + ". Tell the user this was cancelled. Clock and Calendar were not touched.";
    }

    static final String CROSS_CHAT_REFUSAL = "Scheduled jobs, notification rules and helper chats may only list or "
            + "cancel reminders in their own chat. Nothing was cancelled.";

    private static PendingIntent alarm(Context c, String id, long at) {
        // one alarm per chat: told apart by its data, which the extras don't do
        Intent i = new Intent(c, Schedules.class).setAction(ACTION_FIRE).setData(Uri.parse("maya-schedule:" + id))
                .putExtra("id", id).putExtra("at", at);
        return PendingIntent.getBroadcast(c, 0, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    /** May Maya set exact alarms? (Android 12+ asks the user; without, the alarm may come a few minutes late.) */
    static boolean exact(Context c) {
        return android.os.Build.VERSION.SDK_INT < 31 || c.getSystemService(AlarmManager.class).canScheduleExactAlarms();
    }

    /** A moment as the user reads it: weekday and time ("Tue 14:00"). */
    static String when(Context c, long at) {
        return android.text.format.DateUtils.formatDateTime(c, at, android.text.format.DateUtils.FORMAT_SHOW_WEEKDAY
                | android.text.format.DateUtils.FORMAT_ABBREV_WEEKDAY | android.text.format.DateUtils.FORMAT_SHOW_TIME);
    }

    // ------------------------------------------------------------------- runs

    /** A chat's time came: its next alarm is set at once, then the task starts, or waits until Maya is free. */
    private static void fire(Context c, String id, long at) {
        Sessions.Session s = ChatHub.get(c).sessions.find(id);
        if (s == null || s.schedule == null) { // deleted meanwhile
            c.getSystemService(AlarmManager.class).cancel(alarm(c, String.valueOf(id), 0));
            return;
        }
        set(c, s, Math.max(System.currentTimeMillis(), at)); // never this same time again
        // an earlier time of this chat may still wait (several times a day): one run does for both, and it gets
        // this time's full hour before it is given up
        waiting.put(id, SystemClock.elapsedRealtime() + WAIT_MS);
        listen(c);
        pump();
    }

    /** The Scheduled page's Run now: the chat's task starts as at its time (or waits, as it would then). */
    static void runNow(Context c, Sessions.Session s) {
        if (s.schedule == null || waiting.containsKey(s.id)) return;
        app = c.getApplicationContext();
        waiting.put(s.id, SystemClock.elapsedRealtime() + WAIT_MS);
        listen(c);
        pump();
    }

    /**
     * An event this chat's schedule waits for happened (see Events; main thread): its run starts, or waits as a
     * scheduled one does. Not past the chat's cap for today, nor within 10 minutes of the last event that came for it.
     */
    static boolean fireEvent(Context c, Sessions.Session s, String english) {
        if (s.schedule == null || s.schedule.paused || waiting.containsKey(s.id)) return false;
        if (!Events.allowed(c, s)) return false;
        Events.tried(c, s.id);
        because.put(s.id, english);
        waiting.put(s.id, SystemClock.elapsedRealtime() + WAIT_MS);
        listen(c);
        pump();
        return true; // (taken: it runs, or waits its turn)
    }

    /** Pause or resume a chat's schedule. */
    static void setPaused(Context c, Sessions.Session s, boolean paused) {
        if (s.schedule == null) return;
        s.schedule.paused = paused;
        ChatHub.get(c).sessions.save(s);
        set(c, s);
        ChatHub.get(c).changed();
    }

    /** A message the agent scheduled came due: it starts, or waits as a task does (keyed "chat/message"). */
    private static void fireLater(Context c, String chat, String id) {
        Sessions.Session s = ChatHub.get(c).sessions.find(chat);
        Later l = s == null ? null : later(s, id);
        if (l == null) return; // cancelled or deleted meanwhile
        if (l.remind) { // a plain reminder: the user gets it, the agent doesn't run
            ChatHub hub = ChatHub.get(c);
            s.later.remove(l);
            hub.sessions.save(s);
            hub.note(s, Bubble.Kind.STEP, c.getString(R.string.schedule_reminder_line, l.text));
            notice(c, s, c.getString(R.string.schedule_reminder_title), l.text);
            return;
        }
        waiting.put(chat + "/" + id, SystemClock.elapsedRealtime() + WAIT_MS);
        listen(c);
        pump();
    }

    private static Later later(Sessions.Session s, String id) {
        for (Later l : s.later) if (l.id.equals(id)) return l;
        return null;
    }

    private static final Runnable look = Schedules::pump;

    /** Starts what waits, skips what can't run, gives up on what waited too long. */
    private static void pump() {
        if (pumping || app == null) return;
        pumping = true;
        try {
            ChatHub hub = ChatHub.get(app);
            long now = SystemClock.elapsedRealtime();
            for (String key : new ArrayList<>(waiting.keySet())) {
                Long until = waiting.get(key);
                int slash = key.indexOf('/');
                Sessions.Session s = hub.sessions.find(slash < 0 ? key : key.substring(0, slash));
                Later l = s == null || slash < 0 ? null : later(s, key.substring(slash + 1));
                if (until == null || s == null || (slash < 0 ? s.schedule == null : l == null)) {
                    waiting.remove(key);
                    because.remove(key);
                    continue;
                }
                MayaService svc = MayaService.get();
                String skip = svc == null ? app.getString(R.string.rules_log_no_service) // its server is how the agent works
                        : !SetupState.signedIn(app, s.backend) ? app.getString(R.string.rules_log_not_signed_in, s.brainName())
                        : s.running && l == null ? app.getString(R.string.schedule_skip_running) : null;
                if (skip == null && busy(hub, svc)) { // the agent's own message waits for its chat to finish, too
                    if (now < until) continue;
                    skip = app.getString(R.string.schedule_skip_busy);
                }
                waiting.remove(key);
                String event = because.remove(key);
                if (l != null) {
                    s.later.remove(l); // sent once, whatever happens now
                    hub.sessions.save(s);
                    hub.changed();
                }
                if (skip != null) notice(app, s, app.getString(R.string.schedule_skipped_title, s.label()), skip);
                else start(s, l, event);
            }
            main.removeCallbacks(look);
            if (!waiting.isEmpty()) main.postDelayed(look, LOOK_MS);
        } finally {
            pumping = false;
        }
    }

    /**
     * Another chat at work (they'd share the screen), a pause, Stop's minute, a card waiting for the user or no
     * internet: the task waits, as notification rules' runs do.
     */
    static boolean busy(ChatHub hub, MayaService svc) {
        Bubble b = svc.bubble();
        return hub.runningCount() > 0 || Team.aboutToCarryOn(hub) || svc.paused() || (b != null && b.confirming())
                || svc.controlRevoked() != null || !online();
    }

    /** event: what started it, when an event did (for the agent: "the charger is connected"), else null. */
    private static void start(Sessions.Session s, Later l, String event) {
        String text = l != null ? l.text : s.schedule.text;
        boolean locked = Triggers.locked(app);
        StringBuilder prompt = new StringBuilder(l != null
                ? "[MAYA_SCHEDULED] Earlier in this chat you scheduled the message below for " + english(l.at)
                + " (schedule_message), and Maya sent it now: the user may not be watching. Do what it says; approval "
                + "cards still wait for them.\n"
                : event != null ? "[MAYA_SCHEDULED] The user set this chat to send the message below when " + event
                + ", and that just happened, so Maya sent it now on its own: they may not be watching. Do it as if they "
                + "had just typed it; approval cards still wait for them.\n"
                : "[MAYA_SCHEDULED] The user set this chat to send the message below " + s.schedule.english()
                + ", and Maya sent it now on its own: they may not be watching. Do it as if they had just typed it; "
                + "approval cards still wait for them.\n");
        if (locked && Background.on(app, s.id)) {
            // this chat works on a screen of its own: the lock doesn't stop its phone tools (issue #35: told
            // otherwise, the agent gave up without trying)
            prompt.append("The phone is locked right now, but this chat works in the background, on a screen of its ")
                    .append("own: the phone tools work there as usual. Only an approval or a question waits for the user.\n");
        } else if (locked) {
            prompt.append("The phone is locked right now. The background browser and Linux tools work as usual; a ")
                    .append("phone tool that needs the screen asks the user to unlock and waits for them, so use the ")
                    .append("screen only when the task needs it.\n");
        }
        boolean quiet = l != null ? l.quiet : s.schedule.quiet;
        if (quiet) {
            prompt.append("Only tell the user when there's news: if this run finds nothing they need to hear about ")
                    .append("(nothing new or changed, nothing they must do), put one short line saying what you found ")
                    .append("before the line ").append(ChatHub.QUIET).append(" on its own (for example: Checked the ")
                    .append("price; no change yet.\n").append(ChatHub.QUIET).append("). Maya shows that line in the chat. ")
                    .append("Leave ").append(ChatHub.QUIET).append(" out whenever there's news, a problem, or something ")
                    .append("for them to do. Never schedule another check by yourself: only if the user says yes to ")
                    .append("checking again. A one-time check still notifies and offers \"Shall I check again?\".\n");
        }
        prompt.append('\n').append(text);
        s.oneTimeCheck = l != null;
        String err = ChatHub.get(app).sendScheduled(s, text, prompt.toString());
        if (err != null) {
            s.oneTimeCheck = false;
            notice(app, s, app.getString(R.string.schedule_skipped_title, s.label()), err);
            return;
        }
        s.quietRun = quiet;
        if (event != null) Events.ran(app, s.id); // counts toward the chat's cap for today
        clearNotice(app, s.id);
        running.add(s.id);
        holdWake();
    }

    /** Is there a network to reach the agent's model? */
    static boolean online() {
        try {
            ConnectivityManager cm = app.getSystemService(ConnectivityManager.class);
            NetworkCapabilities nc = cm.getNetworkCapabilities(cm.getActiveNetwork());
            return nc != null && nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
        } catch (Exception e) {
            return true;
        }
    }

    /** Runs that ended let the wake lock go, and maybe a waiting task start. */
    private static final ChatHub.Listener hubListener = new ChatHub.Listener() {
        @Override
        public void onChatsChanged() {
            if (!running.isEmpty()) {
                ChatHub hub = ChatHub.get(app);
                for (String id : new ArrayList<>(running)) {
                    Sessions.Session s = hub.sessions.find(id);
                    // (or its leader's turn is over and its team isn't done: the run goes on, see Team.carryOn)
                    if (s != null && (s.carryScheduled || (s.running && s.scheduledRun))) continue;
                    // (a check for the send it waits on: its wake lock is held until that has really ended)
                    if (s != null && hub.checking(s)) continue;
                    running.remove(id);
                    if (needScreen.remove(id) != null) clearNotice(app, id);
                    if (s != null) { // (its check failed, or its send was refused: it never began. Failed, never done)
                        String why = hub.takeGateFailure(id, FreeModels.SendGate.SenderKind.SCHEDULED);
                        if (why != null) notice(app, s, app.getString(R.string.schedule_skipped_title, s.label()), why);
                    }
                }
                if (running.isEmpty()) {
                    releaseWake();
                    WakeActivity.close();
                }
            }
            if (!waiting.isEmpty()) pump();
        }

        @Override
        public void onMessage(Sessions.Session ses, Sessions.Msg msg) {
        }
    };

    private static void listen(Context c) {
        if (app != null) return;
        app = c.getApplicationContext();
        ChatHub.get(app).addListener(hubListener);
    }

    /** The service started (after boot, an update, or being switched on): alarms are set again (main thread). */
    static void serviceStarted(Context c) {
        listen(c);
        sync(c);
    }

    // --------------------------------------------------- the screen while locked

    /**
     * A phone tool that needs the screen was called while the phone is locked (a phone tool's thread). In a scheduled
     * task's run, the user is asked to unlock with a notification and the tool waits a little for that: null once
     * they have (the tool goes on), otherwise what the agent is told. Null too outside such runs, where the tools say
     * the phone is locked as before.
     */
    static String awaitUnlock(Context c, String chat, String tool) throws InterruptedException {
        if (chat == null || !running.contains(chat) || !Triggers.locked(c)) return null;
        long now = SystemClock.elapsedRealtime();
        Long until = needScreen.get(chat);
        if (until == null) {
            needScreen.put(chat, until = now + WAIT_MS);
            final long end = System.currentTimeMillis() + WAIT_MS;
            main.post(() -> {
                Sessions.Session s = ChatHub.get(c).sessions.find(chat);
                if (s != null && needScreen.containsKey(chat)) {
                    if (s.schedule != null && s.schedule.wake) wakeScreen(c);
                    notice(c, s, c.getString(R.string.schedule_screen_title),
                            c.getString(R.string.schedule_screen_text, s.label(), android.text.format.DateFormat.getTimeFormat(c)
                                    .format(new java.util.Date(end))));
                }
            });
        }
        long stop = Math.min(until, now + UNLOCK_WAIT_MS);
        while (Triggers.locked(c) && SystemClock.elapsedRealtime() < stop) {
            Thread.sleep(1000);
            main.post(() -> ChatHub.get(c).onToolActivity()); // waiting for the user isn't the agent hanging
        }
        if (!Triggers.locked(c)) {
            needScreen.remove(chat);
            main.post(() -> {
                clearNotice(c, chat);
                WakeActivity.close(); // still over the screen the agent is about to use
            });
            return null;
        }
        if (SystemClock.elapsedRealtime() < until) {
            return "LOCKED: this is a scheduled task and the phone is locked, so the screen can't be used. Maya asked "
                    + "the user to unlock it. Nothing was done. Call " + tool + " again to keep waiting for them, or "
                    + "finish what you can without the screen.";
        }
        main.post(() -> { // an hour without the user: the run stops, and says so once
            Sessions.Session s = ChatHub.get(c).sessions.find(chat);
            if (s == null || !needScreen.containsKey(chat)) return;
            needScreen.remove(chat);
            s.scheduledRun = false; // this notification instead of the usual one at the end
            ChatHub.get(c).stop(s);
            notice(c, s, c.getString(R.string.schedule_stopped_title, s.label()), c.getString(R.string.schedule_skip_screen));
        });
        return "STOPPED: the phone stayed locked for an hour, so this scheduled task is stopped. Don't call any more tools.";
    }

    // ---------------------------------------------------------- notifications

    /** One notification per chat, opening it: waiting for the screen, skipped or stopped. */
    private static void notice(Context c, Sessions.Session s, String title, String text) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, c.getString(R.string.schedule_channel),
                NotificationManager.IMPORTANCE_DEFAULT));
        PendingIntent open = PendingIntent.getActivity(c, s.id.hashCode(), ChatActivity.openIntent(c, s.id),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification n = new Notification.Builder(c, CHANNEL)
                .setSmallIcon(R.drawable.ic_launcher_monochrome)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setContentIntent(open)
                .setAutoCancel(true)
                .build();
        try {
            nm.notify(TAG, s.id.hashCode(), n);
        } catch (SecurityException ignored) { // notifications off
        }
    }

    private static void clearNotice(Context c, String id) {
        c.getSystemService(NotificationManager.class).cancel(TAG, id.hashCode());
    }

    // ------------------------------------------------ the agent's own messages

    private static final int MAX_LATER = 10;
    private static final long MAX_AHEAD_MS = 30 * 24 * 3600_000L;

    /**
     * schedule_message, list_scheduled and cancel_scheduled, from a phone tool's thread: what the agent is told. The
     * chat's list changes on the main thread.
     */
    static String agentTool(Context c, String chat, String name, JSONObject a) throws Exception {
        if (chat == null) return "Only in Maya's own chats.";
        if (Triggers.ruleRun(chat)) return "Not available in a notification rule's run.";
        java.util.concurrent.FutureTask<String> t = new java.util.concurrent.FutureTask<>(() -> {
            ChatHub hub = ChatHub.get(c);
            Sessions.Session s = hub.sessions.find(chat);
            if (s == null) return "This chat is gone.";
            listen(c);
            boolean restricted = restrictedReminderRun(s, Triggers.ruleRun(chat));
            switch (name) {
                case "schedule_message": return scheduleMessage(c, s, a);
                case "cancel_scheduled": {
                    String query = a.optString("id").trim();
                    if (query.isEmpty()) return "Give the id or a few words from the reminder to cancel. Nothing was cancelled.";
                    List<Scheduled> found = matches(visibleChats(hub.sessions.all, s, restricted), query);
                    if (found.isEmpty()) return noMatchReply(query);
                    if (found.size() > 1) return candidatesReply(found, query);
                    Scheduled target = found.get(0);
                    if (!explicitCancelRequest(hub.ownRequest(s))) return confirmPayload(target);
                    if (cancelLaterById(c, target.chat.id, target.later.id)) return cancelledLine(target);
                    return noMatchReply(query);
                }
                default: return listFor(s, hub.sessions.all, restricted);
            }
        });
        main.post(t);
        return t.get();
    }

    /** Cancels one reminder after the user approved the cancel card (Tools only; never a model-supplied flag). */
    static String confirmedCancel(Context c, String requesterChat, String targetChat, String targetId) throws Exception {
        if (requesterChat == null || targetChat == null || targetId == null) return "Nothing was cancelled.";
        java.util.concurrent.FutureTask<String> t = new java.util.concurrent.FutureTask<>(() -> {
            ChatHub hub = ChatHub.get(c);
            Sessions.Session requester = hub.sessions.find(requesterChat);
            if (requester == null) return "This chat is gone.";
            if (restrictedReminderRun(requester, Triggers.ruleRun(requesterChat)) && !requesterChat.equals(targetChat))
                return CROSS_CHAT_REFUSAL;
            Sessions.Session target = hub.sessions.find(targetChat);
            if (target == null) return noMatchReply(targetId);
            Later later = null;
            for (Later l : target.later) if (l != null && l.id.equals(targetId)) { later = l; break; }
            if (later == null) return noMatchReply(targetId);
            String line = cancelledLine(new Scheduled(target, later));
            return cancelLaterById(c, targetChat, targetId) ? line : noMatchReply(targetId);
        });
        main.post(t);
        return t.get();
    }

    private static String scheduleMessage(Context c, Sessions.Session s, JSONObject a) {
        android.content.SharedPreferences prefs = c.getSharedPreferences("reminder_place", Context.MODE_PRIVATE);
        String preference = a.optString("reminder_preference").trim().toLowerCase(java.util.Locale.ROOT);
        if (!preference.isEmpty()) {
            if ("get".equals(preference)) return "Reminder default: " + prefs.getString("place", "maya")
                    + (prefs.getBoolean("offered", false)
                    ? ". The offer was already made; do not offer Clock or Calendar again unless the user asks."
                    : ". No offer made yet.");
            if (!"maya".equals(preference) && !"clock".equals(preference) && !"calendar".equals(preference))
                return "Unknown reminder place. Use maya, clock, calendar, or get.";
            if (!prefs.edit().putString("place", preference).putBoolean("offered", true).commit())
                return "Could not save the reminder preference.";
            return "Reminder default saved: " + preference + ".";
        }
        String text = a.optString("message").trim();
        if (text.isEmpty()) return "Give the message to send.";
        long now = System.currentTimeMillis(), at;
        String when = a.optString("at").trim();
        if (a.has("in_minutes")) {
            at = now + Math.max(1, a.optLong("in_minutes")) * 60_000L;
        } else if (!when.isEmpty()) {
            at = parse(when, now);
            if (at <= 0) return "Couldn't read at=\"" + when + "\": use \"2026-10-28 09:00\" or \"09:00\" (the phone's time).";
        } else {
            return "Give in_minutes or at.";
        }
        if (at <= now) return "That time has passed: it's " + english(now) + " now.";
        String place = ReminderPlace.route(a.optBoolean("remind"), prefs.getString("place", "maya"),
                a.optBoolean("reminder_use_maya"));
        if (!"maya".equals(place)) return "Not scheduled in Maya. The saved reminder place is " + place
                + "; use " + ("clock".equals(place) ? "set_alarm" : "add_calendar_event")
                + " for " + english(at) + ". If it fails, call schedule_message again with reminder_use_maya=true and say it was saved in Maya.";
        if (at - now > MAX_AHEAD_MS) return "At most 30 days ahead.";
        if (s.later.size() >= MAX_LATER) return "This chat has " + MAX_LATER + " scheduled messages already. " + list(s);
        Later l = new Later(java.util.UUID.randomUUID().toString().substring(0, 6), at, text);
        l.remind = a.optBoolean("remind");
        l.quiet = a.optBoolean("quiet");
        int i = 0;
        while (i < s.later.size() && s.later.get(i).at <= at) i++;
        s.later.add(i, l);
        ChatHub.get(c).sessions.save(s);
        setLater(c, s, l);
        ChatHub.get(c).changed();
        boolean offer = ReminderPlace.shouldOffer(l.remind, prefs.getBoolean("offered", false));
        if (offer) prefs.edit().putBoolean("offered", true).commit();
        return "Scheduled " + l.id + " for " + english(at) + (l.remind ? ". Saved in Maya. "
                + (offer ? "In the same answer offer once to also save it in Clock or Calendar; do not wait to save this one. "
                : "Do not offer Clock or Calendar or ask about the reminder place again: the one-time offer was already made. Keep saving reminders in Maya unless the user asks to change the place. ")
                + "It's a reminder: Maya shows it to the user "
                + "then as a notification, without running you." : ". Maya sends it into this chat then, as a new message "
                + "to you, also with the phone locked; the user sees it above the chat and can cancel it.")
                + (exact(c) ? "" : " Android allows Maya no exact alarms, so it may come a few minutes late.");
    }

    private static String list(Sessions.Session s) {
        if (s.later.isEmpty()) return "No scheduled messages in this chat.";
        StringBuilder b = new StringBuilder("Scheduled in this chat:");
        for (Later l : s.later) b.append("\n").append(l.id).append(": ").append(english(l.at)).append(": ").append(l.text);
        return b.toString();
    }

    /** "2026-10-28 09:00", "2026-10-28T09:00" or "09:00" (the next one), the phone's time; 0 if unreadable. */
    private static long parse(String s, long now) {
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("(?:(\\d{4})-(\\d{1,2})-(\\d{1,2})[ T])?(\\d{1,2}):(\\d{2})(?::\\d{2})?").matcher(s);
        if (!m.matches()) return 0;
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(now);
        c.setLenient(false);
        try {
            if (m.group(1) != null) c.set(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)) - 1, Integer.parseInt(m.group(3)));
            c.set(Calendar.HOUR_OF_DAY, Integer.parseInt(m.group(4)));
            c.set(Calendar.MINUTE, Integer.parseInt(m.group(5)));
            c.set(Calendar.SECOND, 0);
            c.set(Calendar.MILLISECOND, 0);
            if (m.group(1) == null && c.getTimeInMillis() <= now) c.add(Calendar.DAY_OF_YEAR, 1);
            return c.getTimeInMillis();
        } catch (Exception e) {
            return 0;
        }
    }

    /** For the agent: "Tue 2026-10-28 09:00", the phone's time. */
    static String english(long at) {
        return new java.text.SimpleDateFormat("EEE yyyy-MM-dd HH:mm", java.util.Locale.ENGLISH).format(new java.util.Date(at));
    }

    // ---------------------------------------------------------------- helpers

    /**
     * Turns the screen on for a run that needs it (WakeActivity). Maya's accessibility service lets it start an
     * activity from the background; it never unlocks a PIN, pattern or fingerprint itself.
     */
    private static void wakeScreen(Context c) {
        try {
            c.startActivity(new Intent(c, WakeActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_ACTIVITY_NO_ANIMATION | Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS));
        } catch (Exception ignored) { // the notification still asks the user to unlock
        }
    }

    /**
     * A scheduled run goes on in a turn its team's leader began by itself (see Team.carryOn): running still, as after
     * the task was sent, so it waits for an unlock where it needs the screen and holds the phone awake.
     */
    static void carriedOn(Context c, Sessions.Session s) {
        running.add(s.id);
        holdWake();
    }

    /** The run keeps working with the screen off; an hour's wait for the user fits in, with time to finish. */
    private static void holdWake() {
        if (wake == null) {
            wake = app.getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "maya:schedule");
            wake.setReferenceCounted(false);
        }
        wake.acquire(WAIT_MS + 30 * 60_000L);
    }

    private static void releaseWake() {
        if (wake != null && wake.isHeld()) wake.release();
    }

    /** The chat's first message of the user's, to offer as the schedule's message (or ""). */
    static String firstMessage(Sessions.Session s) {
        List<Sessions.Msg> ms = s.messages;
        for (Sessions.Msg m : ms) if (m.kind == Bubble.Kind.USER && !m.text.trim().isEmpty()) return m.text.trim();
        return "";
    }
}
