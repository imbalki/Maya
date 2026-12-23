package app.maya;

import android.accessibilityservice.AccessibilityService;
import android.content.Context;
import android.graphics.Bitmap;
import android.view.Display;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONObject;

/**
 * "View steps" for a chat's runs: each phone action an agent took (the chat's step line, its result) with a small
 * screenshot just after it, and the run's time and outcome. Kept in Maya's own storage for the chat's last 3 runs and
 * 7 days at most (phone test 13), deleted with the chat, never for an incognito chat. Screens an app protects come out
 * black. AP-1, phone test 13: keys, tokens, card numbers and phone numbers (all but their last 4 digits) are blacked
 * out of each picture before it is saved (ShotRedact), and a lock, password or PIN screen, or one Maya can't read, is
 * kept as a plain placeholder. These pictures are only shown on the Steps screen: none is ever sent to a model.
 */
final class StepLog {
    /** Steps kept per run (a runaway can't fill the phone), and screenshots: the latest ones (space). */
    private static final int KEEP_RUNS = 3, MAX_SHOTS = 80, SHORT_SIDE = 360;
    /** Screenshots not taken yet: fast steps (do_steps) skip theirs rather than queue up behind the screen. */
    private static final java.util.concurrent.atomic.AtomicInteger pending = new java.util.concurrent.atomic.AtomicInteger();
    /** The folder of each chat's run in progress. */
    private static final Map<String, File> current = new ConcurrentHashMap<>();
    private static final Map<String, Integer> counts = new ConcurrentHashMap<>();
    private static final ExecutorService shots = Executors.newSingleThreadExecutor();

    private StepLog() {
    }

    static File dir(Context c, String chat) {
        return new File(c.getFilesDir(), "steps/" + chat);
    }

    /** A run folder whose pictures were masked (phone test 13); older folders' pictures are deleted. */
    private static final String MASKED = "masked";

    static void runStarted(Context c, Sessions.Session s) {
        current.remove(s.id);
        counts.remove(s.id);
        prune(c);
        if (s.incognito) return;
        File d = new File(dir(c, s.id), String.valueOf(System.currentTimeMillis()));
        if (!d.mkdirs()) return;
        try {
            Linux.write(new File(d, MASKED), String.valueOf(app.maya.lite.ShotMask.MASK_VERSION));
        } catch (Exception ignored) {
        }
        current.put(s.id, d);
        File[] runs = dir(c, s.id).listFiles();
        if (runs != null && runs.length > KEEP_RUNS) {
            java.util.Arrays.sort(runs);
            for (int i = 0; i < runs.length - KEEP_RUNS; i++) Linux.deleteTree(runs[i]);
        }
    }

    static void runEnded(Context c, Sessions.Session s) {
        File d = current.remove(s.id);
        counts.remove(s.id);
        if (d == null) return;
        try {
            Linux.write(new File(d, "run.json"), new JSONObject().put("end", System.currentTimeMillis())
                    .put("outcome", s.outcome == null ? "done" : s.outcome).put("agent", s.brainName())
                    .put("context", s.ctxUsed).toString());
        } catch (Exception ignored) {
        }
    }

    /**
     * The phone actions of the chat's run in progress, in order: {label, first line of its result}. For Auto (issue
     * #32), whose next agent is told what was done and how it went; read before the run is over.
     */
    static java.util.List<String[]> steps(String chat) {
        java.util.List<String[]> out = new java.util.ArrayList<>();
        File d = chat == null ? null : current.get(chat);
        if (d == null) return out;
        try {
            for (String l : new String(java.nio.file.Files.readAllBytes(new File(d, "steps.jsonl").toPath()), StandardCharsets.UTF_8).split("\n")) {
                if (l.trim().isEmpty()) continue;
                JSONObject o = new JSONObject(l);
                out.add(new String[]{o.optString("label"), o.optString("result")});
            }
        } catch (Exception ignored) { // (none yet, or a line cut off)
        }
        return out;
    }

    /**
     * Phone test 13: runs older than ShotMask.KEEP_DAYS go, with their pictures, and pictures saved before they were
     * masked (a run folder without the MASKED mark) are deleted (their steps' words stay).
     */
    static void prune(Context c) {
        try {
            File[] chats = new File(c.getFilesDir(), "steps").listFiles();
            if (chats == null) return;
            long now = System.currentTimeMillis();
            for (File chat : chats) {
                File[] runs = chat.listFiles();
                if (runs == null) continue;
                java.util.List<String> names = new java.util.ArrayList<>();
                for (File r : runs) names.add(r.getName());
                java.util.Set<String> old = new java.util.HashSet<>(app.maya.lite.ShotMask.expiredRuns(names, now));
                for (File r : runs) {
                    if (current.containsValue(r)) continue; // (a run in progress)
                    if (old.contains(r.getName())) {
                        Linux.deleteTree(r);
                        continue;
                    }
                    if (r.isDirectory() && stale(r)) remask(r);
                }
            }
        } catch (Exception ignored) {
        }
    }

