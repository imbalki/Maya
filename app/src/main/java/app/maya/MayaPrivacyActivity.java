package app.maya;

import android.app.Activity;
import android.os.Bundle;
import android.view.View;
import android.widget.LinearLayout;

import java.util.List;

/**
 * Maya's one-screen privacy note (N4, {@code Privacy} from the approved designs and plan.md section 8,
 * "What the privacy note will say"). English only for now.
 */
public class MayaPrivacyActivity extends Activity {
    private int scrollY = 0;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (state != null) scrollY = state.getInt("scroll_y", 0);
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt("scroll_y", scrollY);
    }

    @Override
    protected void onStart() {
        super.onStart();
        render();
    }

    private void render() {
        scrollY = MayaYouUi.scrollY(this);
        MayaLook.Style s = MayaLook.style(this);
        MayaLook.apply(this);

        LinearLayout content = MayaLook.column(this, 16);
        int padH = MayaLook.dp(this, 20);
        content.setPadding(padH, MayaLook.dp(this, 28), padH, MayaLook.dp(this, 16));
        content.addView(MayaLook.topBar(this, s, getString(R.string.maya_privacy_title),
                getString(R.string.maya_back), v -> finish()));

        LinearLayout card = MayaLook.card(this, s, 12);
        List<MayaYouLogic.PrivacyRow> rows = MayaYouLogic.privacyRows();
        boolean first = true;
        for (MayaYouLogic.PrivacyRow row : rows) {
            if (!first) card.addView(MayaLook.divider(this, s));
            first = false;
            card.addView(privacyRow(s, row));
        }
        content.addView(card);

        View actions = MayaLook.actions(this, s,
                MayaLook.mainButton(this, s, getString(R.string.maya_done), v -> finish()));
        View root = MayaLook.screen(this, s, content, actions);
        setContentView(root);
        MayaYouUi.restoreScroll(root, scrollY);
    }

    private View privacyRow(MayaLook.Style s, MayaYouLogic.PrivacyRow row) {
        String icon, title, body;
        int tileBg, tileFg;
        switch (row) {
            case AI:
                icon = "spark";
                title = getString(R.string.maya_privacy_ai_title);
                body = aiBody();
                tileBg = s.p.blueBg;
                tileFg = s.p.blue;
                break;
            case SPEECH:
                icon = "mic";
                title = getString(R.string.maya_privacy_speech_title);
                body = speechBody();
                tileBg = s.p.blueBg;
                tileFg = s.p.blue;
                break;
            case DOWNLOADS:
                icon = "globe";
                title = getString(R.string.maya_privacy_downloads_title);
                body = getString(R.string.maya_privacy_downloads_body);
                tileBg = s.p.blueBg;
                tileFg = s.p.blue;
                break;
            case MAKERS:
                icon = "user";
                title = getString(R.string.maya_privacy_makers_title);
                body = getString(R.string.maya_privacy_makers_body);
                tileBg = s.p.blueBg;
                tileFg = s.p.blue;
                break;
            case PHONE:
            default:
                icon = "lock";
                title = getString(R.string.maya_privacy_phone_title);
                body = getString(R.string.maya_privacy_phone_body);
                tileBg = s.p.greenBg;
                tileFg = s.p.green;
                break;
        }
        return MayaLook.listRow(this, s, icon, tileBg, tileFg, title, body, false, null);
    }

    /** The AI row, from the same real state as Maya's brain on the You screen (name it only when it is known). */
    private String aiBody() {
        String backend = Prefs.backend(this);
        boolean openCode = "opencode".equals(backend);
        String effective = Models.agentDefault(backend);
        boolean blocked = OpenRouterSetup.refusalFor(OpenRouterSetup.on(this), backend, effective);
        boolean ownAccount = openCode && (Prefs.opencodeAccount(this) || Prefs.opencodeGo(this));
        boolean modelEmpty = effective == null || effective.trim().isEmpty();
        boolean freeModel = !modelEmpty && Models.freeZen(effective);
        Providers.P service = Providers.of(effective);
        MayaYouLogic.AiInUse ai = MayaYouLogic.aiInUse(SetupState.signedIn(this, backend), openCode, blocked,
                ownAccount, modelEmpty, freeModel, service == null ? "" : service.name, Account.nameOf(backend));
        String goes;
        switch (ai.use) {
            case SERVICE: goes = getString(R.string.maya_privacy_ai_goes_service, ai.name); break;
            case AGENT: goes = getString(R.string.maya_privacy_ai_goes_agent, ai.name); break;
            case FREE_OPENCODE: goes = getString(R.string.maya_privacy_ai_goes_free); break;
            default: goes = getString(R.string.maya_privacy_ai_unknown); break;
        }
        String rules = MayaYouLogic.rulesNote(Prefs.rulesOn(this) && SetupState.rulesWanted(this))
                == MayaYouLogic.AiRulesNote.HAS_RULES
                ? getString(R.string.maya_privacy_ai_rules_made)
                : getString(R.string.maya_privacy_ai_rules_if);
        return getString(R.string.maya_privacy_ai_body,
                getString(R.string.maya_privacy_ai_lead), goes, rules,
                getString(R.string.maya_privacy_ai_free_note));
    }

    /** The speech row, from the real voice and speech settings; listening and speaking may differ. */
    private String speechBody() {
        String lang = Prefs.voiceLang(this);
        MayaYouLogic.SpeechService listen = MayaYouLogic.listenService(Prefs.voiceEngine(this),
                ClaudeDictation.supports(lang), Parakeet.supports(lang));
        MayaYouLogic.SpeechService speak = MayaYouLogic.speakService(Prefs.speechEngine(this),
                SetupState.planSignedIn(this, "codex"), ElevenLabs.signedIn(this));
        if (MayaYouLogic.speechNote(listen, speak) == MayaYouLogic.SpeechNote.SAME) {
            return getString(R.string.maya_privacy_speech_same, speechPhrase(listen));
        }
        return getString(R.string.maya_privacy_speech_differ, speechPhrase(listen), speechPhrase(speak));
    }

    private String speechPhrase(MayaYouLogic.SpeechService service) {
        switch (service) {
            case PHONE: return getString(R.string.maya_privacy_speech_service_phone);
            case ON_PHONE_MODEL: return getString(R.string.maya_privacy_speech_service_on_phone_model);
            case CLAUDE: return getString(R.string.maya_privacy_speech_service_claude);
            case CHATGPT: return getString(R.string.maya_privacy_speech_service_chatgpt);
            case ELEVENLABS: return getString(R.string.maya_privacy_speech_service_elevenlabs);
            default: return getString(R.string.maya_privacy_speech_service_unknown);
        }
    }
}
