package app.maya;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.text.format.DateFormat;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;

/**
 * Maya's Transcript screen ({@code Transcript} from the approved designs; replaces {@code TranscriptActivity}).
 * Uses a recycled {@link ListView} so long transcripts scroll smoothly without building thousands of views.
 * Never displays Done unless the task state is genuinely {@link MayaChats.TaskState#DONE}.
 */
public class MayaTranscriptActivity extends Activity {
    static final String EXTRA_CHAT_ID = MayaTaskLogic.EXTRA_CHAT_ID;
    private static final String KEY_DIALOG_OPEN = "maya_transcript_dialog_open";
    private static final String KEY_DRAFT = "maya_transcript_draft";

    private final MayaTaskLogic.ActionGuard guard = new MayaTaskLogic.ActionGuard();
    private final MayaChats.Listener listener = this::refresh;

    private String chatId = "";
    private String feedback = "";
    private MayaLook.Style style;
    private ListView listView;
    private TranscriptAdapter adapter;
    private TextView titleView;
    private TextView statusView;
    private TextView feedbackView;
    private boolean built = false;
    private boolean chatKnown = false;
    private boolean knownPrivate = true;
    private boolean dialogOpen = false;
    private String draftText = "";
    private String restoredDraft = null;
    private AlertDialog activeDialog = null;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        chatId = MayaTaskLogic.resolveChatId(
                getIntent() == null ? null : getIntent().getStringExtra(MayaTaskLogic.EXTRA_CHAT_ID),
                getIntent() == null ? null : getIntent().getStringExtra(MayaTaskLogic.LEGACY_EXTRA_ID));
        if (savedInstanceState != null) {
            dialogOpen = savedInstanceState.getBoolean(KEY_DIALOG_OPEN, false);
            restoredDraft = savedInstanceState.getString(KEY_DRAFT, null);
        }
        MayaLook.secureScreen(this, false, false);
        buildUi();
        refresh();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putBoolean(KEY_DIALOG_OPEN, dialogOpen);
        if (MayaTaskLogic.draftSavedInSavedState(chatKnown, knownPrivate)) {
            outState.putString(KEY_DRAFT,
                    MayaTaskLogic.draftForSavedState(chatKnown, knownPrivate, draftText));
        }
    }

    @Override
    protected void onDestroy() {
        if (isFinishing()) {
            if (activeDialog != null) {
                activeDialog.dismiss();
                activeDialog = null;
            }
            clearDialogState(true);
        }
        super.onDestroy();
    }

    @Override
    protected void onStart() {
        super.onStart();
        MayaChats.addListener(this, listener);
        refresh();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!chatId.isEmpty()) MayaChats.setViewing(this, chatId, true);
    }

    @Override
    protected void onPause() {
        if (!chatId.isEmpty()) MayaChats.setViewing(this, chatId, false);
        super.onPause();
    }

    @Override
    protected void onStop() {
        MayaChats.removeListener(this, listener);
        super.onStop();
    }

    private void buildUi() {
        style = MayaLook.style(this);
        MayaLook.apply(this);

        LinearLayout root = MayaLook.column(this, 0);
        root.setBackgroundColor(style.p.bg);
        root.setFitsSystemWindows(true);

        int padH = MayaLook.dp(this, 20);
        LinearLayout header = MayaLook.column(this, 2);
        header.setPadding(padH, MayaLook.dp(this, 28), padH, MayaLook.dp(this, 10));
        LinearLayout bar = MayaLook.row(this, 4);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        View back = MayaLook.iconButton(this, style, "back", getString(R.string.maya_back), 48, style.p.ink,
                v -> finish());
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(MayaLook.dp(this, 48), MayaLook.dp(this, 48));
        blp.setMarginStart(MayaLook.dp(this, -12));
        bar.addView(back, blp);
        LinearLayout titles = MayaLook.column(this, 0);
        titleView = MayaLook.heading(this, style, "", 24f);
        statusView = MayaLook.secondary(this, style, "");
        titles.addView(titleView);
        titles.addView(statusView);
        bar.addView(titles, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        header.addView(bar);

        feedbackView = MayaLook.text(this, style, "", 16f, 600, style.p.red);
        feedbackView.setPadding(0, MayaLook.dp(this, 6), 0, 0);
        feedbackView.setVisibility(View.GONE);
        header.addView(feedbackView);
        root.addView(header, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        listView = new ListView(this);
        listView.setDivider(null);
        listView.setDividerHeight(0);
        listView.setPadding(padH, MayaLook.dp(this, 6), padH, MayaLook.dp(this, 12));
        listView.setClipToPadding(false);
        adapter = new TranscriptAdapter();
        listView.setAdapter(adapter);
        listView.setOnItemClickListener((parent, view, position, id) -> {
            MayaChats.Message msg = adapter.messageAt(position);
            if (msg != null && msg.kind == MayaChats.EntryKind.STEP) {
                Intent i = new Intent(this, MayaDetailsActivity.class);
                i.putExtra(MayaTaskLogic.EXTRA_CHAT_ID, chatId);
                startActivity(i);
            }
        });
        root.addView(listView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        View actions = MayaLook.actions(this, style,
                MayaLook.mainButton(this, style, getString(R.string.maya_transcript_continue), "chat",
                        v -> showReplyDialog("")));
        root.addView(actions, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        setContentView(root);
        built = true;
    }

    private void refresh() {
        if (!built) return;
        MayaLook.secureScreen(this, false, false);
        MayaLook.Style current = MayaLook.style(this);
        if (current.dark != style.dark || !current.colour.equals(style.colour)
                || current.scale != style.scale) {
            buildUi();
        }
        MayaChats.TaskInfo info = chatId.isEmpty() ? null : MayaChats.task(this, chatId);
        chatKnown = info != null;
        knownPrivate = !chatKnown || info.isPrivate;
        MayaLook.secureScreen(this, chatKnown, knownPrivate);
        MayaLook.secureDialog(activeDialog, chatKnown, knownPrivate);
        if (info == null) {
            closeDialogIfOpen();
            titleView.setText(getString(R.string.maya_task_missing_title));
            statusView.setText(getString(R.string.maya_task_missing_body));
            adapter.setMessages(new ArrayList<>(), false);
            return;
        }
        updatePrivateDraftForCurrentState();
        titleView.setText(info.title);
        MayaTaskLogic.Badge badge = MayaTaskLogic.badgeFor(
                info.state, info.pauseKind, info.waitingCardCount > 0, info.paused, info.running);
        String label = statusLabel(badge);
        if (info.updatedAt > 0) {
            String time = DateFormat.getTimeFormat(this).format(new Date(info.updatedAt));
            statusView.setText(getString(R.string.maya_transcript_status_time, label, time));
        } else {
            statusView.setText(label);
        }

        if (feedback.isEmpty()) {
            feedbackView.setVisibility(View.GONE);
        } else {
            feedbackView.setText(feedback);
            feedbackView.setVisibility(View.VISIBLE);
        }

        boolean advanced = MayaSettings.advanced(this);
        List<MayaChats.Message> all = MayaChats.transcript(this, chatId);
        List<MayaChats.Message> visible = new ArrayList<>();
        for (MayaChats.Message m : all) {
            if (m == null) continue;
            if (m.isThought && !advanced) continue;
            visible.add(m);
        }
        adapter.setMessages(visible, advanced);
        maybeReopenReplyDialog();
    }

    private boolean isPrivateNow() {
        return !chatKnown || knownPrivate;
    }

    private String draftKey() {
        return MayaTaskLogic.draftMemoryKey(MayaTaskLogic.DRAFT_SCREEN_TRANSCRIPT, chatId);
    }

    private void clearDialogState(boolean removePrivateMemory) {
        dialogOpen = false;
        draftText = "";
        restoredDraft = null;
        if (removePrivateMemory) MayaTaskLogic.PRIVATE_DRAFTS.remove(draftKey());
    }

    private void closeDialogIfOpen() {
        AlertDialog dialog = activeDialog;
        activeDialog = null;
        if (dialog != null) dialog.dismiss();
        clearDialogState(true);
    }

    private void updatePrivateDraftForCurrentState() {
        if (!dialogOpen) return;
        String key = draftKey();
        if (isPrivateNow()) MayaTaskLogic.PRIVATE_DRAFTS.put(key, draftText);
        else MayaTaskLogic.PRIVATE_DRAFTS.remove(key);
    }

    private void maybeReopenReplyDialog() {
        if (activeDialog != null || !MayaTaskLogic.dialogShouldReopen(dialogOpen, chatKnown)) return;
        String initial = isPrivateNow()
                ? MayaTaskLogic.PRIVATE_DRAFTS.get(draftKey()) : restoredDraft;
        restoredDraft = null;
        showReplyDialog(initial == null ? "" : initial);
    }

    private void showReplyDialog(String initialText) {
        if (chatId.isEmpty() || MayaChats.task(this, chatId) == null) {
            feedback = getString(R.string.maya_task_missing_body);
            refresh();
            return;
        }
        if (activeDialog != null) return;
        final EditText input = new EditText(this);
        input.setHint(getString(R.string.maya_transcript_reply_hint));
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        input.setMinHeight(MayaLook.dp(this, 48));
        input.setTextSize(17f);
        int pad = MayaLook.dp(this, 16);
        input.setPadding(pad, pad, pad, pad);
        draftText = initialText == null ? "" : initialText;
        input.setText(draftText);
        if (input.getText() != null) input.setSelection(input.getText().length());
        dialogOpen = true;
        final String key = draftKey();
        if (isPrivateNow()) MayaTaskLogic.PRIVATE_DRAFTS.put(key, draftText);
        input.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                draftText = s == null ? "" : s.toString();
                if (isPrivateNow()) MayaTaskLogic.PRIVATE_DRAFTS.put(key, draftText);
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });

        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(getString(R.string.maya_transcript_continue))
                .setView(input)
                .setNegativeButton(getString(R.string.maya_task_add_cancel), null)
                .setPositiveButton(getString(R.string.maya_task_add_send), null)
                .create();
        activeDialog = dialog;
        dialog.setOnShowListener(d -> {
            Button send = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
            send.setOnClickListener(v -> {
                String text = input.getText() == null ? "" : input.getText().toString().trim();
                if (text.isEmpty()) {
                    input.setError(getString(R.string.maya_transcript_reply_empty));
                    return;
                }
                if (!guard.tryAcquire()) return;
                try {
                    MayaChats.SendResult res = MayaChats.sendMessage(this, chatId, text);
                    if (res.accepted) {
                        feedback = "";
                        dialog.dismiss();
                        Intent i = new Intent(this, MayaTaskActivity.class);
                        i.putExtra(MayaTaskLogic.EXTRA_CHAT_ID, chatId);
                        startActivity(i);
                    } else {
                        feedback = MayaTaskLogic.refusalMessage(res.error,
                                getString(R.string.maya_transcript_send_refused));
                        dialog.dismiss();
                        refresh();
                    }
                } finally {
                    guard.release();
                }
            });
        });
        dialog.setOnDismissListener(d -> {
            if (activeDialog == dialog) activeDialog = null;
            if (isChangingConfigurations()) return;
            clearDialogState(true);
        });
        MayaLook.secureDialog(dialog, chatKnown, knownPrivate);
        dialog.show();
    }

    private String statusLabel(MayaTaskLogic.Badge badge) {
        switch (badge) {
            case WORKING: return getString(R.string.maya_task_status_working);
            case WAITING: return getString(R.string.maya_task_status_waiting);
            case PAUSED_OWN: return getString(R.string.maya_task_status_paused_own);
            case PAUSED_OTHER: return getString(R.string.maya_task_status_paused_other);
            case DONE: return getString(R.string.maya_task_status_done);
            case STOPPED: return getString(R.string.maya_task_status_stopped);
            case FAILED: return getString(R.string.maya_task_status_failed);
            case INTERRUPTED: return getString(R.string.maya_task_status_interrupted);
            case PLANNED: return getString(R.string.maya_task_status_planned);
            case IDLE: return getString(R.string.maya_task_status_idle);
            default: return getString(R.string.maya_task_status_unknown);
        }
    }

    private final class TranscriptAdapter extends BaseAdapter {
        private static final int TYPE_EMPTY = 0, TYPE_USER = 1, TYPE_MAYA = 2, TYPE_STEP = 3, TYPE_ERROR = 4, TYPE_NOTE = 5;
        private final List<MayaChats.Message> items = new ArrayList<>();
        private boolean advanced = false;

        void setMessages(List<MayaChats.Message> next, boolean adv) {
            items.clear();
            if (next != null) items.addAll(next);
            advanced = adv;
            notifyDataSetChanged();
        }

        MayaChats.Message messageAt(int pos) {
            return items.isEmpty() || pos < 0 || pos >= items.size() ? null : items.get(pos);
        }

        @Override
        public int getViewTypeCount() {
            return 6;
        }

        @Override
        public int getItemViewType(int position) {
            if (items.isEmpty()) return TYPE_EMPTY;
            MayaChats.EntryKind k = items.get(position).kind;
            if (k == MayaChats.EntryKind.USER) return TYPE_USER;
            if (k == MayaChats.EntryKind.MAYA) return TYPE_MAYA;
            if (k == MayaChats.EntryKind.STEP) return TYPE_STEP;
            if (k == MayaChats.EntryKind.ERROR) return TYPE_ERROR;
            return TYPE_NOTE;
        }

        @Override
        public int getCount() {
            return items.isEmpty() ? 1 : items.size();
        }

        @Override
        public Object getItem(int position) {
            return messageAt(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            int type = getItemViewType(position);
            if (type == TYPE_EMPTY) {
                return MayaLook.card(MayaTranscriptActivity.this, style,
                        MayaLook.secondary(MayaTranscriptActivity.this, style,
                                getString(R.string.maya_transcript_empty)));
            }
            MayaChats.Message m = items.get(position);
            if (type == TYPE_USER) {
                return bindUser(convertView, m);
            } else if (type == TYPE_MAYA) {
                return bindMaya(convertView, m);
            } else if (type == TYPE_STEP) {
                return bindStep(convertView, m);
            } else if (type == TYPE_ERROR) {
                return bindError(convertView, m);
            } else {
                return bindNote(convertView, m);
            }
        }

        private View bindUser(View convertView, MayaChats.Message m) {
            TextView tv;
            if (convertView == null) {
                LinearLayout row = MayaLook.column(MayaTranscriptActivity.this, 0);
                row.setGravity(Gravity.END);
                row.setPadding(MayaLook.dp(MayaTranscriptActivity.this, 48), 0, 0, MayaLook.dp(MayaTranscriptActivity.this, 10));
                tv = MayaLook.text(MayaTranscriptActivity.this, style, "", 17f, 400, style.p.ink);
                GradientDrawable bg = new GradientDrawable();
                bg.setColor(style.p.goldBg);
                float r = MayaLook.dp(MayaTranscriptActivity.this, 20);
                float rs = MayaLook.dp(MayaTranscriptActivity.this, 6);
                bg.setCornerRadii(new float[]{r, r, r, r, rs, rs, r, r});
                tv.setBackground(bg);
                tv.setPadding(MayaLook.dp(MayaTranscriptActivity.this, 16), MayaLook.dp(MayaTranscriptActivity.this, 12),
                        MayaLook.dp(MayaTranscriptActivity.this, 16), MayaLook.dp(MayaTranscriptActivity.this, 12));
                row.addView(tv, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                row.setTag(tv);
                convertView = row;
            } else {
                tv = (TextView) convertView.getTag();
            }
            tv.setText(m.text);
            return convertView;
        }

        private View bindMaya(View convertView, MayaChats.Message m) {
            TextView tv;
            if (convertView == null) {
                LinearLayout row = MayaLook.row(MayaTranscriptActivity.this, 8);
                row.setGravity(Gravity.BOTTOM);
                row.setPadding(0, 0, MayaLook.dp(MayaTranscriptActivity.this, 36), MayaLook.dp(MayaTranscriptActivity.this, 10));
                FrameLayout avatar = MayaLook.birdAvatar(MayaTranscriptActivity.this, style, 34,
                        getString(R.string.maya_transcript_speaker_maya));
                row.addView(avatar);
                tv = MayaLook.text(MayaTranscriptActivity.this, style, "", 17f, 400, style.p.ink);
                GradientDrawable bg = new GradientDrawable();
                bg.setColor(style.p.card);
                bg.setStroke(Math.max(1, MayaLook.dp(MayaTranscriptActivity.this, 1)), style.p.line);
                float r = MayaLook.dp(MayaTranscriptActivity.this, 20);
                float rs = MayaLook.dp(MayaTranscriptActivity.this, 6);
                bg.setCornerRadii(new float[]{r, r, r, r, r, r, rs, rs});
                tv.setBackground(bg);
                tv.setPadding(MayaLook.dp(MayaTranscriptActivity.this, 16), MayaLook.dp(MayaTranscriptActivity.this, 12),
                        MayaLook.dp(MayaTranscriptActivity.this, 16), MayaLook.dp(MayaTranscriptActivity.this, 12));
                row.addView(tv, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                row.setTag(tv);
                convertView = row;
            } else {
                tv = (TextView) convertView.getTag();
            }
            tv.setText(m.text);
            return convertView;
        }

        private View bindStep(View convertView, MayaChats.Message m) {
            StepHolder h;
            if (convertView == null) {
                LinearLayout row = MayaLook.row(MayaTranscriptActivity.this, 8);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(MayaLook.dp(MayaTranscriptActivity.this, 42), 0, 0, MayaLook.dp(MayaTranscriptActivity.this, 8));
                h = new StepHolder();
                h.icon = MayaLook.iconView(MayaTranscriptActivity.this, "route", 18, style.p.sub);
                row.addView(h.icon);
                h.tv = MayaLook.secondary(MayaTranscriptActivity.this, style, "");
                row.addView(h.tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                row.setTag(h);
                convertView = row;
            } else {
                h = (StepHolder) convertView.getTag();
            }
            String line = m.isThought ? getString(R.string.maya_transcript_thought_label) + ": " + m.thoughtText
                    : (m.plainText.isEmpty() ? m.text : m.plainText);
            boolean failed = m.failed && !m.isThought;
            if (failed) {
                h.icon.setImageResource(R.drawable.maya_ic_x);
                h.icon.setImageTintList(ColorStateList.valueOf(style.p.red));
                h.icon.setContentDescription(getString(R.string.maya_details_step_failed));
                line = getString(R.string.maya_details_step_failed) + ": " + line;
            } else {
                h.icon.setImageResource(R.drawable.maya_ic_route);
                h.icon.setImageTintList(ColorStateList.valueOf(style.p.sub));
                h.icon.setContentDescription(null);
            }
            h.tv.setText(line);
            return convertView;
        }

        private final class StepHolder {
            ImageView icon;
            TextView tv;
        }

        private View bindError(View convertView, MayaChats.Message m) {
            TextView tv;
            if (convertView == null) {
                LinearLayout row = MayaLook.column(MayaTranscriptActivity.this, 0);
                row.setPadding(0, 0, 0, MayaLook.dp(MayaTranscriptActivity.this, 10));
                tv = MayaLook.text(MayaTranscriptActivity.this, style, "", 16f, 600, style.p.red);
                GradientDrawable bg = new GradientDrawable();
                bg.setColor(style.p.redBg);
                bg.setCornerRadius(MayaLook.dp(MayaTranscriptActivity.this, 16));
                tv.setBackground(bg);
                tv.setPadding(MayaLook.dp(MayaTranscriptActivity.this, 14), MayaLook.dp(MayaTranscriptActivity.this, 10),
                        MayaLook.dp(MayaTranscriptActivity.this, 14), MayaLook.dp(MayaTranscriptActivity.this, 10));
                row.addView(tv, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                row.setTag(tv);
                convertView = row;
            } else {
                tv = (TextView) convertView.getTag();
            }
            String cleaned = MayaTaskLogic.stripCodes(m.plainText.isEmpty() ? m.text : m.plainText);
            tv.setText(cleaned.isEmpty() ? getString(R.string.maya_failed_title) : cleaned);
            return convertView;
        }

        private View bindNote(View convertView, MayaChats.Message m) {
            TextView tv;
            if (convertView == null) {
                LinearLayout row = MayaLook.column(MayaTranscriptActivity.this, 0);
                row.setPadding(0, MayaLook.dp(MayaTranscriptActivity.this, 2), 0, MayaLook.dp(MayaTranscriptActivity.this, 10));
                tv = MayaLook.secondary(MayaTranscriptActivity.this, style, "");
                tv.setGravity(Gravity.CENTER);
                row.addView(tv, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                row.setTag(tv);
                convertView = row;
            } else {
                tv = (TextView) convertView.getTag();
            }
            tv.setText(m.plainText.isEmpty() ? m.text : m.plainText);
            return convertView;
        }
    }
}