    /** AP-1, phone test 14: a run folder saved before this build's masking (no mark, or an older one). */
    static boolean stale(File run) {
        File m = new File(run, MASKED);
        if (!m.exists()) return true;
        try {
            return app.maya.lite.ShotMask.stale(new String(java.nio.file.Files.readAllBytes(m.toPath()), StandardCharsets.UTF_8));
        } catch (Exception e) {
            return true;
        }
    }

    /**
     * AP-1, phone test 14 (pictures from builds before masking were still on the Steps screen): its pictures deleted,
     * its steps' words masked again, and the folder marked with this build's masking version.
     */
    private static void remask(File run) {
        File[] shotsIn = run.listFiles((f, n) -> n.endsWith(".jpg"));
        if (shotsIn != null) for (File f : shotsIn) f.delete();
        File steps = new File(run, "steps.jsonl");
        try {
            if (steps.exists()) {
                StringBuilder b = new StringBuilder();
                for (String l : new String(java.nio.file.Files.readAllBytes(steps.toPath()), StandardCharsets.UTF_8).split("\n")) {
                    if (l.trim().isEmpty()) continue;
                    b.append(app.maya.lite.ShotMask.remaskLine(l)).append('\n');
                }
                Linux.write(steps, b.toString());
            }
        } catch (Exception e) { // (words that can't be masked again aren't kept)
            steps.delete();
        }
        try {
            Linux.write(new File(run, MASKED), String.valueOf(app.maya.lite.ShotMask.MASK_VERSION));
        } catch (Exception ignored) {
        }
    }

    private static final String PREF_MASK = "steps_mask_version";

    /**
     * AP-1, phone test 14: once after an update to a build with newer masking (MayaApp), every chat's older runs are
     * cleaned (prune: pictures deleted, words masked again). Off the main thread.
     */
    static void upgradeOnce(Context c) {
        final android.content.SharedPreferences p = c.getSharedPreferences("maya_steps", Context.MODE_PRIVATE);
        if (p.getInt(PREF_MASK, 0) >= app.maya.lite.ShotMask.MASK_VERSION) return;
        final Context ctx = c.getApplicationContext();
        new Thread(() -> {
            prune(ctx);
            p.edit().putInt(PREF_MASK, app.maya.lite.ShotMask.MASK_VERSION).apply();
        }, "maya-steps-upgrade").start();
    }

    static void deleteChat(Context c, String chat) {
        current.remove(chat);
        Linux.deleteTree(dir(c, chat));
    }

    /** One action of a chat's run, and a screenshot of how the screen looks right after it. */
    static void record(MayaService svc, String chat, String tool, JSONObject args, String result, boolean picture) {
        File d = chat == null ? null : current.get(chat);
        if (d == null) return;
        int n = counts.merge(chat, 1, Integer::sum);
        try {
            String label = ChatHub.describeTool(tool, args, true); // whole: the reply it sent, the command it ran
            // AP-1, phone test 12: no key, token or card number, and phone numbers by their last 4 digits only
            String first = result == null ? "" : app.maya.lite.PhoneMask.forChat(result.trim());
            int nl = first.indexOf('\n');
            if (nl > 0) first = first.substring(0, nl);
            if (first.length() > 400) first = first.substring(0, 399) + "…";
            String line = new JSONObject().put("n", n).put("t", System.currentTimeMillis()).put("tool", tool)
                    .put("label", label == null ? tool : label).put("result", first).toString() + "\n";
            try (FileOutputStream o = new FileOutputStream(new File(d, "steps.jsonl"), true)) {
                o.write(line.getBytes(StandardCharsets.UTF_8));
            }
        } catch (Exception ignored) {
        }
        if (!picture) return;
        File shot = new File(d, n + ".jpg"), old = new File(d, (n - MAX_SHOTS) + ".jpg");
        if (pending.get() >= 2) return; // the screen moves faster than screenshots: this step goes without
        pending.incrementAndGet();
        shots.execute(() -> {
            try {
                shoot(svc, chat, shot);
                if (n > MAX_SHOTS) old.delete(); // a long run (Settings: 200 or no limit) keeps its latest screenshots
            } finally {
                pending.decrementAndGet();
            }
        });
    }

