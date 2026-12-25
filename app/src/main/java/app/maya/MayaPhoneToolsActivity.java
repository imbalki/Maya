package app.maya;

import android.app.Activity;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.HashSet;
import java.util.Set;

/**
 * Maya's Phone tools screen ({@code PhoneTools} from the approved designs, piece N12).
 * Shows real counts and tool switches backed directly by {@link ToolSwitch} (and {@link ChatHub}
 * when opened for a specific chat). Never offers anything that loosens Maya's safety rules.
 */
public class MayaPhoneToolsActivity extends Activity {
    static final String EXTRA_CHAT = ToolsActivity.EXTRA_CHAT;
    private static final String KEY_OPEN_GROUPS = "maya_pt_open_groups";
    private static final String KEY_SCROLL_Y = "maya_pt_scroll_y";

    private final Set<String> openGroups = new HashSet<>();
    private Sessions.Session chat = null;
    private String chatId = null;
    private int scrollY = 0;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        chatId = getIntent() == null ? null : getIntent().getStringExtra(EXTRA_CHAT);
        if (savedInstanceState != null) {
            String[] saved = savedInstanceState.getStringArray(KEY_OPEN_GROUPS);
            if (saved != null) {
                for (String g : saved) if (g != null && !g.isEmpty()) openGroups.add(g);
            }
            scrollY = Math.max(0, savedInstanceState.getInt(KEY_SCROLL_Y, 0));
        }
        loadChat();
        if (chatId != null && chat == null) {
            finish();
            return;
        }
        render();
    }

    @Override
    protected void onStart() {
        super.onStart();
        loadChat();
        if (chatId != null && chat == null) {
            finish();
            return;
        }
        render();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        captureScroll();
        outState.putStringArray(KEY_OPEN_GROUPS, openGroups.toArray(new String[0]));
        outState.putInt(KEY_SCROLL_Y, scrollY);
    }

    private void loadChat() {
        if (chatId == null || chatId.isEmpty()) {
            chat = null;
            return;
        }
        chat = ChatHub.get(this).sessions.find(chatId);
    }

    private void render() {
        captureScroll();
        MayaLook.Style s = MayaLook.style(this);
        MayaLook.apply(this);

        boolean helperReady = Background.setUp(this);
        boolean browserReady = Browser.available(this);
        MayaToolsLogic.ToolReader reader = tool -> ToolSwitch.on(this, tool, chat);
        MayaToolsLogic.ToolCounts all = MayaToolsLogic.countTools(ToolSwitch.GROUPS, reader);

        LinearLayout content = MayaLook.column(this, 16);
        int padH = MayaLook.dp(this, 20);
        content.setPadding(padH, MayaLook.dp(this, 28), padH, MayaLook.dp(this, 20));

        content.addView(MayaLook.topBar(this, s,
                getString(chat == null ? R.string.maya_pt_title : R.string.maya_pt_chat_title),
                getString(R.string.maya_tools_back), v -> finish()));

        // Summary card: real count from ToolSwitch.GROUPS.
        MayaToolsLogic.SummaryKey sumKey = MayaToolsLogic.toolsSummaryKey(true, all);
        String summaryText = sumKey == MayaToolsLogic.SummaryKey.EMPTY
                ? getString(R.string.maya_pt_summary_none)
                : getString(R.string.maya_pt_summary_of_on, all.on, all.total);
        LinearLayout summaryCard = MayaLook.card(this, s, 8);
        TextView sumTv = MayaLook.text(this, s, summaryText, 22f, 700, s.p.ink);
        sumTv.setAccessibilityHeading(true);
        summaryCard.addView(sumTv, matchWrap());
        summaryCard.addView(MayaLook.secondary(this, s,
                getString(chat == null ? R.string.maya_pt_intro : R.string.maya_pt_chat_intro)), matchWrap());
        if (chat != null && !chat.tools.isEmpty()) {
            Button reset = MayaLook.secondaryButton(this, s, getString(R.string.maya_pt_chat_reset), v -> {
                ChatHub.get(this).clearTools(chat);
                render();
            });
            summaryCard.addView(reset, matchWrap());
        }
        content.addView(summaryCard);

        // One collapsible card per group from ToolSwitch.GROUPS.
        for (String[] group : ToolSwitch.GROUPS) {
            if (group == null || group.length == 0) continue;
            final String groupKey = group[0];
            MayaToolsLogic.ToolCounts gc = MayaToolsLogic.countGroup(group, reader);
            boolean expanded = openGroups.contains(groupKey);
            int[] tileColors = groupTileColors(s, groupKey);
            String label = resString("tools_group_" + groupKey,
                    MayaToolsLogic.plainToolFallback(groupKey));
            String countText = gc.isEmpty()
                    ? getString(R.string.maya_pt_group_empty)
                    : getString(R.string.maya_pt_group_on, gc.on, gc.total);

            LinearLayout groupCard = MayaLook.card(this, s, 12);
            groupCard.setPadding(MayaLook.dp(this, 16), MayaLook.dp(this, 12),
                    MayaLook.dp(this, 16), MayaLook.dp(this, 12));

            LinearLayout head = MayaLook.row(this, 12);
            head.setGravity(Gravity.CENTER_VERTICAL);
            head.setMinimumHeight(MayaLook.dp(this, 56));
            head.addView(MayaLook.iconTile(this, MayaToolsLogic.iconForGroup(groupKey),
                    44, tileColors[0], tileColors[1]));

            LinearLayout meta = MayaLook.column(this, 2);
            meta.addView(MayaLook.text(this, s, label, 17f, 700, s.p.ink), matchWrap());
            View bar = progressBar(s, gc);
            LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, MayaLook.dp(this, 8));
            barLp.topMargin = MayaLook.dp(this, 6);
            barLp.bottomMargin = MayaLook.dp(this, 2);
            meta.addView(bar, barLp);
            String extraOwn = (chat != null && countChatOwn(group) > 0)
                    ? " · " + getString(R.string.maya_pt_chat_own) : "";
            meta.addView(MayaLook.secondary(this, s, countText + extraOwn), matchWrap());
            head.addView(meta, weightWrap());

            View chevron = MayaLook.iconView(this, "next", 22, s.p.sub);
            chevron.setRotation(expanded ? 90f : 0f);
            head.addView(chevron);
            head.setClickable(true);
            head.setFocusable(true);
            head.setContentDescription(getString(expanded
                    ? R.string.maya_pt_group_collapse : R.string.maya_pt_group_expand, label, countText));
            head.setOnClickListener(v -> {
                if (!openGroups.remove(groupKey)) openGroups.add(groupKey);
                render();
            });
            groupCard.addView(head);

            if (expanded) {
                MayaToolsLogic.GroupNote gNote = MayaToolsLogic.groupNote(groupKey, browserReady);
                if (gNote == MayaToolsLogic.GroupNote.BROWSER_OFF) {
                    groupCard.addView(MayaLook.divider(this, s));
                    groupCard.addView(MayaLook.secondary(this, s,
                            getString(R.string.maya_pt_browser_off)), matchWrap());
                }
                for (int i = 1; i < group.length; i++) {
                    String tool = group[i];
                    if (tool == null || tool.trim().isEmpty()) continue;
                    groupCard.addView(MayaLook.divider(this, s));
                    groupCard.addView(buildToolRow(s, tool, helperReady, browserReady), matchWrap());
                }
                // Intentionally do NOT show Buddy's "Show codes in SMS" toggle here:
                // exposing one-time codes and PINs in SMS would weaken Maya's safety rules.
            }
            content.addView(groupCard);
        }

        TextView safetyNote = MayaLook.secondary(this, s, getString(R.string.maya_pt_safety_note));
        safetyNote.setPadding(MayaLook.dp(this, 4), MayaLook.dp(this, 4),
                MayaLook.dp(this, 4), MayaLook.dp(this, 8));
        content.addView(safetyNote);

        View root = MayaConnectedActivity.protectView(MayaLook.screen(this, s, content, null));
        setContentView(root);
        restoreScroll(root);
    }

    private View buildToolRow(MayaLook.Style s, String tool, boolean helperReady, boolean browserReady) {
        boolean isOn = ToolSwitch.on(this, tool, chat);
        boolean locked = !MayaToolsLogic.isSwitchInteractive(tool, ToolSwitch.LOCKED);
        boolean own = chat != null && chat.tools.containsKey(tool);

        String title = resString("tool_" + tool, MayaToolsLogic.plainToolFallback(tool));
        if (own) title = title + " · " + getString(R.string.maya_pt_chat_own);
        String info = resString("tool_" + tool + "_info", "");
        MayaToolsLogic.ToolNote note = MayaToolsLogic.toolNote(tool, isOn, ToolSwitch.LOCKED,
                helperReady, browserReady, Flavor.FDROID);
        String noteText = noteText(note);
        String sub = joinSub(info, noteText);

        LinearLayout block = MayaLook.column(this, 6);
        if (locked) {
            LinearLayout row = MayaLook.switchRow(this, s, title, sub, true, null);
            View sw = row.getChildAt(row.getChildCount() - 1);
            if (sw != null) sw.setAlpha(0.5f);
            row.setOnClickListener(v -> Toast.makeText(this,
                    R.string.maya_pt_locked_toast, Toast.LENGTH_SHORT).show());
            block.addView(row, matchWrap());
        } else {
            LinearLayout row = MayaLook.switchRow(this, s, title, sub, isOn, on -> {
                saveTool(tool, on);
            });
            block.addView(row, matchWrap());
        }

        // Direct links to existing Buddy screens where a tool depends on them.
        if (note == MayaToolsLogic.ToolNote.NEEDS_BACKGROUND_MODE
                || note == MayaToolsLogic.ToolNote.NEEDS_BACKGROUND_MODE_OFF
                || note == MayaToolsLogic.ToolNote.NEEDS_PHONE_COMMANDS_SWITCH) {
            block.addView(MayaLook.quietButton(this, s, getString(R.string.maya_pt_open_background),
                    v -> startActivity(new Intent(this, BackgroundActivity.class))), matchWrap());
        } else if (note == MayaToolsLogic.ToolNote.NEEDS_OTHER_DEVICES) {
            block.addView(MayaLook.quietButton(this, s, getString(R.string.maya_pt_open_computers),
                    v -> startActivity(new Intent(this, OtherDevicesActivity.class))), matchWrap());
        }
        return block;
    }

    private void saveTool(String tool, boolean on) {
        if (ToolSwitch.LOCKED.contains(tool)) {
            Toast.makeText(this, R.string.maya_pt_locked_toast, Toast.LENGTH_SHORT).show();
            render();
            return;
        }
        if (chat == null) {
            ToolSwitch.set(this, tool, on);
        } else {
            boolean defaultOn = ToolSwitch.on(this, tool);
            ChatHub.get(this).setTool(chat, tool, on == defaultOn ? null : on);
        }
        render();
    }

    private int countChatOwn(String[] group) {
        if (chat == null || group == null) return 0;
        int n = 0;
        for (int i = 1; i < group.length; i++) {
            if (chat.tools.containsKey(group[i])) n++;
        }
        return n;
    }

    private String noteText(MayaToolsLogic.ToolNote note) {
        switch (note) {
            case LOCKED_ALWAYS_ON: return getString(R.string.maya_pt_note_locked);
            case NEEDS_BACKGROUND_MODE: return getString(R.string.maya_pt_note_needs_bg);
            case NEEDS_BACKGROUND_MODE_OFF: return getString(R.string.maya_pt_note_needs_bg_off);
            case NEEDS_BROWSER_ON: return getString(R.string.maya_pt_note_needs_browser);
            case FDROID_NO_SELF_UPDATE: return getString(R.string.maya_pt_note_fdroid);
            case NEEDS_PHONE_COMMANDS_SWITCH: return getString(R.string.maya_pt_note_phone_commands);
            case NEEDS_LINUX_TOOLS: return getString(R.string.maya_pt_note_linux);
            case NEEDS_OTHER_DEVICES: return getString(R.string.maya_pt_note_computers);
            default: return "";
        }
    }

    private View progressBar(MayaLook.Style s, MayaToolsLogic.ToolCounts counts) {
        int height = MayaLook.dp(this, 8);
        FrameLayout track = new FrameLayout(this);
        GradientDrawable trackBg = new GradientDrawable();
        trackBg.setShape(GradientDrawable.RECTANGLE);
        trackBg.setColor(s.p.chip);
        trackBg.setCornerRadius(height / 2f);
        track.setBackground(trackBg);
        track.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);

        MayaToolsLogic.BarKind kind = MayaToolsLogic.barKind(counts);
        if (kind != MayaToolsLogic.BarKind.NONE) {
            int fillColor = kind == MayaToolsLogic.BarKind.ALL ? s.p.green : s.p.gold;
            final float fraction = Math.max(0f, Math.min(1f, counts.percent() / 100f));
            View fill = new View(this);
            GradientDrawable fillBg = new GradientDrawable();
            fillBg.setShape(GradientDrawable.RECTANGLE);
            fillBg.setColor(fillColor);
            fillBg.setCornerRadius(height / 2f);
            fill.setBackground(fillBg);
            track.addView(fill, new FrameLayout.LayoutParams(0, height));
            track.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
                int width = Math.max(0, r - l);
                int target = Math.round(width * fraction);
                ViewGroup.LayoutParams flp = fill.getLayoutParams();
                if (flp.width != target) {
                    flp.width = target;
                    fill.setLayoutParams(flp);
                }
            });
        }
        return track;
    }

    private int[] groupTileColors(MayaLook.Style s, String group) {
        switch (MayaToolsLogic.tileKindForGroup(group)) {
            case SCREEN: return new int[]{s.p.blueBg, s.p.blue};
            case APPS: return new int[]{s.p.greenBg, s.p.green};
            case INFO: return new int[]{s.p.goldBg, s.p.ink};
            case QUICK: return new int[]{s.p.goldBg, s.p.ink};
            case TALK: return new int[]{s.p.purpleBg, s.p.purple};
            case BROWSER: return new int[]{s.p.tealBg, s.p.teal};
            case SCHEDULE: return new int[]{s.p.purpleBg, s.p.purple};
            default: return new int[]{s.p.greenBg, s.p.green};
        }
    }

    private String resString(String name, String fallback) {
        int id = getResources().getIdentifier(name, "string", getPackageName());
        return id == 0 ? fallback : getString(id);
    }

    private static String joinSub(String a, String b) {
        if (a == null || a.trim().isEmpty()) return b == null ? "" : b.trim();
        if (b == null || b.trim().isEmpty()) return a.trim();
        return a.trim() + "\n" + b.trim();
    }

    private static LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
    }

    private static LinearLayout.LayoutParams weightWrap() {
        return new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
    }

    private void captureScroll() {
        View decor = getWindow() == null ? null : getWindow().getDecorView();
        ScrollView sv = findFirstScroll(decor);
        if (sv != null) scrollY = sv.getScrollY();
    }

    private void restoreScroll(View root) {
        final int y = scrollY;
        if (y <= 0) return;
        final ScrollView sv = findFirstScroll(root);
        if (sv != null) sv.post(() -> sv.scrollTo(0, y));
    }

    private static ScrollView findFirstScroll(View v) {
        if (v instanceof ScrollView) return (ScrollView) v;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                ScrollView found = findFirstScroll(g.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }
}
