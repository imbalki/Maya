package app.maya;

import android.content.ClipData;
import android.content.ContentUris;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.provider.MediaStore;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

/**
 * GA-1 (phone test r35, "attach an image from the Gallery to a mail and send it"): a phone tool, attach_picture, that
 * opens a new email with a picture that is already in the phone's gallery attached: the newest photo, the newest
 * screenshot, one by its file name, or the newest of a day. Android's own share to the mail app (ACTION_SEND with
 * EXTRA_STREAM), so no file picker is driven by taps. The agent then checks the mail and taps Send, which gets the
 * contact's card like any mail (SendRules).
 *
 * The choice of picture is pure (JVM tests); the gallery is read from MediaStore, newest first, never Maya's own saved
 * pictures (Pictures/Maya).
 */
final class GalleryAttach {
    // the choice of picture: GalleryPick (pure, JVM-tested)
    static final String NAME = "attach_picture";
    static final String GMAIL = "com.google.android.gm";

    private GalleryAttach() {
    }

    // ------------------------------------------------------------------ the tool

    static void list(JSONArray t) throws org.json.JSONException {
        t.put(Tools.tool(NAME, "Open a new email with a picture from the phone's gallery attached (Android's share to "
                        + "the mail app, Gmail by default): the newest photo, the newest screenshot, a picture by its file "
                        + "name, or the newest of a day. To, subject and words are filled in when given. Nothing is sent: "
                        + "check the new mail with read_screen, then tap Send (Maya asks the user on its card). Use this "
                        + "instead of tapping through Gmail's attach menu.",
                Tools.props().put("which", Tools.enumProp("latest_photo", "latest_screenshot", "named", "day"))
                        .put("name", Tools.strProp("For named: the picture's file name, e.g. IMG_20261223_101500.jpg, "
                                + "or a picture this chat kept (Maya_….jpg)"))
                        .put("path", Tools.strProp("Optional: the path screenshot keep returned, in this chat's files"))
                        .put("day", Tools.strProp("For day: today, yesterday or YYYY-MM-DD"))
                        .put("screenshot", Tools.boolProp("For day: only screenshots count"))
                        .put("to", Tools.strProp("Optional: the email address it goes to"))
                        .put("subject", Tools.strProp("Optional: the subject"))
                        .put("body", Tools.strProp("Optional: the email's words"))
                        .put("app", Tools.strProp("Optional: the mail app's package (default Gmail)")),
                "which"));
    }

    /**
     * A picture this chat kept itself (screenshot keep), asked for by its returned name or path. Null when it is
     * another chat's, a latest-picture search, or the file is not there.
     */
    static File keptPicture(File filesDir, String chat, String name, String path) {
        if (filesDir == null) return null;
        String asked = path != null && !path.trim().isEmpty() ? path.trim()
                : name != null ? name.trim() : "";
        if (!Tools.keepBelongsToChat(chat, asked)) return null;
        File f = new File(filesDir, Tools.keepAskedName(asked));
        return f.isFile() ? f : null;
    }