    /**
     * A small JPEG of the screen, a moment after the action (the screen needs it to settle), with its secrets and phone
     * numbers blacked out (phone test 13). The screen's items are read just before and just after the screenshot, so a
     * secret that moves meanwhile is still covered.
     */
    private static void shoot(MayaService svc, String chat, File out) {
        try {
            Thread.sleep(600);
            if (Background.on(svc, chat) && Background.displayOf(chat) != Display.DEFAULT_DISPLAY) {
                // a background chat's steps happen on its own display: the picture comes from there
                int id = Background.displayOf(chat);
                ShotRedact.Reading before = ShotRedact.read(svc, id);
                byte[] jpg = Background.frame(svc, chat, SHORT_SIDE, 60);
                if (jpg == null) return;
                ShotRedact.Reading after = ShotRedact.read(svc, id);
                android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
                o.inMutable = true;
                Bitmap pic = android.graphics.BitmapFactory.decodeByteArray(jpg, 0, jpg.length, o);
                if (pic == null) return;
                int dw = ShotRedact.displayWidth(svc, id);
                keep(pic, before, after, dw > 0 ? (float) pic.getWidth() / dw : -1f, out);
                return;
            }
            ShotRedact.Reading before = ShotRedact.read(svc, Display.DEFAULT_DISPLAY);
            java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
            java.util.concurrent.atomic.AtomicReference<Bitmap> got = new java.util.concurrent.atomic.AtomicReference<>();
            float[] scaleOut = {1f};
            // r36 (memory): a picture that comes after the wait below gave up is let go at once
            final java.util.concurrent.atomic.AtomicBoolean late = new java.util.concurrent.atomic.AtomicBoolean();
            svc.takeScreenshot(Display.DEFAULT_DISPLAY, svc.getMainExecutor(), new AccessibilityService.TakeScreenshotCallback() {
                @Override
                public void onSuccess(AccessibilityService.ScreenshotResult r) {
                    try {
                        Bitmap hw = Bitmap.wrapHardwareBuffer(r.getHardwareBuffer(), r.getColorSpace());
                        r.getHardwareBuffer().close();
                        if (hw != null) {
                            float scale = Math.min(1f, (float) SHORT_SIDE / Math.min(hw.getWidth(), hw.getHeight()));
                            Bitmap full = hw.copy(Bitmap.Config.ARGB_8888, false);
                            hw.recycle();
                            Bitmap small = Bitmap.createScaledBitmap(full,
                                    Math.round(full.getWidth() * scale), Math.round(full.getHeight() * scale), true);
                            scaleOut[0] = (float) small.getWidth() / full.getWidth(); // picture pixels per screen pixel
                            if (small != full) full.recycle(); // (at once, as in Tools.picture: one a step adds up)
                            synchronized (late) {
                                if (late.get()) small.recycle();
                                else got.set(small);
                            }
                        }
                    } catch (Exception ignored) {
                    }
                    done.countDown();
                }

                @Override
                public void onFailure(int code) { // too soon after another screenshot: this step goes without
                    done.countDown();
                }
            });
            done.await(3, java.util.concurrent.TimeUnit.SECONDS);
            Bitmap small;
            synchronized (late) {
                late.set(true);
                small = got.getAndSet(null);
            }
            if (small == null) return;
            ShotRedact.Reading after = ShotRedact.read(svc, Display.DEFAULT_DISPLAY);
            keep(small, before, after, scaleOut[0], out);
        } catch (Throwable ignored) { // (low memory: this step goes without a picture)
        }
    }

    /**
     * Saves [pic] as the step's JPEG: masked (ShotRedact), or a placeholder for a lock screen, a screen Maya couldn't
     * read, or a picture whose scale to the screen isn't known ([scale] not above 0). Recycles what it used.
     */
    private static void keep(Bitmap pic, ShotRedact.Reading a, ShotRedact.Reading b, float scale, File out) throws java.io.IOException {
        Bitmap save;
        if (scale <= 0f || app.maya.lite.ShotMask.placeholder(a.secret || b.secret, a.readable && b.readable)) {
            save = ShotRedact.placeholder(pic.getWidth(), pic.getHeight());
            pic.recycle();
        } else {
            java.util.List<app.maya.lite.ShotMask.Item> items = new java.util.ArrayList<>(a.items);
            items.addAll(b.items);
            save = ShotRedact.redact(pic, items, scale, true);
        }
        try (FileOutputStream o = new FileOutputStream(out)) {
            save.compress(Bitmap.CompressFormat.JPEG, 60, o);
        } finally {
            save.recycle();
        }
    }
}
