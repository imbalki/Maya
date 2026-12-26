package app.maya;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.Assert.*;

public class OpenRouterModelsTest {
    private static JSONObject model(String id, String[] inputs, String[] params, String prompt, String completion)
            throws Exception {
        JSONObject arch = new JSONObject().put("input_modalities", new JSONArray(Arrays.asList(inputs)));
        JSONObject pricing = new JSONObject().put("prompt", prompt).put("completion", completion);
        return new JSONObject().put("id", id).put("name", id)
                .put("architecture", arch).put("supported_parameters", new JSONArray(Arrays.asList(params)))
                .put("pricing", pricing);
    }

    private static JSONObject stored(JSONObject listEntry) throws Exception {
        JSONObject out = new JSONObject().put("id", listEntry.getString("id"));
        OpenRouterModels.readCapabilities(listEntry, out);
        return out;
    }

    @Test
    public void parsesPictureAndToolCapabilitiesFromOpenRouterList() throws Exception {
        org.json.JSONArray parsed = Relay.parseModels("{\"data\":["
                + "{\"id\":\"~z-ai/glm-latest:free\",\"name\":\"GLM Latest (free)\","
                + "\"architecture\":{\"input_modalities\":[\"text\"]},"
                + "\"supported_parameters\":[\"tools\",\"temperature\"],"
                + "\"pricing\":{\"prompt\":\"0\",\"completion\":\"0\"}},"
                + "{\"id\":\"nvidia/nemotron-3.5-super-vl:free\",\"name\":\"Nemotron free\","
                + "\"architecture\":{\"input_modalities\":[\"text\",\"image\"]},"
                + "\"supported_parameters\":[\"tools\"],"
                + "\"pricing\":{\"prompt\":\"0\",\"completion\":\"0\"}},"
                + "{\"id\":\"paid/vision\",\"name\":\"Paid Vision\","
                + "\"architecture\":{\"input_modalities\":[\"text\",\"image\"]},"
                + "\"supported_parameters\":[\"tools\"],"
                + "\"pricing\":{\"prompt\":\"0.000001\",\"completion\":\"0.000002\"}}"
                + "]}", false);
        assertEquals(3, parsed.length());
        JSONObject bad = parsed.getJSONObject(0);
        assertTrue(bad.optBoolean("caps"));
        assertFalse(OpenRouterModels.seesPictures(bad));
        assertTrue(OpenRouterModels.usesTools(bad));
        assertTrue(OpenRouterModels.isFree(bad));
        assertFalse(OpenRouterModels.isSafeDefault(bad));

        JSONObject good = parsed.getJSONObject(1);
        assertTrue(OpenRouterModels.seesPictures(good));
        assertTrue(OpenRouterModels.usesTools(good));
        assertTrue(OpenRouterModels.isFree(good));
        assertTrue(OpenRouterModels.isSafeDefault(good));

        JSONObject paid = parsed.getJSONObject(2);
        assertTrue(OpenRouterModels.seesPictures(paid));
        assertFalse(OpenRouterModels.isFree(paid));
        assertFalse(OpenRouterModels.isSafeDefault(paid));
    }

    @Test
    public void defaultPickSkipsBlindPaidAndDataKeepingModels() throws Exception {
        JSONArray offered = new JSONArray(Arrays.asList(
                stored(model("~z-ai/glm-latest:free", new String[]{"text"}, new String[]{"tools"}, "0", "0")),
                stored(model("free/paid", new String[]{"text", "image"}, new String[]{"tools"}, "0.1", "0.2")),
                stored(model("free/keeps-data", new String[]{"text", "image"}, new String[]{"tools"}, "0", "0"))
                        .put("keepsData", true),
                stored(model("free/no-tools", new String[]{"text", "image"}, new String[]{"temperature"}, "0", "0")),
                stored(model("free/good", new String[]{"text", "image"}, new String[]{"tools"}, "0", "0"))));
        java.util.List<String> chat = Arrays.asList("~z-ai/glm-latest:free", "free/paid", "free/keeps-data",
                "free/no-tools", "free/good");
        assertEquals("free/good", OpenRouterModels.pickDefault(offered, chat));
    }

    @Test
    public void defaultPickReturnsEmptyRatherThanAnUnsafeModel() throws Exception {
        JSONArray offered = new JSONArray(Arrays.asList(
                stored(model("free/blind", new String[]{"text"}, new String[]{"tools"}, "0", "0")),
                stored(model("paid/good", new String[]{"text", "image"}, new String[]{"tools"}, "1", "1"))));
        assertEquals("", OpenRouterModels.pickDefault(offered,
                Arrays.asList("free/blind", "paid/good")));
        assertEquals("", OpenRouterModels.pickDefault(null, Collections.singletonList("x")));
    }

    @Test
    public void providerDefaultUsesSafeOpenRouterPick() throws Exception {
        Providers.P p = new Providers.P("openrouter-1");
        p.name = "OpenRouter";
        p.anthropic = "https://openrouter.ai/api";
        p.openai = "https://openrouter.ai/api/v1";
        org.json.JSONArray models = Relay.parseModels("{\"data\":["
                + "{\"id\":\"~z-ai/glm-latest:free\",\"architecture\":{\"input_modalities\":[\"text\"]},"
                + "\"supported_parameters\":[\"tools\"],\"pricing\":{\"prompt\":\"0\",\"completion\":\"0\"}},"
                + "{\"id\":\"free/vision\",\"architecture\":{\"input_modalities\":[\"text\",\"image\"]},"
                + "\"supported_parameters\":[\"tools\"],\"pricing\":{\"prompt\":\"0\",\"completion\":\"0\"}}"
                + "]}", false);
        p.models = models;
        assertEquals("free/vision", p.defaultModel());
    }

    @Test
    public void noPictureErrorsAreRecognisedInPlainErrorText() {
        assertTrue(OpenRouterModels.isNoPictureError("AI.Error: No endpoints found that support image input"));
        assertTrue(OpenRouterModels.isNoPictureError("No endpoints found that support image input"));
        assertTrue(OpenRouterModels.isNoPictureError("model does not support image input"));
        assertFalse(OpenRouterModels.isNoPictureError("No endpoints found for qwen/qwen3-coder:free."));
        assertFalse(OpenRouterModels.isNoPictureError("rate limit"));
        assertFalse(OpenRouterModels.isNoPictureError(null));
    }
}
