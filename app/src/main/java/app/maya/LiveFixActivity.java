package app.maya;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.widget.Toast;

/**
 * Says plainly what live voice is missing (the microphone, a speech recogniser, a voice, a language), with the button
 * that fixes it. Once it's there, the conversation asked for starts in its chat. An activity of its own because the
 * bubble can't ask for the microphone.
 */
public final class LiveFixActivity extends Activity {
    private static final String NEED = "need", CHAT = "chat";
    /** Google's speech app: the recogniser and the voices on most phones, free. */
    private static final String SPEECH_APP = "com.google.android.tts";
    private AlertDialog dialog;
    private boolean left;

    /** Shows what live voice lacks in this chat. False: nothing, it can start. */
    static boolean open(Context c, Sessions.Session s) {
        String need = LiveTalk.missing(c);
        if (need == null) return false;
        show(c, need, s == null ? null : s.id);
        return true;
    }

    /** chat: where live voice starts once it's fixed, or null. */
    static void show(Context c, String need, String chat) {
        Intent i = new Intent(c, LiveFixActivity.class).putExtra(NEED, need).putExtra(CHAT, chat);
        if (!(c instanceof Activity)) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            c.startActivity(i);
        } catch (Exception e) { // (not allowed from the background: the reason alone)
            Toast.makeText(c, text(c, need), Toast.LENGTH_LONG).show();
        }
    }

    static String text(Context c, String need) {
        switch (need) {
            case LiveTalk.MICROPHONE: return c.getString(R.string.maya_live_needs_mic);
            case LiveTalk.RECOGNISER: return c.getString(R.string.maya_live_needs_recogniser);
            case LiveTalk.VOICE: return c.getString(R.string.maya_live_needs_voice);
            default: return c.getString(R.string.maya_live_needs_language, Voice.languageName(Prefs.voiceLang(c)));
        }
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        ask(getIntent().getStringExtra(NEED));
    }

    private void ask(final String need) {
        if (need == null) {
            finish();
            return;
        }
        if (dialog != null) {
            dialog.setOnDismissListener(null);
            dialog.dismiss();
        }
        boolean mic = LiveTalk.MICROPHONE.equals(need);
        boolean settings = mic && TapToTalk.micPermission(this) == TapToTalk.MicPermission.DENIED_FOREVER;
        int button = settings ? R.string.maya_live_fix_app_settings : mic ? R.string.maya_live_fix_mic
                : LiveTalk.LANGUAGE.equals(need) ? R.string.maya_live_fix_language : R.string.maya_live_fix_speech_app;
        MayaLook.Style look = MayaLook.style(this);
        dialog = MayaDialog.builder(this, look).setTitle(R.string.live_option).setMessage(text(this, need))
                .setPositiveButton(button, null)
                .setNegativeButton(R.string.maya_live_not_now, null)
                .create();
        dialog.setOnDismissListener(d -> finish());
        dialog.show();
        MayaDialog.apply(dialog, look);
        // (set after show: the dialog stays until it's fixed)
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            if (mic && !settings) {
                TapToTalk.requestMicPermission(this, 1);
                return;
            }
            left = true;
            if (mic) TapToTalk.openAppSettings(this);
            else if (LiveTalk.LANGUAGE.equals(need)) TapToTalk.openLanguageSettings(this);
            else getSpeechApp();
        });
    }

    private void getSpeechApp() {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=" + SPEECH_APP)));
        } catch (Exception e) { // no app store
            TapToTalk.openLanguageSettings(this);
        }
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] res) {
        super.onRequestPermissionsResult(code, perms, res);
        if (res.length > 0) again(); // (none: the question was interrupted)
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!left) return;
        left = false;
        if (LiveTalk.LANGUAGE.equals(getIntent().getStringExtra(NEED))) finish(); // (can't be checked: tried at the next Live)
        else again();
    }

    /** Fixed: live voice starts. Something still missing: that is asked for. */
    private void again() {
        String need = LiveTalk.missing(this);
        if (need != null) {
            ask(need);
            return;
        }
        String id = getIntent().getStringExtra(CHAT);
        Sessions.Session s = id == null ? null : ChatHub.get(this).sessions.find(id);
        if (s != null) { // (from its chat's own screen: this one goes)
            String err = CodexLive.openAndStart(this, s);
            if (err != null) Toast.makeText(this, err, Toast.LENGTH_LONG).show();
        }
        finish();
    }

    @Override
    protected void onDestroy() {
        if (dialog != null) {
            dialog.setOnDismissListener(null);
            dialog.dismiss();
        }
        super.onDestroy();
    }
}