    /** Runs attach_picture: the answer for the agent. */
    static String run(MayaService svc, JSONObject a) throws Exception {
        String chat = McpServer.CALLER_CHAT.get();
        File kept = null;
        try {
            if (chat != null) kept = keptPicture(FilePlaces.attachments(svc, chat), chat, a.optString("name"),
                    a.optString("path"));
        } catch (Exception e) {
            kept = null;
        }
        if (kept != null) return sendKept(svc, a, kept);
        String perm = android.os.Build.VERSION.SDK_INT >= 33 ? "android.permission.READ_MEDIA_IMAGES"
                : android.Manifest.permission.READ_EXTERNAL_STORAGE;
        if (svc.checkSelfPermission(perm) != PackageManager.PERMISSION_GRANTED) {
            PhoneToolActivity.run(svc, PhoneToolActivity.PHOTOS_PERMISSION, null, 120);
            if (svc.checkSelfPermission(perm) != PackageManager.PERMISSION_GRANTED) {
                return "Maya isn't allowed to see the phone's photos. Ask the user to allow Photos for Maya (Android "
                        + "Settings > Apps > Maya > Permissions), then try again. Nothing was opened.";
            }
        }
        List<GalleryPick.Image> images = gallery(svc, 400);
        if (images == null) return "The phone's gallery couldn't be read. Nothing was opened.";
        String which = a.optString("which", "latest_photo");
        GalleryPick.Image pick = GalleryPick.choose(images, which, a.optString("name"), a.optString("day"), a.optBoolean("screenshot"),
                System.currentTimeMillis(), ZoneId.systemDefault());
        if (pick == null) {
            GalleryPick.Image newest = GalleryPick.choose(images, "latest_photo", null, null, false, System.currentTimeMillis(), ZoneId.systemDefault());
            return "No picture in the gallery fits (" + which + (a.optString("name").isEmpty() ? "" : " " + a.optString("name"))
                    + (a.optString("day").isEmpty() ? "" : " " + a.optString("day")) + "). "
                    + (newest == null ? "The gallery has no pictures. " : "The newest one is " + newest.name + ", added "
                    + GalleryPick.whenSaid(newest, System.currentTimeMillis(), ZoneId.systemDefault()) + ". ")
                    + "Don't guess: use ask to ask the user which picture to attach. Nothing was opened.";
        }
        String app = a.optString("app", GMAIL).trim();
        if (app.isEmpty()) app = GMAIL;
        Uri u = Uri.parse(pick.uri);
        Intent send = new Intent(Intent.ACTION_SEND).setType(pick.mime.isEmpty() ? "image/*" : pick.mime)
                .putExtra(Intent.EXTRA_STREAM, u)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
        send.setClipData(ClipData.newRawUri(pick.name, u));
        String to = a.optString("to").trim();
        if (!to.isEmpty()) send.putExtra(Intent.EXTRA_EMAIL, new String[]{to});
        if (!a.optString("subject").isEmpty()) send.putExtra(Intent.EXTRA_SUBJECT, a.optString("subject"));
        if (!a.optString("body").isEmpty()) send.putExtra(Intent.EXTRA_TEXT, a.optString("body"));
        boolean installed;
        try {
            svc.getPackageManager().getPackageInfo(app, 0);
            installed = true;
        } catch (PackageManager.NameNotFoundException e) {
            installed = false;
        }
        if (!installed) return "The mail app " + app + " isn't installed. Nothing was opened.";
        send.setPackage(app);
        final Intent go = send;
        final Exception[] failed = new Exception[1];
        final java.util.concurrent.CountDownLatch started = new java.util.concurrent.CountDownLatch(1);
        HandBack.act();
        svc.runOnMain(() -> {
            try {
                if (HandBack.taken()) throw new IllegalStateException("the user took control of the phone");
                svc.startActivity(go);
            } catch (Exception e) {
                failed[0] = e;
            } finally {
                started.countDown();
            }
        });
        started.await(3, java.util.concurrent.TimeUnit.SECONDS);
        if (failed[0] != null) return "The mail app didn't open: " + failed[0].getMessage() + ". Nothing was sent.";
        Thread.sleep(2000);
        return "A new email is open in the mail app with the picture " + pick.name + " attached (added "
                + GalleryPick.whenSaid(pick, System.currentTimeMillis(), ZoneId.systemDefault()) + (GalleryPick.isScreenshot(pick) ? ", a screenshot" : "")
                + "). Call read_screen: check To, the subject, the words and the attachment, fill in what's missing, then "
                + "tap Send. Nothing has been sent yet.";
    }

