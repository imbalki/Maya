package app.maya;

import android.app.AlertDialog;
import android.content.res.ColorStateList;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Maya's "All chats" screen, reached from Home and Activity. Reuses Buddy's chat-list logic in MainActivity
 * (ChatLists, hub calls, redraw limit, row cache, archived back handling and new chat) and overrides only the
 * drawing, page frame, hold menu and rename box with MayaLook.
 */
public final class MayaChatListActivity extends MainActivity {
    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;

    private MayaLook.Style look;
    private String lookKey;
    private View pageRoot;
    private LinearLayout bottomBar;
    private View actionsScroll;

    @Override
    protected View buildPageFrame() {
        MayaLook.secureScreen(this, false, true);
        MayaLook.apply(this);
        look = MayaLook.style(this);
        lookKey = styleKey(look);

        list = MayaLook.column(this, 16);
        int padH = MayaLook.dp(this, 20);
        list.setPadding(padH, MayaLook.dp(this, 24), padH, MayaLook.dp(this, 12));

        bottomBar = MayaLook.column(this, 0);
        bottomBar.setBackgroundColor(look.p.bg);
        buildBottomBar();

        View root = MayaLook.screen(this, look, list, bottomBar);
        pageRoot = root;
        actionsScroll = bottomBar.getParent() instanceof View ? (View) bottomBar.getParent() : null;
        return root;
    }

    private String styleKey(MayaLook.Style s) {
        float sys = getResources().getConfiguration().fontScale;
        return (s.dark ? "d" : "l") + "|" + s.colour + "|" + s.textSize + "|" + s.scale + "|" + sys;
    }

    private void buildBottomBar() {
        if (bottomBar == null) return;
        int padH = MayaLook.dp(this, 20);
        bottomBar.removeAllViews();
        bottomBar.setPadding(padH, MayaLook.dp(this, 10), padH, MayaLook.dp(this, 14));
        bottomBar.setBackgroundColor(look.p.bg);
        Button btn = MayaLook.mainButton(this, look, getString(R.string.maya_chats_new_chat), "plus",
                v -> newChat());
        btn.setOnLongClickListener(v -> {
            newChatSheet();
            return true;
        });
        bottomBar.addView(btn, new LinearLayout.LayoutParams(MATCH, WRAP));
    }

    private void updatePageColors() {
        if (pageRoot != null) pageRoot.setBackgroundColor(look.p.bg);
        if (bottomBar != null) bottomBar.setBackgroundColor(look.p.bg);
        if (actionsScroll != null) actionsScroll.setBackgroundColor(look.p.bg);
    }

