package app.maya;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

/**
 * "Share to Maya" from any app: a photo, a file, a link or text. The user picks a new chat or a recent one; the files
 * are copied into Maya's storage at once (the share's read access ends with this screen) and the chat opens with them
 * attached and the text in its message box, to send when they're ready. Nothing is sent on its own. A file too big to
 * attach can go to the chat's Linux tools instead (LinuxFiles).
 */
public final class ShareActivity extends Screen {
    /** Recent chats offered besides new ones. */
    private static final int RECENT = 8;

    private ChatHub hub;
    private boolean going;
    private EditText instruction;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        hub = ChatHub.get(this);
        if (!SetupState.signedIn(this, Prefs.backend(this))) { // not set up yet: the main screen leads the way
            startActivity(new Intent(this, MayaHomeActivity.class));
            finish();
            return;
        }
        MayaLook.Style s = MayaLook.style(this);
        MayaLook.apply(this);
        MayaChatStyle st = MayaChatStyle.from(s);

        // A bottom sheet in Maya's look over the app that shared this; it scrolls in a small window too.
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(s.dark ? 0xCC05070A : 0xCC8B909B);
        root.setFitsSystemWindows(true);
        LinearLayout sheet = MayaLook.column(this, 0);
        sheet.setBackground(st.corners(this, st.card, 28, 28, 0, 0));
        sheet.setClipToOutline(true);
        int padH = MayaLook.dp(this, 20);
        sheet.setPadding(padH, MayaLook.dp(this, 16), padH, MayaLook.dp(this, 20));
        DisplayMetrics dm = getResources().getDisplayMetrics();
        int sheetH = Math.round(dm.heightPixels * 0.88f);
        FrameLayout.LayoutParams sp = new FrameLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, sheetH, Gravity.BOTTOM);
        root.addView(sheet, sp);

        LinearLayout head = MayaLook.row(this, 12);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(MayaLook.heading(this, s, getString(R.string.share_title), 26f),
                new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        ImageButton close = st.iconButton(this, R.drawable.ms_close, getString(R.string.bubble_close), st.text);
        close.setOnClickListener(v -> finish());
        head.addView(close, new LinearLayout.LayoutParams(MayaLook.dp(this, 48), MayaLook.dp(this, 48)));
        sheet.addView(head, match());

        ScrollView sv = new ScrollView(this);
        sv.setOverScrollMode(View.OVER_SCROLL_NEVER);
        LinearLayout c = MayaLook.column(this, 16);
        sv.addView(c, new ScrollView.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        sheet.addView(sv, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        // what was shared, read from the intent: real count and type
        List<Uri> uris = uris(getIntent());
        String sharedText = text(getIntent());
        LinearLayout summary = MayaLook.row(this, 12);
        summary.setGravity(Gravity.CENTER_VERTICAL);
        FrameLayout tile = new FrameLayout(this);
        tile.setBackground(st.rounded(this, st.p.blueBg, 16));
        boolean pictures = !uris.isEmpty();
        for (Uri u : uris) {
            String type = getContentResolver().getType(u);
            if (type == null || !type.startsWith("image/")) pictures = false;
        }
        int iconRes = uris.isEmpty() ? (sharedText.startsWith("http") ? R.drawable.ms_public : R.drawable.ms_description)
                : pictures ? R.drawable.ms_image : R.drawable.ms_description;
        tile.removeAllViews();
        ImageView icon = Ui.icon(this, iconRes, st.p.blue, 32);
        tile.addView(icon, new FrameLayout.LayoutParams(MayaLook.dp(this, 32), MayaLook.dp(this, 32), Gravity.CENTER));
        int tileSize = MayaLook.dp(this, 72);
        summary.addView(tile, new LinearLayout.LayoutParams(tileSize, tileSize));
        LinearLayout sumText = MayaLook.column(this, 0);
        String amount;
        if (uris.isEmpty()) amount = getString(R.string.maya_share_text_only);
        else if (uris.size() == 1) amount = getString(pictures ? R.string.maya_share_picture_one : R.string.maya_share_file_one);
        else amount = getString(pictures ? R.string.maya_share_picture_many : R.string.maya_share_file_many, uris.size());
        sumText.addView(st.title(this, amount, 18f));
        String from = sourceApp();
        if (from != null && !from.isEmpty()) sumText.addView(st.text(this, from, 16f, 400, st.text2));
        else if (uris.isEmpty() && sharedText.length() <= 80 && !sharedText.isEmpty()) {
            TextView preview = st.text(this, sharedText, 16f, 400, st.text2);
            preview.setMaxLines(2);
            preview.setEllipsize(android.text.TextUtils.TruncateAt.END);
            sumText.addView(preview);
        }
        summary.addView(sumText, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        c.addView(summary, match());

        // suggestions fill the box below; nothing is sent until the person picks a chat and sends it
        c.addView(MayaLook.sectionTitle(this, s, getString(R.string.maya_share_what_do)), match());
        c.addView(suggestion(st, R.drawable.ms_chat_bubble, getString(R.string.maya_share_read)), match());
        c.addView(suggestion(st, R.drawable.ms_description, getString(R.string.maya_share_summary)), match());

        instruction = MayaLook.input(this, s, getString(R.string.maya_share_type_hint), "", 3);
        instruction.setSingleLine(true);
        instruction.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        st.caret(instruction);
        if (state != null) instruction.setText(state.getString("instruction", ""));
        CodexLive.watchPersonBox(instruction);
        c.addView(instruction, match());

        // a new chat with any agent that's signed in, the default first
        c.addView(MayaLook.sectionTitle(this, s, getString(R.string.maya_share_new_chat_section)),
                match());
        LinearLayout newCard = MayaLook.card(this, s, 0);
        String def = Prefs.backend(this);
        boolean first = true;
        newCard.addView(choice(st, def, getString(R.string.share_new_chat, Account.of(def).name()), null), match());
        first = false;
        for (Account acc : Account.ALL) {
            if (acc.agent.equals(def) || !SetupState.signedIn(this, acc.agent)) continue;
            if (!first) newCard.addView(MayaLook.divider(this, s));
            newCard.addView(choice(st, acc.agent, getString(R.string.share_new_chat, acc.name()), null), match());
            first = false;
        }
        c.addView(newCard, match());
        // a working chat refuses attachments, so only idle ones are offered
        int n = 0;
        LinearLayout recentCard = null;
        for (Sessions.Session ses : new ArrayList<>(hub.sessions.all)) {
            if (n == RECENT) break;
            if (ses.running || ses.archived || !ses.parent.isEmpty() || ses.messages.isEmpty() || !SetupState.signedIn(this, ses.backend)) continue;
            if (n == 0) {
                c.addView(MayaLook.sectionTitle(this, s, getString(R.string.main_section_recent)), match());
                recentCard = MayaLook.card(this, s, 0);
                c.addView(recentCard, match());
            } else {
                recentCard.addView(MayaLook.divider(this, s));
            }
            recentCard.addView(choice(st, ses.backend, ses.label(), ses), match());
            n++;
        }
        setContentView(root);
    }

    @Override
    protected void onResume() {
        super.onResume();
        MayaLook.apply(this);
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        if (instruction != null) out.putString("instruction", instruction.getText().toString());
    }

    private static LinearLayout.LayoutParams match() {
        return new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
    }

    private String sourceApp() {
        try {
            Uri ref = getReferrer();
            if (ref == null || ref.getAuthority() == null) return null;
            String pkg = ref.getAuthority();
            return String.valueOf(getPackageManager().getApplicationLabel(
                    getPackageManager().getApplicationInfo(pkg, 0)));
        } catch (Exception e) {
            return null;
        }
    }

    private View suggestion(MayaChatStyle st, int iconRes, String label) {
        LinearLayout r = MayaLook.row(this, 12);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setMinimumHeight(MayaLook.dp(this, 56));
        r.setPaddingRelative(MayaLook.dp(this, 8), MayaLook.dp(this, 6), MayaLook.dp(this, 14), MayaLook.dp(this, 6));
        r.setBackground(st.outlined(this, st.card, 20, st.line, 1));
        r.setClickable(true);
        r.setFocusable(true);
        FrameLayout tile = new FrameLayout(this);
        tile.setBackground(st.rounded(this, st.p.blueBg, 14));
        tile.addView(Ui.icon(this, iconRes, st.p.blue, 24),
                new FrameLayout.LayoutParams(MayaLook.dp(this, 24), MayaLook.dp(this, 24), Gravity.CENTER));
        r.addView(tile, new LinearLayout.LayoutParams(MayaLook.dp(this, 40), MayaLook.dp(this, 40)));
        TextView t = st.text(this, label, 17f, 500, st.text);
        t.setPaddingRelative(MayaLook.dp(this, 12), 0, 0, 0);
        r.addView(t, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        r.setOnClickListener(v -> {
            CodexLive.stopSpeech();
            instruction.setText(label);
            instruction.requestFocus();
            instruction.setSelection(instruction.getText().length());
        });
        return r;
    }

    private LinearLayout choice(MayaChatStyle st, String backend, String label, Sessions.Session ses) {
        LinearLayout r = MayaLook.row(this, 0);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setMinimumHeight(MayaLook.dp(this, 56));
        r.setPaddingRelative(MayaLook.dp(this, 4), MayaLook.dp(this, 12), MayaLook.dp(this, 4), MayaLook.dp(this, 12));
        r.setBackgroundResource(Ui.ripple(this, false));
        r.addView(st.agentTile(this, backend));
        TextView t = Ui.single(st.title(this, label, 16f));
        t.setPaddingRelative(MayaLook.dp(this, 14), 0, 0, 0);
        r.addView(t, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        r.setOnClickListener(v -> {
            if (going) return;
            going = true;
            open(ses != null ? ses : hub.create(backend, true, Prefs.devMode(this)));
        });
        return r;
    }

    /**
     * Copies the shared files (off the main thread), then opens the chat with them and the text. A file past the 25 MB
     * an attachment can be, shared to a chat with Linux tools, is offered to them instead (issue #76).
     */
    private void open(Sessions.Session ses) {
        Intent in = getIntent();
        List<Uri> uris = uris(in);
        String typed = instruction == null ? "" : instruction.getText().toString().trim();
        String shared = text(in);
        String text = typed.isEmpty() ? shared : shared.isEmpty() ? typed : typed + "\n" + shared;
        boolean linux = ses.dev && !Lite.on(ses) && ses.parent.isEmpty() && Linux.installed(this); // (lite: no Linux tools)
        new Thread(() -> {
            ArrayList<String> files = new ArrayList<>();
            List<Uri> big = new ArrayList<>();
            List<String> names = new ArrayList<>();
            String err = null;
            for (Uri u : uris) {
                Object[] a = LinuxFiles.about(this, u);
                try {
                    if (linux && (Long) a[1] > Attachments.MAX_BYTES) throw new Attachments.TooLarge("");
                    files.add(Attachments.importUri(this, u));
                } catch (Attachments.TooLarge e) {
                    if (!linux) {
                        err = e.getMessage();
                        continue;
                    }
                    big.add(u);
                    names.add(LinuxFiles.clean((String) a[0]));
                } catch (Exception e) {
                    err = e.getMessage();
                }
            }
            final String error = err;
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                if (big.isEmpty()) go(ses, files, text, error);
                else offerLinux(ses, big, names, files, text, error);
            });
        }, "share").start();
    }

    /**
     * Too big to attach: sent straight to the chat's folder in Maya's Linux instead, if the user wants. This screen
     * stays until the files are opened (the share's read access ends with it); the copy itself goes on after.
     */
    private void offerLinux(Sessions.Session ses, List<Uri> big, List<String> names, ArrayList<String> files, String text,
                            String error) {
        MayaLook.Style s = MayaLook.style(this);
        MayaChatStyle st = MayaChatStyle.from(s);
        LinearLayout c = MayaLook.column(this, 0);
        c.addView(MayaLook.heading(this, s, getString(R.string.share_linux_title), 22f));
        TextView m = MayaLook.secondary(this, s, getString(R.string.share_linux_text, android.text.TextUtils.join(", ", names)), 16f);
        m.setPaddingRelative(0, MayaLook.dp(this, 6), 0, MayaLook.dp(this, 18));
        c.addView(m);
        LinearLayout btns = MayaLook.row(this, 10);
        Button no = st.outlinedButton(this, getString(android.R.string.cancel));
        Button yes = st.mainButton(this, getString(R.string.share_linux_send));
        btns.addView(no, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        btns.addView(yes, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        c.addView(btns, match());
        android.app.Dialog d = st.bottomSheet(this, c);
        final boolean[] sent = {false};
        // not sent (Cancel, or the sheet swiped away): the chat opens as before, with what did fit
        d.setOnDismissListener(x -> {
            if (!sent[0]) go(ses, files, text, getString(R.string.attach_too_large, names.get(0)));
        });
        no.setOnClickListener(v -> d.dismiss());
        yes.setOnClickListener(v -> {
            sent[0] = true;
            d.dismiss();
            new Thread(() -> {
                String err = LinuxFiles.send(this, ses.id, big);
                runOnUiThread(() -> go(ses, files, text, err != null ? err : error));
            }, "share-linux").start();
        });
        d.show();
    }

    /** Opens the chat with the attachments and the text. */
    private void go(Sessions.Session ses, ArrayList<String> files, String text, String error) {
        if (error != null) Toast.makeText(this, error, Toast.LENGTH_LONG).show();
        hub.select(ses);
        // in Maya's own task, not the sharing app's
        Intent i = ChatActivity.openIntent(this, ses.id);
        if (!text.isEmpty()) i.putExtra("draft", text);
        if (!files.isEmpty()) i.putStringArrayListExtra("files", files);
        startActivity(i);
        finish();
    }

    @SuppressWarnings("deprecation")
    private static List<Uri> uris(Intent in) {
        List<Uri> out = new ArrayList<>();
        if (Intent.ACTION_SEND_MULTIPLE.equals(in.getAction())) {
            ArrayList<Uri> list = in.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            if (list != null) for (Uri u : list) if (u != null) out.add(u);
        } else {
            Uri u = in.getParcelableExtra(Intent.EXTRA_STREAM);
            if (u != null) out.add(u);
        }
        return out;
    }

    /** The shared text or link, with its subject (a page's title) when that adds something. */
    private static String text(Intent in) {
        CharSequence t = in.getCharSequenceExtra(Intent.EXTRA_TEXT);
        String text = t == null ? "" : t.toString().trim();
        String subject = in.getStringExtra(Intent.EXTRA_SUBJECT);
        if (subject != null && !subject.trim().isEmpty() && !text.contains(subject.trim())) {
            text = text.isEmpty() ? subject.trim() : subject.trim() + "\n" + text;
        }
        return text;
    }
}
