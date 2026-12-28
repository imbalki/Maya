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
                Double in = perMillion(pricing.opt("prompt")), outPrice = perMillion(pricing.opt("completion"));
                if (in != null && outPrice != null) {
                    out.put("priceIn", in).put("priceOut", outPrice);
                }
            }
            Boolean keeps = retentionFlag(src);
            if (keeps != null) out.put("keepsData", keeps);
            Object created = src.opt("created");
            if (created != null) out.put("created", created);
            Object released = src.opt("release_date");
            if (released != null) out.put("release_date", released);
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

    /** The listed price per million tokens in and out, formatted as plain dollar amounts, or null when unknown. */
    static String[] priceAmounts(JSONObject m) {
        if (m == null || !m.has("priceIn") || !m.has("priceOut")) return null;
        Object a = m.opt("priceIn"), b = m.opt("priceOut");
        if (!(a instanceof Number) || !(b instanceof Number)) return null;
        double in = ((Number) a).doubleValue(), out = ((Number) b).doubleValue();
        if (in < 0 || out < 0 || Double.isNaN(in) || Double.isNaN(out) || Double.isInfinite(in) || Double.isInfinite(out)) {
            return null;
        }
        return new String[]{priceAmount(in), priceAmount(out)};
    }

    /** Two decimals, or more when a positive price would otherwise round to 0.00. */
    static String priceAmount(double perMillion) {
        if (perMillion <= 0) return "0.00";
        if (perMillion >= 0.005) return String.format(Locale.US, "%.2f", perMillion);
        String s = "";
        for (int d = 4; d <= 8; d += 2) {
            s = String.format(Locale.US, "%." + d + "f", perMillion);
            if (s.matches(".*[1-9].*")) break;
        }
        int end = s.length();
        while (end > 0 && s.charAt(end - 1) == '0') end--;
        s = s.substring(0, end);
        return s.endsWith(".") ? s + "0" : s;
    }

    /** Free by OpenRouter's own price when listed, else by the ":free" suffix Maya has always used. */
    static boolean isFree(JSONObject m) {
        if (m == null) return false;
        if (m.has("free")) return m.optBoolean("free", false);
        String id = m.optString("id", "");
        return id.endsWith(":free");
    }

    /** Free for a model id and its stored entry: by the listed price when known, else by the ":free" suffix. */
    static boolean isFreeModel(String modelId, JSONObject info) {
        if (info != null && info.has("free")) return info.optBoolean("free", false);
        return modelId != null && modelId.endsWith(":free");
    }

    /** Known from the service's list not to see pictures or not to use tools. */
    static boolean lacksPictureOrTools(JSONObject m) {
        return hasCapabilityInfo(m) && (!seesPictures(m) || !usesTools(m));
    }

    /** True only for a free model that sees pictures, uses tools and is not marked as keeping what is sent. */
    static boolean isSafeDefault(JSONObject m) {
        if (m == null) return false;
        return isFree(m) && seesPictures(m) && usesTools(m) && !m.optBoolean("keepsData", false);
    }

    /**
     * The provider's model to use instead of an automatically chosen OpenRouter default known not to see pictures
     * or use tools. A hand-picked model is never replaced, paid or not; a paid model was never the automatic free
     * pick, so it is left alone too. A provider model already repaired to a safe free one is kept; else the first
     * safe free model offered is used. Returns savedModel unchanged when nothing suitable is known.
     */
    static String repairSavedDefault(String savedModel, JSONObject savedInfo, boolean handPicked,
                                     String providerModel, JSONObject providerInfo,
                                     JSONArray offered, List<String> chatIds) {
        if (savedModel == null || savedModel.isEmpty()) return savedModel;
        if (handPicked || !isFreeModel(savedModel, savedInfo) || !lacksPictureOrTools(savedInfo)) return savedModel;
        if (providerModel != null && !providerModel.isEmpty() && !providerModel.equals(savedModel)
                && providerInfo != null && isSafeDefault(providerInfo)) {
            return providerModel;
        }
        String pick = pickDefault(offered, chatIds);
        return pick.isEmpty() ? savedModel : pick;
    }

    /**
     * The provider's own model to use instead of an automatically chosen OpenRouter model known not to see pictures
     * or use tools. Only a free model is ever replaced; a paid one or a hand pick is left alone. Returns providerModel
     * unchanged when nothing safe is known or offered.
     */
    static String repairProviderModel(String providerModel, JSONObject providerInfo, boolean handPicked,
                                      JSONArray offered, List<String> chatIds) {
        if (providerModel == null || providerModel.isEmpty()) return providerModel;
        if (handPicked || !isFreeModel(providerModel, providerInfo) || !lacksPictureOrTools(providerInfo)) {
            return providerModel;
        }
        String pick = pickDefault(offered, chatIds);
        return pick.isEmpty() ? providerModel : pick;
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

    /** A provider error or a timeout from the service, not a plan limit or a refused picture. */
    static boolean isProviderOrTimeoutError(String text) {
        if (text == null || isNoPictureError(text)) return false;
        String t = text.toLowerCase(Locale.ROOT);
        return t.contains("provider returned error") || t.contains("provider error")
                || t.contains("provider failed") || t.contains("timed out") || t.contains("timeout")
                || t.contains("etimedout") || t.contains("didn't answer") || t.contains("did not answer")
                || t.contains("no answer");
    }

    /** A free OpenRouter model that failed with a provider error or timeout gets the retry or choose-model card. */
    static boolean isFreeOpenRouterFailure(boolean openRouter, boolean freeModel, String errorText) {
        return openRouter && freeModel && isProviderOrTimeoutError(errorText);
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

    /** A listed per-token price as dollars per million words-pieces; null when it isn't a usable number. */
    private static Double perMillion(Object v) {
        double d;
        if (v instanceof Number) d = ((Number) v).doubleValue();
        else if (v instanceof String) {
            try {
                d = Double.parseDouble(((String) v).trim());
            } catch (NumberFormatException ignored) {
                return null;
            }
        } else return null;
        if (d < 0 || Double.isNaN(d) || Double.isInfinite(d)) return null;
        return d * 1_000_000.0;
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
