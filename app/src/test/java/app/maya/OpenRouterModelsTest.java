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
    public void savedDefaultIsRepairedFromAutoPickButNeverFromHandPick() throws Exception {
        JSONObject blind = stored(model("~z-ai/glm-latest:free", new String[]{"text"}, new String[]{"tools"}, "0", "0"));
        JSONObject noTools = stored(model("free/no-tools", new String[]{"text", "image"}, new String[]{"temperature"}, "0", "0"));
        JSONObject good = stored(model("free/good", new String[]{"text", "image"}, new String[]{"tools"}, "0", "0"));
        JSONObject goodOld = stored(model("free/older-good", new String[]{"text", "image"}, new String[]{"tools"}, "0", "0"));
        JSONArray offered = new JSONArray(Arrays.asList(blind, noTools, good, goodOld));
        java.util.List<String> chat = Arrays.asList("~z-ai/glm-latest:free", "free/no-tools", "free/good", "free/older-good");

        // An older build's auto-picked saved default (blind) follows the provider's repaired model.
        assertEquals("free/older-good", OpenRouterModels.repairSavedDefault(
                "~z-ai/glm-latest:free", blind, false, "free/older-good", goodOld, offered, chat));
        // If the provider has no repaired model yet, pick a safe free one.
        assertEquals("free/good", OpenRouterModels.repairSavedDefault(
                "free/no-tools", noTools, false, "free/no-tools", noTools, offered, chat));
        // A model the person picked by hand is not replaced by itself.
        assertEquals("~z-ai/glm-latest:free", OpenRouterModels.repairSavedDefault(
                "~z-ai/glm-latest:free", blind, true, "free/older-good", goodOld, offered, chat));
        // A suitable saved model stays; a model with no capability facts is not guessed about.
        assertEquals("free/good", OpenRouterModels.repairSavedDefault(
                "free/good", good, false, "free/older-good", goodOld, offered, chat));
        JSONObject unknown = new JSONObject().put("id", "free/unknown").put("name", "Unknown");
        assertEquals("free/unknown", OpenRouterModels.repairSavedDefault(
                "free/unknown", unknown, false, "free/older-good", goodOld,
                new JSONArray(Arrays.asList(unknown, goodOld)), Arrays.asList("free/unknown", "free/older-good")));
        // Never substitutes the same blind model, and keeps the saved one when nothing safe is offered.
        assertEquals("free/no-tools", OpenRouterModels.repairSavedDefault(
                "free/no-tools", noTools, false, "free/no-tools", noTools,
                new JSONArray(Collections.singletonList(noTools)), Collections.singletonList("free/no-tools")));
    }

    @Test
    public void handChosenPaidDefaultIsNeverReplacedAndAutoDefaultStaysFree() throws Exception {
        JSONObject deepseek = stored(model("deepseek/deepseek-v4.1-flash-1214",
                new String[]{"text", "image"}, new String[]{"tools"}, "0.000001", "0.000002"));
        JSONObject blind = stored(model("~z-ai/glm-latest:free",
                new String[]{"text"}, new String[]{"tools"}, "0", "0"));
        JSONObject good = stored(model("free/good",
                new String[]{"text", "image"}, new String[]{"tools"}, "0", "0"));
        JSONObject paidBlind = stored(model("paid/blind",
                new String[]{"text"}, new String[]{"tools"}, "0.000001", "0.000002"));
        JSONArray offered = new JSONArray(Arrays.asList(deepseek, blind, good, paidBlind));
        java.util.List<String> chat = Arrays.asList("deepseek/deepseek-v4.1-flash-1214",
                "~z-ai/glm-latest:free", "free/good", "paid/blind");

        // The owner's hand-picked paid DeepSeek default stays, even when it is passed as a hand pick.
        assertEquals("deepseek/deepseek-v4.1-flash-1214", OpenRouterModels.repairSavedDefault(
                "deepseek/deepseek-v4.1-flash-1214", deepseek, true,
                "free/good", good, offered, chat));
        // A paid saved default is never treated as an automatic free pick, even with no hand-pick flag.
        assertEquals("paid/blind", OpenRouterModels.repairSavedDefault(
                "paid/blind", paidBlind, false, "free/good", good, offered, chat));
        // An automatically chosen blind free model is repaired to a free model, never to the paid provider model.
        assertEquals("free/good", OpenRouterModels.repairSavedDefault(
                "~z-ai/glm-latest:free", blind, false,
                "deepseek/deepseek-v4.1-flash-1214", deepseek, offered, chat));
        assertTrue(OpenRouterModels.isSafeDefault(good));
        assertFalse(OpenRouterModels.isSafeDefault(deepseek));
    }

    @Test
    public void providerModelRepairOnlyReplacesAutoFreeModels() throws Exception {
        JSONObject blind = stored(model("~z-ai/glm-latest:free",
                new String[]{"text"}, new String[]{"tools"}, "0", "0"));
        JSONObject good = stored(model("free/good",
                new String[]{"text", "image"}, new String[]{"tools"}, "0", "0"));
        JSONObject paidBlind = stored(model("paid/blind",
                new String[]{"text"}, new String[]{"tools"}, "0.000001", "0.000002"));
        JSONArray offered = new JSONArray(Arrays.asList(blind, good, paidBlind));
        java.util.List<String> chat = Arrays.asList("~z-ai/glm-latest:free", "free/good", "paid/blind");

        assertEquals("free/good", OpenRouterModels.repairProviderModel(
                "~z-ai/glm-latest:free", blind, false, offered, chat));
        assertEquals("paid/blind", OpenRouterModels.repairProviderModel(
                "paid/blind", paidBlind, false, offered, chat));
        assertEquals("~z-ai/glm-latest:free", OpenRouterModels.repairProviderModel(
                "~z-ai/glm-latest:free", blind, true, offered, chat));
    }

    @Test
    public void freeOpenRouterProviderAndTimeoutFailuresAreRecognised() {
        assertTrue(OpenRouterModels.isProviderOrTimeoutError("OpenCode: Provider returned error"));
        assertTrue(OpenRouterModels.isProviderOrTimeoutError("AI_APICallError: Provider returned error: Overloaded"));
        assertTrue(OpenRouterModels.isProviderOrTimeoutError("AI_APICallError: Request timed out."));
        assertTrue(OpenRouterModels.isProviderOrTimeoutError("ETIMEDOUT"));
        assertTrue(OpenRouterModels.isProviderOrTimeoutError("The model didn't answer. It may be busy."));
        assertFalse(OpenRouterModels.isProviderOrTimeoutError("OpenCode: Free usage limit reached."));
        assertFalse(OpenRouterModels.isProviderOrTimeoutError("No endpoints found that support image input"));
        assertFalse(OpenRouterModels.isProviderOrTimeoutError("Invalid model reference: x"));
        assertFalse(OpenRouterModels.isProviderOrTimeoutError(null));

        assertTrue(OpenRouterModels.isFreeOpenRouterFailure(true, true, "OpenCode: Provider returned error"));
        assertTrue(OpenRouterModels.isFreeOpenRouterFailure(true, true, "Request timed out"));
        assertFalse(OpenRouterModels.isFreeOpenRouterFailure(false, true, "Provider returned error"));
        assertFalse(OpenRouterModels.isFreeOpenRouterFailure(true, false, "Provider returned error"));
        assertFalse(OpenRouterModels.isFreeOpenRouterFailure(true, true, "Invalid model reference"));
    }

    @Test
    public void paidModelPriceIsReadAsPlainAmountsPerMillion() throws Exception {
        JSONObject paid = stored(model("deepseek/deepseek-chat",
                new String[]{"text", "image"}, new String[]{"tools"}, "0.0000001", "0.0000004"));
        assertFalse(OpenRouterModels.isFree(paid));
        assertArrayEquals(new String[]{"0.10", "0.40"}, OpenRouterModels.priceAmounts(paid));
        JSONObject noPrice = new JSONObject().put("id", "paid/unknown").put("free", false);
        assertNull(OpenRouterModels.priceAmounts(noPrice));
        JSONObject weird = new JSONObject().put("id", "paid/weird").put("free", false)
                .put("priceIn", "not a number").put("priceOut", "0.2");
        assertNull(OpenRouterModels.priceAmounts(weird));
        JSONObject negative = new JSONObject().put("id", "paid/negative").put("free", false)
                .put("priceIn", -1).put("priceOut", 0.2);
        assertNull(OpenRouterModels.priceAmounts(negative));
        org.json.JSONArray parsed = Relay.parseModels("{\"data\":[{"
                + "\"id\":\"deepseek/deepseek-chat\",\"pricing\":{\"prompt\":\"0.0000001\",\"completion\":\"0.0000004\"}"
                + "}]}", false);
        assertArrayEquals(new String[]{"0.10", "0.40"},
                OpenRouterModels.priceAmounts(parsed.getJSONObject(0)));
        // A positive price that would round to 0.00 shows more decimals, never "$0.00".
        assertEquals("0.004", OpenRouterModels.priceAmount(0.004));
        assertEquals("0.0005", OpenRouterModels.priceAmount(0.0005));
        assertNotEquals("0.00", OpenRouterModels.priceAmount(0.00000001));
        assertEquals("0.00", OpenRouterModels.priceAmount(0));
        org.json.JSONObject tiny = stored(model("paid/tiny",
                new String[]{"text"}, new String[]{"tools"}, "0.000000004", "0.000000003"));
        assertArrayEquals(new String[]{"0.004", "0.003"}, OpenRouterModels.priceAmounts(tiny));
    }

    @Test
    public void freeIsKnownByPriceOrSuffix() throws Exception {
        assertTrue(OpenRouterModels.isFreeModel("x:free", null));
        assertTrue(OpenRouterModels.isFreeModel("paid/with-free-price", new JSONObject().put("free", true)));
        assertFalse(OpenRouterModels.isFreeModel("paid/model", new JSONObject().put("free", false)));
        assertFalse(OpenRouterModels.isFreeModel("paid/model", null));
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
