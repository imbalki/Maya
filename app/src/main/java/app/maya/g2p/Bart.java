package app.maya.g2p;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The small character-level BART that guesses words no dictionary has (1 encoder and 1 decoder layer,
 * one attention head, 128 wide), run directly in Java, greedy decoding.
 */
final class Bart {
    private static final int D = 128, MAX = 64, START = 1, END = 2;
    private final Map<String, float[]> w = new HashMap<>();
    private final String graphemes, phonemes;

    Bart(byte[] weights, String chars) {
        ByteBuffer b = ByteBuffer.wrap(weights).order(ByteOrder.LITTLE_ENDIAN);
        while (b.hasRemaining()) {
            byte[] name = new byte[b.getShort()];
            b.get(name);
            float[] v = new float[b.getInt()];
            b.asFloatBuffer().get(v);
            b.position(b.position() + v.length * 4);
            w.put(new String(name, StandardCharsets.UTF_8), v);
        }
        String[] lines = chars.split("\n");
        graphemes = lines[0];
        phonemes = lines[1];
    }

    boolean knows(char c) {
        return graphemes.indexOf(c) > 3;
    }

    String graphemes() {
        return graphemes.substring(4);
    }

    String say(String word) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < word.length(); i += MAX - 2) piece(word.substring(i, Math.min(word.length(), i + MAX - 2)), out);
        return out.toString();
    }

    private void piece(String word, StringBuilder out) {
        int n = word.length() + 2;
        float[][] x = new float[n][];
        for (int i = 0; i < n; i++) {
            int id = i == 0 ? START : i == n - 1 ? END : graphemes.lastIndexOf(word.charAt(i - 1));
            x[i] = embed("model.encoder", id, i);
        }
        String e = "model.encoder.layers.0.";
        float[][] att = attention(e + "self_attn", x, x, x, false);
        for (int i = 0; i < n; i++) x[i] = norm(e + "self_attn_layer_norm", add(x[i], att[i]));
        for (int i = 0; i < n; i++) x[i] = feedForward(e, x[i]);

        String d = "model.decoder.layers.0.";
        float[][] encK = linearAll(d + "encoder_attn.k_proj", x), encV = linearAll(d + "encoder_attn.v_proj", x);
        List<float[]> keys = new ArrayList<>(), values = new ArrayList<>();
        int token = START;
        for (int step = 0; step < MAX - 1; step++) {
            float[] y = embed("model.decoder", token, step);
            keys.add(linear(d + "self_attn.k_proj", y));
            values.add(linear(d + "self_attn.v_proj", y));
            float[] self = attend(d + "self_attn", linear(d + "self_attn.q_proj", y),
                    keys.toArray(new float[0][]), values.toArray(new float[0][]));
            y = norm(d + "self_attn_layer_norm", add(y, self));
            float[] cross = attend(d + "encoder_attn", linear(d + "encoder_attn.q_proj", y), encK, encV);
            y = norm(d + "encoder_attn_layer_norm", add(y, cross));
            y = feedForward(d, y);
            float[] shared = w.get("model.shared.weight"), bias = w.get("final_logits_bias");
            int best = 0;
            float bestScore = -Float.MAX_VALUE;
            for (int v = 0; v < bias.length; v++) {
                float s = bias[v];
                for (int k = 0; k < D; k++) s += shared[v * D + k] * y[k];
                if (s > bestScore) {
                    bestScore = s;
                    best = v;
                }
            }
            if (best == END) break;
            token = best;
            if (best > 3 && best < phonemes.length()) out.append(phonemes.charAt(best));
        }
    }

    private float[] embed(String side, int id, int position) {
        float[] tokens = w.get("model.shared.weight"), pos = w.get(side + ".embed_positions.weight");
        float[] y = new float[D];
        for (int k = 0; k < D; k++) y[k] = tokens[id * D + k] + pos[(position + 2) * D + k];
        return norm(side + ".layernorm_embedding", y);
    }

    private float[] linear(String name, float[] x) {
        float[] m = w.get(name + ".weight"), b = w.get(name + ".bias");
        float[] y = new float[b.length];
        for (int o = 0; o < b.length; o++) {
            float s = b[o];
            int row = o * x.length;
            for (int i = 0; i < x.length; i++) s += m[row + i] * x[i];
            y[o] = s;
        }
        return y;
    }

    private float[][] linearAll(String name, float[][] x) {
        float[][] y = new float[x.length][];
        for (int i = 0; i < x.length; i++) y[i] = linear(name, x[i]);
        return y;
    }

    private float[] attend(String name, float[] q, float[][] k, float[][] v) {
        double[] score = new double[k.length];
        double max = -Double.MAX_VALUE, sum = 0;
        for (int j = 0; j < k.length; j++) {
            double s = 0;
            for (int i = 0; i < D; i++) s += q[i] * k[j][i];
            score[j] = s / Math.sqrt(D);
            max = Math.max(max, score[j]);
        }
        for (int j = 0; j < k.length; j++) sum += score[j] = Math.exp(score[j] - max);
        float[] ctx = new float[D];
        for (int j = 0; j < k.length; j++) {
            float p = (float) (score[j] / sum);
            for (int i = 0; i < D; i++) ctx[i] += p * v[j][i];
        }
        return linear(name + ".out_proj", ctx);
    }

    private float[][] attention(String name, float[][] q, float[][] k, float[][] v, boolean causal) {
        float[][] keys = linearAll(name + ".k_proj", k), values = linearAll(name + ".v_proj", v);
        float[][] out = new float[q.length][];
        for (int i = 0; i < q.length; i++) out[i] = attend(name, linear(name + ".q_proj", q[i]), keys, values);
        return out;
    }

    private static float[] add(float[] a, float[] b) {
        float[] y = new float[a.length];
        for (int i = 0; i < a.length; i++) y[i] = a[i] + b[i];
        return y;
    }

    private float[] norm(String name, float[] x) {
        float[] g = w.get(name + ".weight"), b = w.get(name + ".bias");
        double mean = 0, var = 0;
        for (float v : x) mean += v;
        mean /= x.length;
        for (float v : x) var += (v - mean) * (v - mean);
        double inv = 1 / Math.sqrt(var / x.length + 1e-5);
        float[] y = new float[x.length];
        for (int i = 0; i < x.length; i++) y[i] = (float) ((x[i] - mean) * inv) * g[i] + b[i];
        return y;
    }

    private float[] feedForward(String layer, float[] x) {
        float[] h = linear(layer + "fc1", x);
        for (int i = 0; i < h.length; i++) h[i] = gelu(h[i]);
        return norm(layer + "final_layer_norm", add(x, linear(layer + "fc2", h)));
    }

    private static float gelu(float x) {
        // exact GELU with an erf approximation good to 1.5e-7
        double z = Math.abs(x) / Math.sqrt(2);
        double t = 1 / (1 + 0.3275911 * z);
        double erf = 1 - (((((1.061405429 * t - 1.453152027) * t) + 1.421413741) * t - 0.284496736) * t + 0.254829592)
                * t * Math.exp(-z * z);
        return (float) (0.5 * x * (1 + (x < 0 ? -erf : erf)));
    }
}