    @Override
    protected void draw() {
        beginDraw();
        drafts = keptDrafts(); // read once per drawing, not once per chat
        MayaLook.apply(this);
        MayaLook.Style fresh = MayaLook.style(this);
        String key = styleKey(fresh);
        if (look == null || !key.equals(lookKey)) {
            look = fresh;
            lookKey = key;
            updatePageColors();
            buildBottomBar();
        }

        boolean hasPrivate = hasPrivateChat();
        MayaLook.secureScreen(this, true, hasPrivate);

        List<Sessions.Session> archived = archivedChats(drafts);
        int archivedCount = archived.size();
        clearArchivedIfEmpty(archivedCount);
        boolean archivedView = showingArchived();

        // Top bar: back, title, search. In the archived view back returns to all chats.
        View search = MayaLook.iconButton(this, look, "search", getString(R.string.maya_chats_search), 48,
                look.p.ink, v -> go(SearchActivity.class));
        final boolean inArchived = archivedView;
        View.OnClickListener back = v -> {
            if (inArchived) showArchivedView(false);
            else finish();
        };
        LinearLayout top = MayaLook.topBar(this, look,
                getString(inArchived ? R.string.maya_chats_archived_title : R.string.maya_chats_title),
                getString(R.string.maya_chats_back), back, search);
        add(top);

        if (inArchived) {
            if (!archived.isEmpty()) add(chatGroup(archived));
            return;
        }

        Bubble bubble = bubble();
        List<String[]> cards = bubble == null ? new ArrayList<String[]>() : bubble.openCards();
        if (!cards.isEmpty()) {
            LinearLayout waitingWrap = MayaLook.column(this, 12);
            for (String[] c : cards) {
                waitingWrap.addView(waitingCard(c, bubble), new LinearLayout.LayoutParams(MATCH, WRAP));
            }
            add(waitingWrap);
        }

        SetupState setup = new SetupState(this);
        boolean ready = setup.canRun();
        if (!ready || setup.next() >= 0 && setup.next() < 3) {
            int n = setup.next();
            String sub = n >= 0 ? getString(R.string.main_setup_next, SetupState.step(n))
                    : getString(R.string.main_setup_next_accessibility);
            add(noticeCard(getString(R.string.main_setup_title), sub, () -> go(SetupActivity.class)));
        }

        List<Waiting.Item> waiting = Waiting.all(this);
        if (!waiting.isEmpty()) {
            List<String> names = new ArrayList<>();
            for (Waiting.Item it : waiting) if (!names.contains(it.who)) names.add(it.who);
            add(noticeCard(getString(R.string.maya_chats_waiting_count, waiting.size()),
                    getString(R.string.waiting_banner_text, TextUtils.join(", ", names)),
                    () -> go(WaitingActivity.class)));
        }

        ChatLists lists = chatLists(bubble, drafts);
        addGroup(R.string.maya_chats_working_now, lists.working);
        addGroup(R.string.maya_chats_pinned, lists.pinned);
        addGroup(R.string.maya_chats_recent, lists.recent);

        if (archivedCount > 0) {
            LinearLayout row = MayaLook.row(this, 12);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setMinimumHeight(MayaLook.dp(this, 48));
            row.setPaddingRelative(MayaLook.dp(this, 4), 0, MayaLook.dp(this, 4), 0);
            row.addView(MayaLook.text(this, look, getString(R.string.maya_chats_archived), 16f, 600, look.p.sub),
                    new LinearLayout.LayoutParams(0, WRAP, 1f));
            row.addView(MayaLook.text(this, look, String.valueOf(archivedCount), 16f, 600, look.p.sub),
                    new LinearLayout.LayoutParams(WRAP, WRAP));
            row.addView(MayaLook.iconView(this, "next", 22, look.p.sub));
            row.setClickable(true);
            row.setFocusable(true);
            Drawable sb = MayaLook.selectable(this, false);
            if (sb != null) row.setBackground(sb);
            row.setContentDescription(getString(R.string.maya_chats_archived) + ", " + archivedCount);
            row.setOnClickListener(v -> showArchivedView(true));
            add(row);
        }

        if (lists.working.isEmpty() && lists.pinned.isEmpty() && lists.recent.isEmpty() && archivedCount == 0) {
            LinearLayout empty = MayaLook.column(this, 12);
            empty.setGravity(Gravity.CENTER_HORIZONTAL);
            empty.setPadding(MayaLook.dp(this, 24), MayaLook.dp(this, 48), MayaLook.dp(this, 24),
                    MayaLook.dp(this, 24));
            empty.addView(MayaLook.birdie(this, 132, MayaLook.POSE_STAND));
            TextView line = MayaLook.secondary(this, look, getString(R.string.maya_chats_empty), 18f);
            line.setGravity(Gravity.CENTER);
            empty.addView(line, new LinearLayout.LayoutParams(WRAP, WRAP));
            add(empty);
        }
    }

    private void add(View v) {
        list.addView(v, new LinearLayout.LayoutParams(MATCH, WRAP));
    }

    private void addGroup(int titleRes, List<Sessions.Session> chats) {
        if (chats == null || chats.isEmpty()) return;
        LinearLayout block = MayaLook.column(this, 8);
        TextView title = MayaLook.sectionTitle(this, look, getString(titleRes));
        title.setAccessibilityHeading(true);
        block.addView(title, new LinearLayout.LayoutParams(MATCH, WRAP));
        block.addView(chatGroup(chats), new LinearLayout.LayoutParams(MATCH, WRAP));
        add(block);
    }

    @Override
    protected LinearLayout chatGroup(List<Sessions.Session> chats) {
        LinearLayout g = MayaLook.listCard(this, look);
        for (int i = 0; i < chats.size(); i++) {
            if (i > 0) {
                g.addView(MayaLook.divider(this, look),
                        new LinearLayout.LayoutParams(MATCH, Math.max(1, MayaLook.dp(this, 1))));
            }
            g.addView(chatRow(chats.get(i)), new LinearLayout.LayoutParams(MATCH, WRAP));
        }
        return g;
    }

    // ------------------------------------------------------------------ waiting cards and banners

