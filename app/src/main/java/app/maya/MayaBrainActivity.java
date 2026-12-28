package app.maya;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Maya's brain (N7 Brain): what new chats use now, with the ways to choose a model or connect an account. */
public class MayaBrainActivity extends Activity {
    private int scrollY = 0;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (state != null) scrollY = state.getInt("scroll_y", 0);
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt("scroll_y", MayaYouUi.scrollY(this));
    }

    @Override
    protected void onResume() {
        super.onResume();
        render();
    }

    private MayaYouLogic.BrainState brainState() {
        String backend = Prefs.backend(this);
        boolean openCode = "opencode".equals(backend);
        boolean installed = SetupState.signedIn(this, backend);
        String effective = Models.agentDefault(backend);
        boolean blocked = OpenRouterSetup.on(this) && OpenRouterSetup.refusalFor(true, backend, effective);
        boolean ownAccount = openCode && (Prefs.opencodeAccount(this) || Prefs.opencodeGo(this));
        boolean modelEmpty = effective == null || effective.trim().isEmpty();
        boolean freeModel = !modelEmpty && Models.freeZen(effective);
        String label;
        if (modelEmpty) label = openCode ? getString(R.string.models_default) : Account.nameOf(backend);
        else label = Models.label(backend, effective);
        return MayaYouLogic.brain(installed, openCode, blocked, ownAccount, modelEmpty, freeModel, label);
    }

    private void render() {
        Integer live = MayaYouUi.liveScroll(this);
        if (live != null) scrollY = live;
        MayaLook.Style s = MayaLook.style(this);
        MayaLook.apply(this);

        LinearLayout content = MayaLook.column(this, 16);
        int padH = MayaLook.dp(this, 20);
        content.setPadding(padH, MayaLook.dp(this, 28), padH, MayaLook.dp(this, 16));
        content.addView(MayaLook.topBar(this, s, getString(R.string.maya_brain_title),
                getString(R.string.maya_back), v -> finish()));

        MayaYouLogic.BrainState brain = brainState();
        String title, sub;
        if (brain.kind == MayaYouLogic.Brain.FREE_AI) {
            title = getString(R.string.maya_brain_using_free);
            sub = getString(R.string.maya_brain_no_account);
        } else if (brain.kind == MayaYouLogic.Brain.MODEL) {
            title = getString(R.string.maya_brain_using_model, brain.detail);
            sub = getString(R.string.maya_brain_model_sub);
        } else {
            title = getString(R.string.maya_brain_not_set);
            sub = getString(R.string.maya_brain_not_set_sub);
        }
        LinearLayout status = MayaLook.row(this, 14);
        status.setGravity(Gravity.CENTER_VERTICAL);
        status.setPadding(MayaLook.dp(this, 16), MayaLook.dp(this, 14),
                MayaLook.dp(this, 16), MayaLook.dp(this, 14));
        status.setBackground(MayaLook.pill(this, s.p.gold, 0, 24));
        status.addView(MayaLook.birdie(this, 70, MayaLook.POSE_HAPPY));
        LinearLayout words = MayaLook.column(this, 2);
        TextView titleView = MayaLook.heading(this, s, title, 21);
        titleView.setTextColor(s.p.onGold);
        words.addView(titleView);
        words.addView(MayaLook.text(this, s, sub, 17f, 500, s.p.onGold));
        status.addView(words, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        content.addView(status);

        LinearLayout rows = MayaLook.listCard(this, s);
        rows.addView(row(s, "spark", R.string.maya_brain_choose, R.string.maya_brain_choose_sub,
                v -> startActivity(new Intent(this, MayaModelsActivity.class))));
        rows.addView(MayaLook.divider(this, s));
        rows.addView(row(s, "plus", R.string.maya_brain_own, R.string.maya_brain_own_sub,
                v -> startActivity(new Intent(this, MayaAccountsActivity.class))));
        rows.addView(MayaLook.divider(this, s));
        rows.addView(row(s, "user", R.string.maya_brain_accounts, R.string.maya_brain_accounts_sub,
                v -> startActivity(new Intent(this, MayaAccountsActivity.class))));
        rows.addView(MayaLook.divider(this, s));
        rows.addView(row(s, "disk", R.string.maya_brain_phone, R.string.maya_brain_phone_sub,
                v -> startActivity(new Intent(this, OnPhoneActivity.class))));
        rows.addView(MayaLook.divider(this, s));
        rows.addView(row(s, "gear", R.string.maya_brain_more, R.string.maya_brain_more_sub,
                v -> MayaYouUi.openSetupPage(this, "agents")));
        content.addView(rows);

        content.addView(MayaLook.secondary(this, s, getString(R.string.maya_brain_footer), 17f));

        View root = MayaLook.screen(this, s, content, null);
        setContentView(root);
        MayaYouUi.restoreScroll(root, scrollY);
    }

    private View row(MayaLook.Style s, String icon, int title, int sub, View.OnClickListener click) {
        return MayaLook.listRow(this, s, icon, s.p.blueBg, s.p.blue,
                getString(title), getString(sub), true, click);
    }
}