    /** Attach a picture this chat kept (the path screenshot keep returned). */
    private static String sendKept(MayaService svc, JSONObject a, File kept) throws Exception {
        String chat = McpServer.CALLER_CHAT.get();
        File out = FilesProvider.shareFile(svc, chat, kept.getName());
        if (out == null) return "Could not attach that picture. Nothing was opened.";
        try (FileInputStream in = new FileInputStream(kept);
             java.io.FileOutputStream os = new java.io.FileOutputStream(out)) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
        }
        Uri u = FilesProvider.shareUri(chat, out.getName());
        if (u == null) return "Could not attach that picture. Nothing was opened.";
        String app = a.optString("app", GMAIL).trim();
        if (app.isEmpty()) app = GMAIL;
        if (OtpCopy.isCodePicture(chat, kept.getName()) || OtpCopy.isCodePicture(chat, a.optString("path"))) {
            OtpCopy.notePendingCodePicture(chat, app, kept.getName());
        }
        Intent send = new Intent(Intent.ACTION_SEND).setType("image/jpeg")
                .putExtra(Intent.EXTRA_STREAM, u)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
        send.setClipData(ClipData.newRawUri(out.getName(), u));
        String to = a.optString("to").trim();
        if (!to.isEmpty()) send.putExtra(Intent.EXTRA_EMAIL, new String[]{to});
        if (!a.optString("subject").isEmpty()) send.putExtra(Intent.EXTRA_SUBJECT, a.optString("subject"));
        if (!a.optString("body").isEmpty()) send.putExtra(Intent.EXTRA_TEXT, a.optString("body"));
        try {
            svc.getPackageManager().getPackageInfo(app, 0);
        } catch (PackageManager.NameNotFoundException e) {
            return "The mail app " + app + " isn't installed. Nothing was opened.";
        }
        send.setPackage(app);
        final Intent go = send;
        final Exception[] failed = new Exception[1];
        final java.util.concurrent.CountDownLatch started = new java.util.concurrent.CountDownLatch(1);
        HandBack.act();
        svc.runOnMain(() -> {
            try {
                if (HandBack.taken()) throw new IllegalStateException("the user took control of the phone");
                svc.startActivity(go);
            } catch (Exception e) {
                failed[0] = e;
            } finally {
                started.countDown();
            }
        });
        started.await(3, java.util.concurrent.TimeUnit.SECONDS);
        if (failed[0] != null) return "The mail app didn't open: " + failed[0].getMessage() + ". Nothing was sent.";
        Thread.sleep(2000);
        return "A new email is open in the mail app with the picture " + kept.getName()
                + " attached (this chat kept it). Call read_screen: check To, the subject, the words and the attachment, "
                + "fill in what's missing, then tap Send. Nothing has been sent yet.";
    }

    /** The newest images in the gallery (MediaStore, newest first), or null when it can't be read. */
    private static List<GalleryPick.Image> gallery(MayaService svc, int limit) {
        Uri base = MediaStore.Images.Media.EXTERNAL_CONTENT_URI;
        String[] cols = {MediaStore.Images.Media._ID, MediaStore.Images.Media.DISPLAY_NAME,
                MediaStore.Images.Media.BUCKET_DISPLAY_NAME, MediaStore.Images.Media.RELATIVE_PATH,
                MediaStore.Images.Media.DATE_ADDED, MediaStore.Images.Media.MIME_TYPE, MediaStore.Images.Media.SIZE};
        List<GalleryPick.Image> out = new ArrayList<>();
        try (Cursor cur = svc.getContentResolver().query(base, cols, null, null, MediaStore.Images.Media.DATE_ADDED + " DESC")) {
            if (cur == null) return null;
            while (cur.moveToNext() && out.size() < limit) {
                long id = cur.getLong(0);
                out.add(new GalleryPick.Image(id, cur.getString(1), cur.getString(2), cur.getString(3), cur.getLong(4), cur.getString(5),
                        ContentUris.withAppendedId(base, id).toString(), cur.isNull(6) ? 1 : cur.getLong(6)));
            }
        } catch (Exception e) {
            return null;
        }
        return out;
    }
}
