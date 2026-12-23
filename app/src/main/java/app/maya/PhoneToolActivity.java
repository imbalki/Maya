package app.maya;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.provider.MediaStore;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * A see-through screen for the phone tools that need Maya in front: reading the clipboard (Android allows only the
 * app in front), taking a photo with the camera, and asking for the location permission. It does its one thing,
 * hands the result to the waiting tool and closes.
 */
public class PhoneToolActivity extends Activity {
    static final String CLIPBOARD = "clipboard", PHOTO = "photo", LOCATION_PERMISSION = "location",
            CALENDAR_PERMISSION = "calendar", CONTACTS_PERMISSION = "contacts",
            // AP-1, phone test 12: calls and SMS straight from Maya after the user's OK (explained first)
            CALL_PERMISSION = "call", SMS_PERMISSION = "sms",
            // AP-1, dual-SIM: see the phone's SIMs, when no default SIM is set for calls or texts
            SIMS_PERMISSION = "sims",
            // r35: the gallery's pictures, for a mail that attaches one (Android 13+: photos only)
            PHOTOS_PERMISSION = "photos";
    private static final int REQ = 7;

    private static CompletableFuture<Object> pending;
    private boolean done;

    /** Opens the screen for this job and waits for its result (null when it didn't come in time). One at a time. */
    static synchronized Object run(Context c, String job, String arg, int timeoutSeconds) throws InterruptedException {
        CompletableFuture<Object> f = new CompletableFuture<>();
        pending = f;
        c.startActivity(new Intent(c, PhoneToolActivity.class).putExtra("job", job).putExtra("arg", arg)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION));
        try {
            return f.get(timeoutSeconds, TimeUnit.SECONDS);
        } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException e) {
            return null;
        } finally {
            pending = null;
        }
    }

    private void finish(Object result) {
        if (done) return;
        done = true;
        CompletableFuture<Object> f = pending;
        if (f != null) f.complete(result);
        finish();
        overridePendingTransition(0, 0);
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        String job = getIntent().getStringExtra("job");
        if (state != null) return; // recreated: the first one already started its job
        if (PHOTO.equals(job)) {
            FilesProvider.captureFile(this).delete();
            Intent cam = new Intent(MediaStore.ACTION_IMAGE_CAPTURE).putExtra(MediaStore.EXTRA_OUTPUT, FilesProvider.captureUri())
                    .addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            cam.setClipData(ClipData.newRawUri("photo", FilesProvider.captureUri()));
            try {
                startActivityForResult(cam, REQ);
            } catch (Exception e) {
                finish(false);
            }
        } else if (LOCATION_PERMISSION.equals(job)) {
            requestPermissions(new String[]{android.Manifest.permission.ACCESS_FINE_LOCATION,
                    android.Manifest.permission.ACCESS_COARSE_LOCATION}, REQ);
        } else if (CALENDAR_PERMISSION.equals(job)) {
            requestPermissions(new String[]{android.Manifest.permission.READ_CALENDAR}, REQ);
        } else if (CONTACTS_PERMISSION.equals(job)) { // AG-1, phone test 9: the light helper's call or text by name
            requestPermissions(new String[]{android.Manifest.permission.READ_CONTACTS}, REQ);
        } else if (CALL_PERMISSION.equals(job) || SMS_PERMISSION.equals(job)) {
            // AP-1, phone test 11: Android's own question straight away, the first time (no extra dialog of Maya's
            // before it: with the per-call card that made three prompts for one call). Maya's card still comes
            // before every call or text. (With the phone state, to pick the right SIM on a dual-SIM phone.)
            requestPermissions(directPermissions(CALL_PERMISSION.equals(job)), REQ);
        } else if (PHOTOS_PERMISSION.equals(job)) {
            requestPermissions(new String[]{photosPermission()}, REQ);
        } else if (SIMS_PERMISSION.equals(job)) {
            new android.app.AlertDialog.Builder(this)
                    .setTitle("Let Maya see your SIMs?")
                    .setMessage("Your phone has two SIMs and no default one. Maya can then ask you which SIM to use "
                            + "for this call or text.")
                    .setPositiveButton("Continue", (d, w) -> requestPermissions(new String[]{
                            android.Manifest.permission.READ_PHONE_STATE}, REQ))
                    .setNegativeButton("Not now", (d, w) -> finish(false))
                    .setOnCancelListener(d -> finish(false))
                    .show();
        } else if (!CLIPBOARD.equals(job)) {
            finish(null);
        }
    }

    /** r35: the permission that lets Maya read the gallery's pictures on this Android version. */
    static String photosPermission() {
        return android.os.Build.VERSION.SDK_INT >= 33 ? android.Manifest.permission.READ_MEDIA_IMAGES
                : android.Manifest.permission.READ_EXTERNAL_STORAGE;
    }

    /** AP-1: what Android is asked for when Maya may call or text itself (no dialog of Maya's first). */
    static String[] directPermissions(boolean call) {
        // (AP-1, phone test 19b: with sending SMS, reading the sent box, so Maya can check that a text went)
        return call ? new String[]{android.Manifest.permission.CALL_PHONE, android.Manifest.permission.READ_PHONE_STATE}
                : new String[]{android.Manifest.permission.SEND_SMS, android.Manifest.permission.READ_SMS,
                android.Manifest.permission.READ_PHONE_STATE};
    }

    @Override
    public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (!focus || !CLIPBOARD.equals(getIntent().getStringExtra("job"))) return;
        String text = "";
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            ClipData clip = cm.getPrimaryClip();
            if (clip != null && clip.getItemCount() > 0) {
                CharSequence t = clip.getItemAt(0).coerceToText(this);
                if (t != null) text = t.toString();
            }
        } catch (Exception ignored) {
        }
        finish(text);
    }

    @Override
    protected void onActivityResult(int req, int result, Intent data) {
        super.onActivityResult(req, result, data);
        finish(result == RESULT_OK);
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] results) {
        super.onRequestPermissionsResult(req, perms, results);
        boolean any = false;
        for (int r : results) any |= r == PackageManager.PERMISSION_GRANTED;
        finish(any);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (!done && isFinishing()) {
            CompletableFuture<Object> f = pending;
            if (f != null) f.complete(null);
        }
    }
}
