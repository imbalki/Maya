package app.maya;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.List;
import java.util.Locale;

/**
 * Pure rules for the models a service lists. OpenRouter's public model list says what a model takes in
 * (architecture.input_modalities) and whether it can call tools (supported_parameters contains "tools"); Maya uses
 * those to choose a safe default and to mark models in the pickers. Kept free of Android classes so JVM tests cover it.
 */
final class OpenRouterModels {
    private OpenRouterModels() {
    }

    /** Copies the capability, price and retention facts Maya reads from one model list entry into the stored entry. */
    static void readCapabilities(JSONObject src, JSONObject out) {
        if (src == null || out == null) return;
        JSONObject arch = src.optJSONObject("architecture");
        JSONArray inputs = arch == null ? null : arch.optJSONArray("input_modalities");
        JSONObject modes = src.optJSONObject("modalities");
        JSONArray modeInputs = modes == null ? null : modes.optJSONArray("input");
        JSONArray params = src.optJSONArray("supported_parameters");
        JSONArray caps = src.optJSONArray("capabilities");
        boolean known = inputs != null || modeInputs != null || params != null || caps != null;
        try {
            if (known) {
                out.put("caps", true);
                out.put("image", has(inputs, "image") || has(modeInputs, "image"));
                out.put("tools", has(params, "tools") || has(caps, "tools"));
            }
            JSONObject pricing = src.optJSONObject("pricing");
            if (pricing != null) {
                out.put("free", isZero(pricing.opt("prompt")) && isZero(pricing.opt("completion")));
            }
            Boolean keeps = retentionFlag(src);
            if (keeps != null) out.put("keepsData", keeps);
        } catch (org.json.JSONException ignored) {
        }
    }

    static boolean seesPictures(JSONObject m) {
        return m != null && m.optBoolean("image", false);
    }

    static boolean usesTools(JSONObject m) {
        return m != null && m.optBoolean("tools", false);
    }

    static boolean hasCapabilityInfo(JSONObject m) {
        return m != null && m.optBoolean("caps", false);
    }

    /** Free by OpenRouter's own price when listed, else by the ":free" suffix Maya has always used. */
    static boolean isFree(JSONObject m) {
        if (m == null) return false;
        if (m.has("free")) return m.optBoolean("free", false);
        String id = m.optString("id", "");
        return id.endsWith(":free");
    }

    /** True only for a free model that sees pictures, uses tools and is not marked as keeping what is sent. */
    static boolean isSafeDefault(JSONObject m) {
        if (m == null) return false;
        return isFree(m) && seesPictures(m) && usesTools(m) && !m.optBoolean("keepsData", false);
    }

    /** The first chat model that is safe to pick without the person's tap, or "" when there is none. */
    static String pickDefault(JSONArray offered, List<String> chatIds) {
        if (offered == null || chatIds == null) return "";
        for (String id : chatIds) {
            if (id == null || id.isEmpty()) continue;
            for (int i = 0; i < offered.length(); i++) {
                JSONObject m = offered.optJSONObject(i);
                if (m != null && id.equals(m.optString("id")) && isSafeDefault(m)) return id;
            }
        }
        return "";
    }

    /** Does this error say the model cannot take the pictures sent with the request? */
    static boolean isNoPictureError(String text) {
        if (text == null) return false;
        String t = text.toLowerCase(Locale.ROOT);
        if (!t.contains("image input")) return false;
        return t.contains("no endpoints found") || t.contains("not support") || t.contains("doesn't support")
                || t.contains("does not support") || t.contains("unsupported");
    }

    private static boolean has(JSONArray a, String value) {
        for (int i = 0; a != null && i < a.length(); i++) {
            if (value.equalsIgnoreCase(a.optString(i))) return true;
        }
        return false;
    }

    private static boolean isZero(Object v) {
        if (v instanceof Number) return ((Number) v).doubleValue() == 0.0;
        if (v instanceof String) {
            try {
                return Double.parseDouble(((String) v).trim()) == 0.0;
            } catch (NumberFormatException ignored) {
                return false;
            }
        }
        return false;
    }

    /** Null when the list says nothing about keeping data, else whether it does. */
    private static Boolean retentionFlag(JSONObject m) {
        Object zero = m.opt("zero_data_retention");
        if (zero instanceof Boolean) return !((Boolean) zero);
        Object no = m.opt("no_retention");
        if (no instanceof Boolean) return !((Boolean) no);
        Object keeps = m.opt("keeps_data");
        if (keeps instanceof Boolean) return (Boolean) keeps;
        Object keeps2 = m.opt("keepsData");
        if (keeps2 instanceof Boolean) return (Boolean) keeps2;
        Object retention = m.opt("data_retention");
        if (retention != null) {
            return retention instanceof Boolean ? (Boolean) retention : !"none".equalsIgnoreCase(String.valueOf(retention));
        }
        Object training = m.opt("training");
        if (training instanceof Boolean) return (Boolean) training;
        return null;
    }
}