    private View waitingCard(final String[] card, final Bubble bubble) {
        Sessions.Session ses = card.length > 0 ? findSession(card[0]) : null;
        String question = card.length > 1 && card[1] != null ? card[1].replace('\n', ' ').trim() : "";
        String chatName = ses != null ? ses.label()
                : card.length > 3 && card[3] != null && !card[3].trim().isEmpty() ? card[3]
                : getString(R.string.main_card_other_session);
        String titleText = question.isEmpty() ? chatName : question;

        boolean large = MayaLook.effectiveScale(this, look) > 1.4f;
        LinearLayout cardView = MayaLook.column(this, 0);
        cardView.setBackground(MayaLook.pill(this, look.p.field, 0, 24));
        cardView.setClipToOutline(true);
        cardView.setPadding(MayaLook.dp(this, 16), MayaLook.dp(this, 12), MayaLook.dp(this, 16),
                MayaLook.dp(this, 12));

        LinearLayout top = MayaLook.row(this, 12);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(MayaLook.birdie(this, 52, MayaLook.POSE_ASK));

        LinearLayout texts = MayaLook.column(this, 0);
        TextView title = MayaLook.text(this, look, titleText, 18f, 700, look.p.onField);
        title.setMaxLines(3);
        title.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(title, new LinearLayout.LayoutParams(MATCH, WRAP));
        texts.addView(MayaLook.text(this, look, getString(R.string.maya_chats_waiting), 16f, 500,
                look.p.onField), new LinearLayout.LayoutParams(MATCH, WRAP));

        Button answer = MayaLook.mainButton(this, look, getString(R.string.maya_chats_answer), null);
        answer.setOnClickListener(v -> answerCard(card, bubble));

        if (large) {
            top.addView(texts, new LinearLayout.LayoutParams(0, WRAP, 1f));
            cardView.addView(top, new LinearLayout.LayoutParams(MATCH, WRAP));
            LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(MATCH, WRAP);
            alp.topMargin = MayaLook.dp(this, 10);
            cardView.addView(answer, alp);
        } else {
            top.addView(texts, new LinearLayout.LayoutParams(0, WRAP, 1f));
            top.addView(answer, new LinearLayout.LayoutParams(WRAP, WRAP));
            cardView.addView(top, new LinearLayout.LayoutParams(MATCH, WRAP));
        }
        return cardView;
    }

    private View noticeCard(String titleText, String subText, Runnable onTap) {
        LinearLayout r = MayaLook.row(this, 12);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(MayaLook.dp(this, 16), MayaLook.dp(this, 12), MayaLook.dp(this, 16),
                MayaLook.dp(this, 12));
        r.setBackground(MayaLook.roundedRipple(this, look, look.p.field, 24));
        r.setClipToOutline(true);
        r.addView(MayaLook.birdie(this, 44, MayaLook.POSE_ASK));
        LinearLayout texts = MayaLook.column(this, 0);
        texts.addView(MayaLook.text(this, look, titleText, 17f, 700, look.p.onField),
                new LinearLayout.LayoutParams(MATCH, WRAP));
        texts.addView(MayaLook.text(this, look, subText, 15f, 500, look.p.onField),
                new LinearLayout.LayoutParams(MATCH, WRAP));
        r.addView(texts, new LinearLayout.LayoutParams(0, WRAP, 1f));
        r.addView(MayaLook.iconView(this, "next", 22, look.p.onField));
        r.setClickable(true);
        r.setFocusable(true);
        r.setContentDescription(MayaActivityLogic.joinLabel(titleText, subText, ", "));
        r.setOnClickListener(v -> onTap.run());
        return r;
    }

    // ------------------------------------------------------------------ rows

    @Override
    protected String rowTime(Sessions.Session ses) {
        return MayaChatListLogic.timeLabel(ses.updated, System.currentTimeMillis(), TimeZone.getDefault(),
                Locale.getDefault(), android.text.format.DateFormat.is24HourFormat(this));
    }

    @Override
    protected String rowSignature(Sessions.Session ses, Bubble b) {
        return super.rowSignature(ses, b) + "|" + lookKey + "|" + rowSubtitle(ses, b);
    }

