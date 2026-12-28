package app.maya;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;

/**
 * Maya's Team screen ({@code Team} from the approved designs, piece N11).
 * Uses Buddy's {@link Team} presets, members and {@link ChatHub#startTeam} so the chat's team is
 * the same one the old sheet would have started.
 */
public class MayaTeamActivity extends Activity {
    private Team team;
    private boolean membersTouched;
    private int scrollY = 0;
    private AlertDialog activeDialog;
    private boolean startOpened;
    private String startedChatId;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (savedInstanceState != null) {
            scrollY = savedInstanceState.getInt("scroll_y", 0);
            membersTouched = savedInstanceState.getBoolean("touched", false);
            String json = savedInstanceState.getString("team");
            if (json != null) {
                try {
                    team = Team.of(new org.json.JSONObject(json));
                } catch (Exception ignored) {
                }
            }
        }
        if (team == null) team = initialTeam();
        if (!Background.setUp(this)) team.apps = Team.NONE; // same stored value as Buddy's team sheet
        render();
    }

    @Override
    protected void onResume() {
        super.onResume();
        // the leader row opens SetupActivity's agents page: show its new stored agent on return
        if (team == null) team = initialTeam();
        if (!Background.setUp(this)) team.apps = Team.NONE;
        render();
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt("scroll_y", captureScroll());
        out.putBoolean("touched", membersTouched);
        try {
            if (team != null) out.putString("team", team.json().toString());
        } catch (Exception ignored) {
        }
    }

    @Override
    protected void onDestroy() {
        if (activeDialog != null) {
            activeDialog.dismiss();
            activeDialog = null;
        }
        super.onDestroy();
    }

    private Team initialTeam() {
        ChatHub hub = ChatHub.get(this);
        Sessions.Session ses = hub == null ? null : hub.sessions.current;
        if (ses != null && ses.parent.isEmpty() && ses.team != null) return ses.team.copy();
        if (ses != null && ses.parent.isEmpty() && ses.lastTeam != null) return ses.lastTeam.copy();
        return Team.preset(this, Team.LEAD, teamAgent(false));
    }

    /** The agent for the team being built: the reused chat's agent, or the default for a new chat. */
    private String teamAgent(boolean existingTeamOnChat) {
        ChatHub hub = ChatHub.get(this);
        Sessions.Session ses = hub == null ? null : hub.sessions.current;
        boolean has = ses != null;
        boolean member = has && !ses.parent.isEmpty();
        boolean teamOn = has && ses.team != null;
        return MayaAdvancedLogic.teamAgent(has, member, teamOn, existingTeamOnChat,
                has ? ses.backend : null, Prefs.backend(this));
    }

    /** The agent shown as the leader: a copied team on the current chat keeps that chat's agent. */
    private String leaderAgent() {
        return teamAgent(true);
    }

    private void render() {
        Integer live = liveScroll();
        if (live != null) scrollY = live;
        MayaLook.Style s = MayaLook.style(this);
        MayaLook.apply(this);

        LinearLayout content = MayaLook.column(this, 16);
        int padH = MayaLook.dp(this, 20);
        content.setPadding(padH, MayaLook.dp(this, 28), padH, MayaLook.dp(this, 16));
        content.addView(MayaLook.topBar(this, s, getString(R.string.maya_team_title),
                getString(R.string.maya_back), v -> finish()));
        content.addView(MayaLook.heading(this, s, getString(R.string.maya_team_how), 26f));

        MayaAdvancedLogic.Shape selected = MayaAdvancedLogic.shapeOf(team.structure);
        LinearLayout choices = MayaLook.column(this, 8);
        MayaLook.applyChoiceGroup(choices, MayaAdvancedLogic.SHAPES.length, 1);
        for (int i = 0; i < MayaAdvancedLogic.SHAPES.length; i++) {
            final MayaAdvancedLogic.Shape shape = MayaAdvancedLogic.SHAPES[i];
            boolean on = shape == selected;
            View row = MayaLook.choiceRow(this, s,
                    getString(MayaAdvancedLogic.shapeTitleRes(shape)),
                    getString(MayaAdvancedLogic.shapeSubRes(shape)),
                    on, v -> setShape(shape));
            MayaLook.applyRadioChoice(row, on, i, 0);
            choices.addView(row, matchWrap());
        }
        content.addView(choices);

        content.addView(MayaLook.sectionTitle(this, s, getString(R.string.maya_team_helpers)));
        content.addView(helpersCard(s));
        content.addView(MayaLook.secondaryButton(this, s, getString(R.string.maya_team_add),
                "plus", v -> addHelper()));

        boolean enabled = MayaAdvancedLogic.startEnabled(team.members.size());
        android.widget.Button start = MayaLook.mainButton(this, s,
                getString(R.string.maya_team_start), v -> startTeam());
        start.setEnabled(enabled);
        start.setAlpha(enabled ? 1f : 0.5f);
        int hintRes = MayaAdvancedLogic.startHintRes(team.members.size());
        TextView why = hintRes == 0 ? null : MayaLook.secondary(this, s, getString(hintRes), 15f);
        View actions = MayaLook.actions(this, s, why, start);

        View root = MayaLook.screen(this, s, content, actions);
        setContentView(MayaProtectedDialog.protect(root));
        restoreScroll(root, scrollY);
    }

    private LinearLayout helpersCard(MayaLook.Style s) {
        String leaderName = Account.nameOf(leaderAgent());
        List<MayaAdvancedLogic.HelperRow> rows = MayaAdvancedLogic.helperRows(
                leaderName, getString(R.string.maya_team_leader_sub),
                MayaAdvancedLogic.membersOf(team));
        LinearLayout card = MayaLook.card(this, s, 10);
        boolean first = true;
        for (MayaAdvancedLogic.HelperRow row : rows) {
            if (!first) card.addView(MayaLook.divider(this, s), matchWrap());
            first = false;
            card.addView(helperRow(s, row), matchWrap());
        }
        return card;
    }

    private View helperRow(MayaLook.Style s, MayaAdvancedLogic.HelperRow row) {
        LinearLayout r = MayaLook.row(this, 14);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setMinimumHeight(MayaLook.dp(this, 56));
        int fill = row.leader ? s.p.blue : memberColor(s, row.colorIndex);
        r.addView(initialBadge(s, MayaAdvancedLogic.initial(row.name), fill));
        LinearLayout texts = MayaLook.column(this, 0);
        texts.addView(MayaLook.text(this, s, row.leader ? getString(R.string.maya_team_leader) : row.name,
                17f, 700, s.p.ink), matchWrap());
        String sub = row.leader ? getString(R.string.maya_team_leader_sub) : row.goal;
        if (sub != null && !sub.isEmpty()) {
            texts.addView(MayaLook.secondary(this, s, sub), matchWrap());
        }
        r.addView(texts, weightWrap());
        r.addView(MayaLook.iconView(this, "next", 22, s.p.sub));
        r.setClickable(true);
        r.setFocusable(true);
        String title = row.leader ? getString(R.string.maya_team_leader) : row.name;
        r.setContentDescription(sub == null || sub.isEmpty() ? title : title + ". " + sub);
        if (row.leader) {
            r.setOnClickListener(v -> MayaYouUi.openSetupPage(this, "agents"));
        } else {
            final String id = row.id;
            r.setOnClickListener(v -> editHelper(id));
        }
        return r;
    }

    private View initialBadge(MayaLook.Style s, String initial, int fill) {
        int min = MayaLook.dp(this, 44);
        FrameLayout f = new FrameLayout(this);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(fill);
        f.setBackground(bg);
        f.setMinimumWidth(min);
        f.setMinimumHeight(min);
        f.setPadding(MayaLook.dp(this, 10), MayaLook.dp(this, 6),
                MayaLook.dp(this, 10), MayaLook.dp(this, 6));
        int ink = Theme.luminance(fill) > 0.5 ? 0xFF1A1714 : 0xFFFFFFFF;
        TextView t = MayaLook.text(this, s, initial, 18f, 700, ink);
        t.setGravity(Gravity.CENTER);
        t.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        f.addView(t, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        f.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        f.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return f;
    }

    private int memberColor(MayaLook.Style s, int index) {
        int[] palette = {s.p.green, s.p.orange, s.p.purple, s.p.teal, s.p.blue, s.p.gold};
        if (index < 0) return s.p.blue;
        return palette[Math.floorMod(index, palette.length)];
    }

    private void setShape(MayaAdvancedLogic.Shape shape) {
        String next = MayaAdvancedLogic.structureOf(shape);
        if (next.equals(team.structure)) return;
        if (MayaAdvancedLogic.replacePresetMembers(membersTouched)) {
            Team old = team;
            Team n = Team.preset(this, next, teamAgent(false));
            n.workspace = old.workspace;
            n.apps = old.apps;
            n.rules = old.rules;
            // a hand-off the user chose stays; the old shape's own default follows the new shape
            if (!old.handoff.isEmpty() && !old.handoff.equals(Team.handoffs(old.structure)[0])) n.handoff = old.handoff;
            team = n;
        } else {
            if (team.handoff.isEmpty() || team.handoff.equals(Team.handoffs(team.structure)[0])) {
                team.handoff = Team.handoffs(next)[0];
            }
            team.structure = next;
        }
        render();
    }

    private void addHelper() {
        String agent = teamAgent(false);
        team.add(Team.nextName(this, team), agent, "", "");
        membersTouched = true;
        render();
    }

    private void editHelper(String id) {
        final Team.Member m = team.byId(id);
        if (m == null) return;
        MayaLook.Style s = MayaLook.style(this);
        LinearLayout body = MayaLook.column(this, 12);
        body.setPadding(MayaLook.dp(this, 8), MayaLook.dp(this, 8), MayaLook.dp(this, 8), MayaLook.dp(this, 8));
        final EditText name = field(s, getString(R.string.maya_team_helper_name), m.name);
        final EditText goal = field(s, getString(R.string.maya_team_helper_goal), m.goal);
        body.addView(name, matchWrap());
        body.addView(goal, matchWrap());

        if (activeDialog != null) activeDialog.dismiss();
        AlertDialog dialog = MayaDialog.builder(this, s)
                .setTitle(R.string.maya_team_edit_title)
                .setView(body)
                .setPositiveButton(R.string.maya_team_helper_save, null)
                .setNegativeButton(R.string.maya_back, null)
                .setNeutralButton(R.string.maya_team_helper_remove, (d, w) -> {
                    team.members.remove(m);
                    membersTouched = true;
                    render();
                })
                .create();
        activeDialog = dialog;
        dialog.setOnDismissListener(d -> {
            if (activeDialog == dialog) activeDialog = null;
        });
        MayaProtectedDialog.show(dialog, body, false, () -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String next = MayaAdvancedLogic.trimmedName(name.getText().toString());
            if (next.isEmpty()) {
                Toast.makeText(this, R.string.maya_team_name_empty, Toast.LENGTH_SHORT).show();
                return;
            }
            if (MayaAdvancedLogic.nameTaken(next, m.id, MayaAdvancedLogic.membersOf(team))) {
                Toast.makeText(this, R.string.maya_team_name_taken, Toast.LENGTH_SHORT).show();
                return;
            }
            m.name = next;
            m.goal = goal.getText() == null ? "" : goal.getText().toString().trim();
            membersTouched = true;
            dialog.dismiss();
            render();
        }));
    }

    private EditText field(MayaLook.Style s, String hint, String value) {
        return MayaLook.input(this, s, hint, value, 3);
    }

    private void startTeam() {
        if (!MayaAdvancedLogic.startEnabled(team.members.size())) return;
        if (startOpened && startedChatId != null) {
            openChat(startedChatId);
            return;
        }
        ChatHub hub = ChatHub.get(this);
        if (hub == null) {
            Toast.makeText(this, R.string.maya_team_start_failed, Toast.LENGTH_LONG).show();
            return;
        }
        Sessions.Session ses = hub.sessions.current;
        boolean member = ses != null && !ses.parent.isEmpty();
        boolean teamOn = ses != null && ses.team != null;
        if (MayaAdvancedLogic.needsNewChat(ses != null, member, teamOn)) {
            ses = hub.sessions.create(Prefs.backend(this));
        }
        if (ses == null) {
            Toast.makeText(this, R.string.maya_team_start_failed, Toast.LENGTH_LONG).show();
            return;
        }
        Team ready = team.copy();
        if (!Background.setUp(this)) ready.apps = Team.NONE; // same stored value as Buddy's team sheet
        for (Team.Member m : ready.members) m.helper = false;
        String err = hub.startTeam(ses, ready);
        if (err != null) {
            Toast.makeText(this, err, Toast.LENGTH_LONG).show();
            return;
        }
        startOpened = true;
        startedChatId = ses.id;
        openChat(ses.id);
    }

    private void openChat(String chatId) {
        startActivity(new Intent(this, ChatActivity.class).putExtra("id", chatId));
        finish();
    }

    private int captureScroll() {
        Integer y = liveScroll();
        return y == null ? scrollY : y;
    }

    private Integer liveScroll() {
        View decor = getWindow() == null ? null : getWindow().getDecorView();
        ScrollView sv = findFirstScroll(decor);
        return sv == null ? null : sv.getScrollY();
    }

    private static void restoreScroll(View root, int y) {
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

    private static LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
    }

    private static LinearLayout.LayoutParams weightWrap() {
        return new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
    }
}
