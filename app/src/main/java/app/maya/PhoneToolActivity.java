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
            CALENDAR_PERMISSION = "calendar", PHOTOS_PERMISSION = "photos",
            CONTACTS_PERMISSION = "contacts", SMS_PERMISSION = "sms", CALL_PERMISSION = "call";
    private static final int REQ = 7;

    private static CompletableFuture<Object> pending;
    private boolean done;
    /** The permission of a contact's text or call that this asks for: Maya never presses such a question itself. */
    private String contactsJob;
    private boolean leftForDialog;
    /** Android's permission question is up for this one: touches on it aren't the user taking the phone (AutoPause). */
    private boolean asking;

    private void answered() {
        if (asking) AutoPause.permissionAnswered();
        asking = false;
    }

    private static String contactPermission(String job) {
        return CONTACTS_PERMISSION.equals(job) ? android.Manifest.permission.READ_CONTACTS
                : SMS_PERMISSION.equals(job) ? android.Manifest.permission.SEND_SMS
                : CALL_PERMISSION.equals(job) ? android.Manifest.permission.CALL_PHONE : null;
    }

    /** Opens the screen for this job and waits for its result (null when it didn't come in time). One at a time. */
    static synchronized Object run(Context c, String job, String arg, int timeoutSeconds) throws InterruptedException {
        CompletableFuture<Object> f = new CompletableFuture<>();
        pending = f;
        Intent intent = new Intent(c, PhoneToolActivity.class).putExtra("job", job).putExtra("arg", arg)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION);
        try {
            if (contactPermission(job) != null) {
                return ContactNames.runContactsWait(() -> c.startActivity(intent), f, timeoutSeconds, TimeUnit.SECONDS);
            }
            c.startActivity(intent);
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
        answered();
        if (contactsJob != null) ContactNames.contactsDialogEnded();
        CompletableFuture<Object> f = pending;
        if (f != null) f.complete(result);
        finish();
        overridePendingTransition(0, 0);
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        String job = getIntent().getStringExtra("job");
        contactsJob = contactPermission(job);
        if (contactsJob != null) ContactNames.contactsDialogCreated();
        asking = !CLIPBOARD.equals(job) && !PHOTO.equals(job);
        if (asking) AutoPause.permissionAsked();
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
            // with "Only this time" Android stops Maya's service a minute after the user leaves it, mid-task (issue #170)
            if (checkSelfPermission(android.Manifest.permission.ACCESS_COARSE_LOCATION) != android.content.pm.PackageManager.PERMISSION_GRANTED)
                android.widget.Toast.makeText(this, R.string.voice_mic_while_using, android.widget.Toast.LENGTH_LONG).show();
            requestPermissions(new String[]{android.Manifest.permission.ACCESS_FINE_LOCATION,
                    android.Manifest.permission.ACCESS_COARSE_LOCATION}, REQ);
        } else if (CALENDAR_PERMISSION.equals(job)) {
            requestPermissions(new String[]{android.Manifest.permission.READ_CALENDAR}, REQ);
        } else if (PHOTOS_PERMISSION.equals(job)) { // Maya: attach_picture reads the gallery
            requestPermissions(new String[]{android.os.Build.VERSION.SDK_INT >= 33 ? "android.permission.READ_MEDIA_IMAGES"
                    : android.Manifest.permission.READ_EXTERNAL_STORAGE}, REQ);
        } else if (CONTACTS_PERMISSION.equals(job)) {
            if (checkSelfPermission(android.Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED)
                android.widget.Toast.makeText(this, R.string.maya_contacts_while_using, android.widget.Toast.LENGTH_LONG).show();
            requestPermissions(new String[]{android.Manifest.permission.READ_CONTACTS}, REQ);
        } else if (contactsJob != null) {
            requestPermissions(new String[]{contactsJob}, REQ);
        } else if (!CLIPBOARD.equals(job)) {
            finish(null);
        }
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
    protected void onPause() {
        super.onPause();
        if (contactsJob != null && !done) leftForDialog = true;
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (ContactNames.contactsDialogDismissedOnResume(contactsJob != null, leftForDialog, done)) {
            boolean granted = checkSelfPermission(contactsJob)
                    == PackageManager.PERMISSION_GRANTED;
            finish(granted);
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        answered();
        if (contactsJob != null) ContactNames.contactsDialogEnded();
        if (!done && isFinishing()) {
            CompletableFuture<Object> f = pending;
            if (f != null) f.complete(null);
        }
    }
}
