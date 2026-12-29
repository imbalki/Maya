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
        out.putInt("scroll_y", MayaYouUi.scrollY(this));
    }

    @Override
    protected void onStart() {
        super.onStart();
        render();
    }

    private void render() {
        Integer live = MayaYouUi.liveScroll(this);
        if (live != null) scrollY = live;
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

    /**
     * The AI row (review finding 3): the lead sentence says each chat sends to the AI chosen in that chat, so the
     * note no longer claims one recipient for every chat. Only new chats are named, from the same real state Maya's
     * brain shows, and only when it is known; Auto is described when at least one free route is ready.
     */
    private String aiBody() {
        String backend = Prefs.backend(this);
        boolean openCode = "opencode".equals(backend);
        String effective = Models.agentDefault(backend);
        boolean blocked = OpenRouterSetup.on(this) && OpenRouterSetup.refusalFor(true, backend, effective);
        boolean modelEmpty = effective == null || effective.trim().isEmpty();
        // a model of another provider connected in OpenCode does not go to the person's OpenCode account
        boolean ownAccount = openCode && (Prefs.opencodeAccount(this) || Prefs.opencodeGo(this))
                && (modelEmpty || MayaYouLogic.openCodeRunsModel(effective));
        boolean freeModel = !modelEmpty && Models.freeZen(effective);
        Providers.P p = Providers.of(effective);
        MayaYouLogic.AiPlace place = placeOf(p);
        // a model on this phone is named by its model, a service or own server by the service's own name
        String serviceName = p == null ? "" : place == MayaYouLogic.AiPlace.ON_PHONE
                ? Models.readable(Providers.model(effective)) : p.name;
        MayaYouLogic.AiInUse ai = MayaYouLogic.newChatAi(SetupState.signedIn(this, backend), openCode, blocked,
                ownAccount, modelEmpty, freeModel, serviceName, Account.nameOf(backend), place);
        StringBuilder b = new StringBuilder();
        b.append(getString(R.string.maya_privacy_ai_lead));
        if (ai.use != MayaYouLogic.AiUse.UNKNOWN) {
            b.append(' ').append(getString(R.string.maya_privacy_ai_new, newChatPhrase(ai)));
        }
        b.append(' ').append(goesSentence(ai));
        if (MayaYouLogic.autoNoteApplies(Auto.anyReady(this))) {
            b.append(' ').append(getString(R.string.maya_privacy_ai_auto));
        }
        b.append(' ').append(getString(MayaYouLogic.rulesNote(Prefs.rulesOn(this) && SetupState.rulesWanted(this))
                == MayaYouLogic.AiRulesNote.HAS_RULES
                ? R.string.maya_privacy_ai_rules_made : R.string.maya_privacy_ai_rules_if));
        b.append(' ').append(getString(R.string.maya_privacy_ai_free_note));
        b.append(' ').append(getString(R.string.maya_privacy_ai_web_search));
        return b.toString();
    }

    /** Where the new chat's model runs, chosen by MayaYouLogic from the service's addresses (point 9). */
    private MayaYouLogic.AiPlace placeOf(Providers.P p) {
        if (p == null) return MayaYouLogic.AiPlace.UNKNOWN;
        return MayaYouLogic.placeOfAddress(p.anthropic, p.openai, OnPhone.ID.equals(p.id));
    }

    private String newChatPhrase(MayaYouLogic.AiInUse ai) {
        switch (ai.use) {
            case ON_PHONE: return ai.name.isEmpty() ? getString(R.string.maya_privacy_ai_nc_phone) : ai.name;
            case OWN_NETWORK: return ai.name.isEmpty() ? getString(R.string.maya_privacy_ai_nc_own) : ai.name;
            case FREE_OPENCODE: return getString(R.string.maya_privacy_ai_nc_free);
            default: return ai.name;
        }
    }

    private String goesSentence(MayaYouLogic.AiInUse ai) {
        switch (ai.use) {
            case SERVICE: return getString(R.string.maya_privacy_ai_goes_service, ai.name);
            case OPENCODE_ACCOUNT: return getString(R.string.maya_privacy_ai_goes_opencode);
            case AGENT:
                if (ai.receiver.isEmpty()) return getString(R.string.maya_privacy_ai_unknown);
                return ai.passesOn ? getString(R.string.maya_privacy_ai_goes_service, ai.receiver)
                        : getString(R.string.maya_privacy_ai_goes_agent, ai.receiver);
            case FREE_OPENCODE: return getString(R.string.maya_privacy_ai_goes_free);
            case ON_PHONE: return getString(R.string.maya_privacy_ai_stays_phone);
            case OWN_NETWORK: return getString(R.string.maya_privacy_ai_own_server);
            default: return getString(R.string.maya_privacy_ai_unknown);
        }
    }

    /**
     * The speech row (review finding 2): the ordinary sentence from the voice and speech settings, plus the
     * live-voice sentence (ChatGPT, or the phone's own voice: a choice of its own),
     * plus the fallback sentence when the service that reads replies can fail to the phone's own voice.
     */
    private String speechBody() {
        String lang = Prefs.voiceLang(this);
        boolean codexSignedIn = SetupState.planSignedIn(this, "codex");
        MayaYouLogic.SpeechService listen = MayaYouLogic.listenService(Prefs.voiceEngine(this),
                ClaudeDictation.supports(lang), Parakeet.supports(lang),
                SetupState.planSignedIn(this, "claude"), codexSignedIn, Parakeet.downloaded(this));
        MayaYouLogic.SpeechService speak = MayaYouLogic.speakService(Prefs.speechEngine(this),
                codexSignedIn, ElevenLabs.signedIn(this));
        StringBuilder b = new StringBuilder();
        if (MayaYouLogic.speechNote(listen, speak) == MayaYouLogic.SpeechNote.LISTEN_NOT_READY) {
            b.append(getString(listen == MayaYouLogic.SpeechService.NEEDS_SIGN_IN
                    ? R.string.maya_privacy_speech_listen_sign_in
                    : R.string.maya_privacy_speech_listen_download));
            b.append(' ').append(getString(R.string.maya_privacy_speech_speak_only, speechPhrase(speak)));
        } else if (MayaYouLogic.speechNote(listen, speak) == MayaYouLogic.SpeechNote.SAME) {
            b.append(getString(R.string.maya_privacy_speech_same, speechPhrase(listen)));
        } else {
            b.append(getString(R.string.maya_privacy_speech_differ, speechPhrase(listen), speechPhrase(speak)));
        }
        b.append(' ').append(getString(MayaYouLogic.liveVoiceUsesChatGpt(Prefs.liveVoice(this), codexSignedIn)
                ? R.string.maya_privacy_speech_live : R.string.maya_live_privacy_phone));
        if (MayaYouLogic.speakFallsBack(speak)) {
            b.append(' ').append(getString(R.string.maya_privacy_speech_fallback));
        }
        return b.toString();
    }

    private String speechPhrase(MayaYouLogic.SpeechService service) {
        switch (service) {
            case PHONE: return getString(R.string.maya_privacy_speech_service_phone);
            case ON_PHONE_MODEL: return getString(R.string.maya_privacy_speech_service_on_phone_model);
            case CLAUDE: return getString(R.string.maya_privacy_speech_service_claude);
            case CHATGPT: return getString(R.string.maya_privacy_speech_service_chatgpt);
            case ELEVENLABS: return getString(R.string.maya_privacy_speech_service_elevenlabs);
            case GRACE: return getString(R.string.maya_privacy_speech_service_grace);
            default: return getString(R.string.maya_privacy_speech_service_unknown);
        }
    }
}