    private String rowSubtitle(Sessions.Session ses, Bubble b) {
        if (ses.running) {
            if (b != null && b.waitingIn(ses)) return getString(R.string.maya_activity_status_waiting);
            String doing = MayaChatListLogic.plainPreview(ses.status);
            return doing.isEmpty() ? getString(R.string.maya_chats_working_default) : doing;
        }
        ChatActivity.Draft draft = draftFor(ses);
        if (showsKeptDraft(ses, draft)) return draftLine(this, draft);
        return rowPreview(ses);
    }

    private String rowPreview(Sessions.Session ses) {
        for (int i = ses.messages.size() - 1; i >= 0; i--) {
            Sessions.Msg m = ses.messages.get(i);
            if ((m.kind == Bubble.Kind.MAYA || m.kind == Bubble.Kind.USER) && !m.preview().isEmpty()) {
                String plain = MayaChatListLogic.plainPreview(m.preview());
                if (plain.isEmpty()) continue;
                return m.kind == Bubble.Kind.USER ? getString(R.string.main_chat_last_you, plain) : plain;
            }
        }
        return "";
    }

    @Override
    protected View makeChatRow(final Sessions.Session ses) {
        Bubble b = bubble();
        ChatActivity.Draft draft = draftFor(ses);
        boolean waitingCard = b != null && b.waitingIn(ses);
        String titleText = chatRowTitle(ses, draft);
        String subText = rowSubtitle(ses, b);
        String timeText = rowTime(ses);
        String pillText = getString(waitingCard ? R.string.maya_chats_waiting_pill : R.string.maya_chats_working);
        boolean large = MayaLook.effectiveScale(this, look) > 1.4f;

        MayaChatListLogic.ChatIcon icon = MayaChatListLogic.iconFor(titleText, subText);
        LinearLayout r = MayaLook.row(this, 14);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setMinimumHeight(MayaLook.dp(this, 60));
        r.addView(MayaLook.iconTile(this, icon.icon, 44,
                MayaActivityLogic.tileBg(icon.tile, look.p), MayaActivityLogic.tileFg(icon.tile, look.p)));

        LinearLayout col = MayaLook.column(this, 0);
        LinearLayout titleRow = MayaLook.row(this, 6);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = MayaLook.text(this, look, titleText, 17f, 600, look.p.ink);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        titleRow.addView(title, new LinearLayout.LayoutParams(0, WRAP, 1f));
        if (ses.schedule != null) {
            ImageView clock = new ImageView(this);
            clock.setImageResource(R.drawable.maya_ic_clock);
            clock.setImageTintList(ColorStateList.valueOf(look.p.sub));
            clock.setContentDescription(getString(R.string.schedule_marker));
            clock.setLayoutParams(new LinearLayout.LayoutParams(MayaLook.dp(this, 16), MayaLook.dp(this, 16)));
            titleRow.addView(clock);
        }
        if (ses.unread) {
            View dot = new View(this);
            dot.setBackground(MayaLook.pill(this, look.p.blue, 0, 4));
            dot.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            titleRow.addView(dot, new LinearLayout.LayoutParams(MayaLook.dp(this, 8), MayaLook.dp(this, 8)));
        }
        col.addView(titleRow, new LinearLayout.LayoutParams(MATCH, WRAP));

        if (!subText.isEmpty()) {
            TextView sub = MayaLook.secondary(this, look, subText);
            sub.setSingleLine(true);
            sub.setEllipsize(TextUtils.TruncateAt.END);
            col.addView(sub, new LinearLayout.LayoutParams(MATCH, WRAP));
        }

        TextView status = null;
        if (ses.running) {
            TextView pill = MayaLook.text(this, look, pillText, 16f, 600, look.p.green);
            pill.setBackground(MayaLook.pill(this, look.p.greenBg, 0, 15));
            pill.setPadding(MayaLook.dp(this, 12), MayaLook.dp(this, 4), MayaLook.dp(this, 12),
                    MayaLook.dp(this, 4));
            pill.setMinHeight(MayaLook.dp(this, 30));
            pill.setGravity(Gravity.CENTER);
            pill.setSingleLine(true);
            status = pill;
        } else if (!timeText.isEmpty()) {
            TextView time = MayaLook.text(this, look, timeText, 16f, 400, look.p.sub);
            time.setSingleLine(true);
            if (!large) time.setPaddingRelative(0, MayaLook.dp(this, 8), 0, 0);
            status = time;
        }

        if (large) {
            // Large text: the pill or time gets its own line below the name and preview, so the name has full width.
            if (status != null) {
                LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(WRAP, WRAP);
                slp.topMargin = MayaLook.dp(this, 4);
                col.addView(status, slp);
            }
            r.addView(col, new LinearLayout.LayoutParams(0, WRAP, 1f));
        } else {
            r.addView(col, new LinearLayout.LayoutParams(0, WRAP, 1f));
            if (status != null) {
                LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(WRAP, WRAP);
                slp.gravity = ses.running ? Gravity.CENTER_VERTICAL : Gravity.TOP;
                r.addView(status, slp);
            }
        }

        String right = ses.running ? pillText : timeText;
        String desc = MayaActivityLogic.joinLabel(titleText, subText, ", ");
        desc = MayaActivityLogic.joinLabel(desc, right, ", ");
        if (ses.schedule != null) {
            desc = MayaActivityLogic.joinLabel(desc, getString(R.string.schedule_marker), ", ");
        }
        r.setContentDescription(desc);

        r.setClickable(true);
        r.setFocusable(true);
        Drawable sb = MayaLook.selectable(this, false);
        if (sb != null) r.setBackground(sb);
        r.setOnClickListener(v -> open(ses));
        r.setOnLongClickListener(v -> {
            chatMenu(ses);
            return true;
        });
        applyHoldAction(r, ses);
        return r;
    }

