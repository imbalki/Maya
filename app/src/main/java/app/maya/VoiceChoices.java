package app.maya;

import android.content.Context;

import java.util.ArrayList;

/** The voices for replies as the settings pages offer them. */
final class VoiceChoices {
    private VoiceChoices() {
    }

    /** {value, label} of each voice; Grace only in a build that carries it. */
    static String[][] output(Context c) {
        ArrayList<String[]> out = new ArrayList<>();
        if (GraceSpeech.available(c)) out.add(new String[]{"grace", c.getString(R.string.maya_voice_grace)});
        out.add(new String[]{"phone", c.getString(R.string.maya_voice_phone)});
        out.add(new String[]{"chatgpt", "ChatGPT"});
        out.add(new String[]{"elevenlabs", "ElevenLabs"});
        return out.toArray(new String[0][]);
    }

    /** The sentence under the choice; for Grace switched off after failures, that. */
    static int info(String engine) {
        if ("grace".equals(engine))
            return GraceSpeech.off() ? R.string.maya_voice_grace_failed : R.string.setup_voice_output_grace;
        if ("chatgpt".equals(engine)) return R.string.setup_voice_output_chatgpt;
        if ("elevenlabs".equals(engine)) return R.string.setup_voice_output_elevenlabs;
        return R.string.setup_voice_output_phone;
    }

    /** Nothing Maya reads leaves the app for another service. */
    static boolean onPhone(String engine) {
        return "phone".equals(engine) || "grace".equals(engine);
    }

    /** Lets the voice on this phone that was just picked be heard. (Grace reads English only.) */
    static void sample(Context c, String engine) {
        if (!onPhone(engine)) return;
        Voice.stopSpeaking();
        Voice.speak(c, c.getString("grace".equals(engine) ? R.string.maya_voice_grace_sample : R.string.setup_voice_sample));
    }
}