    private void applyHoldAction(View row, final Sessions.Session ses) {
        row.setLongClickable(true);
        row.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override
            public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.addAction(new AccessibilityNodeInfo.AccessibilityAction(
                        R.id.maya_chats_action_hold_more, getString(R.string.maya_chats_hold_more)));
            }

            @Override
            public boolean performAccessibilityAction(View host, int action, Bundle args) {
                if (action == R.id.maya_chats_action_hold_more) {
                    chatMenu(ses);
                    return true;
                }
                return super.performAccessibilityAction(host, action, args);
            }
        });
    }

    // ------------------------------------------------------------------ hold menu and rename box

    /** The name this chat's row shows, including a half-typed draft's words. */
    private String listTitle(Sessions.Session ses) {
        ChatActivity.Draft draft = draftFor(ses);
        if (draft == null) draft = ChatActivity.keptDrafts().get(ses.id);
        return chatRowTitle(ses, draft);
    }

    @Override
    protected void openDelete(Sessions.Session ses) {
        StorageActivity.deleteChatSheet(this, ses, listTitle(ses), null);
    }

    @Override
    protected void chatMenu(final Sessions.Session ses) {
        final AlertDialog[] d = new AlertDialog[1];
        LinearLayout sheet = MayaLook.column(this, 12);
        sheet.setPadding(MayaLook.dp(this, 20), MayaLook.dp(this, 20), MayaLook.dp(this, 20),
                MayaLook.dp(this, 24));
        sheet.addView(MayaLook.heading(this, look, listTitle(ses), 22f),
                new LinearLayout.LayoutParams(MATCH, WRAP));

        LinearLayout card = MayaLook.listCard(this, look);
        addMenuRow(card, "pencil", getString(R.string.maya_chats_rename), look.p.blueBg, look.p.blue,
                look.p.ink, () -> {
                    d[0].dismiss();
                    renameSheet(ses);
                });
        if (!ses.archived) {
            addMenuRow(card, "flag", getString(ses.pinned ? R.string.maya_chats_unpin : R.string.maya_chats_pin),
                    look.p.blueBg, look.p.blue, look.p.ink, () -> {
                        d[0].dismiss();
                        togglePinned(ses);
                    });
        }
        addMenuRow(card, "file",
                getString(ses.archived ? R.string.maya_chats_unarchive : R.string.maya_chats_archive),
                look.p.blueBg, look.p.blue, look.p.ink, () -> {
                    d[0].dismiss();
                    toggleArchived(ses);
                });
        addMenuRow(card, "disk", getString(R.string.maya_chats_space), look.p.blueBg, look.p.blue,
                look.p.ink, () -> {
                    d[0].dismiss();
                    openStorage(ses);
                });
        addMenuRow(card, "trash", getString(R.string.maya_chats_delete), look.p.redBg, look.p.red,
                look.p.red, () -> {
                    d[0].dismiss();
                    openDelete(ses);
                });
        sheet.addView(card, new LinearLayout.LayoutParams(MATCH, WRAP));

        Button close = MayaLook.secondaryButton(this, look, getString(R.string.maya_chats_close), null);
        sheet.addView(close, new LinearLayout.LayoutParams(MATCH, WRAP));

        d[0] = createMayaSheet(sheet);
        close.setOnClickListener(v -> d[0].dismiss());
        showMayaSheet(d[0]);
    }

    private void addMenuRow(LinearLayout card, String icon, String label, int tileBg, int tileFg,
                            int textColor, Runnable onTap) {
        if (card.getChildCount() > 0) {
            card.addView(MayaLook.divider(this, look),
                    new LinearLayout.LayoutParams(MATCH, Math.max(1, MayaLook.dp(this, 1))));
        }
        LinearLayout r = MayaLook.row(this, 14);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setMinimumHeight(MayaLook.dp(this, 56));
        r.addView(MayaLook.iconTile(this, icon, 40, tileBg, tileFg));
        r.addView(MayaLook.text(this, look, label, 17f, 600, textColor),
                new LinearLayout.LayoutParams(0, WRAP, 1f));
        r.setClickable(true);
        r.setFocusable(true);
        Drawable sb = MayaLook.selectable(this, false);
        if (sb != null) r.setBackground(sb);
        r.setOnClickListener(v -> onTap.run());
        card.addView(r, new LinearLayout.LayoutParams(MATCH, WRAP));
    }

    @Override
    protected void renameSheet(final Sessions.Session ses) {
        LinearLayout sheet = MayaLook.column(this, 12);
        sheet.setPadding(MayaLook.dp(this, 20), MayaLook.dp(this, 20), MayaLook.dp(this, 20),
                MayaLook.dp(this, 24));
        sheet.addView(MayaLook.heading(this, look, getString(R.string.maya_chats_rename_title), 22f),
                new LinearLayout.LayoutParams(MATCH, WRAP));

        EditText name = MayaLook.input(this, look, getString(R.string.maya_chats_rename_hint), ses.title, 1);
        name.setSingleLine(true);
        name.setSelectAllOnFocus(true);
        name.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        MayaChatStyle.from(look).caret(name);
        sheet.addView(name, new LinearLayout.LayoutParams(MATCH, WRAP));

        Button save = MayaLook.mainButton(this, look, getString(R.string.maya_chats_save), null);
        sheet.addView(save, new LinearLayout.LayoutParams(MATCH, WRAP));

        final AlertDialog dialog = createMayaSheet(sheet);
        save.setOnClickListener(v -> {
            saveRename(ses, name.getText().toString());
            dialog.dismiss();
        });
        name.setOnEditorActionListener((v, id, ev) -> {
            save.performClick();
            return true;
        });
        Window w = dialog.getWindow();
        if (w != null) {
            w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
                    | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
        showMayaSheet(dialog);
        name.requestFocus();
        name.post(() -> {
            InputMethodManager imm = getSystemService(InputMethodManager.class);
            if (imm != null) imm.showSoftInput(name, 0);
        });
    }

    private AlertDialog createMayaSheet(LinearLayout content) {
        AlertDialog dialog = MayaDialog.builder(this, look).create();
        final ScrollView scroll = new ScrollView(this) {
            @Override
            protected void onMeasure(int widthSpec, int heightSpec) {
                int maxH = MayaHomeLogic.sheetMaxHeightPx(getResources().getDisplayMetrics().heightPixels);
                int capped = maxH > 0 ? MeasureSpec.makeMeasureSpec(maxH, MeasureSpec.AT_MOST) : heightSpec;
                super.onMeasure(widthSpec, capped);
            }
        };
        scroll.setClipToPadding(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scroll.setBackgroundColor(0x00000000);
        scroll.addView(content, new ScrollView.LayoutParams(MATCH, WRAP));
        dialog.setView(scroll, 0, 0, 0, 0);
        return dialog;
    }

    private void showMayaSheet(AlertDialog dialog) {
        dialog.setOnShowListener(d -> styleSheet(dialog));
        dialog.show();
        styleSheet(dialog);
    }

    private void styleSheet(AlertDialog dialog) {
        Window w = dialog.getWindow();
        if (w == null) return;
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.RECTANGLE);
        bg.setColor(look.p.bg);
        float r = MayaLook.dp(this, 28);
        bg.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        w.setBackgroundDrawable(bg);
        w.setGravity(Gravity.BOTTOM);
        w.setLayout(MATCH, WRAP);
        w.setDimAmount(0.5f);
        w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        MayaLook.secureWindow(w, true, hasPrivateChat());
    }
}
