package app.maya;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.LongBuffer;
import java.util.HashMap;
import java.util.Map;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;

/** KittenTTS 2 nano (int8) with Grace's voice, on ONNX Runtime. Trimming and fades as in kittenml 0.9.9. */
final class OrtGrace implements GraceModel {
    private static final int ROWS = 510, DIM = 256, THREADS = 4;

    private final OrtEnvironment env = OrtEnvironment.getEnvironment();
    private final OrtSession session;
    private final float[] pack = new float[ROWS * DIM];
    private OrtSession.RunOptions running;

    /** @param voice ROWS x DIM little-endian floats */
    OrtGrace(byte[] model, byte[] voice) throws OrtException {
        if (voice.length != ROWS * DIM * 4) throw new IllegalArgumentException("voice file");
        ByteBuffer.wrap(voice).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(pack);
        try (OrtSession.SessionOptions o = new OrtSession.SessionOptions()) {
            o.setIntraOpNumThreads(THREADS);
            o.setInterOpNumThreads(1);
            session = env.createSession(model, o);
        }
    }

    @Override
    public float[] say(long[] ids, boolean keepStart) throws OrtException {
        int row = Math.min(ids.length - 1, ROWS - 1);
        Map<String, OnnxTensor> in = new HashMap<>();
        OrtSession.RunOptions run = new OrtSession.RunOptions();
        synchronized (this) {
            running = run;
        }
        try (OnnxTensor t = OnnxTensor.createTensor(env, LongBuffer.wrap(ids), new long[]{1, ids.length});
             OnnxTensor s = OnnxTensor.createTensor(env, FloatBuffer.wrap(pack, row * DIM, DIM).slice(), new long[]{1, DIM});
             OnnxTensor v = OnnxTensor.createTensor(env, FloatBuffer.wrap(new float[]{1f}), new long[]{1})) {
            in.put("input_ids", t);
            in.put("style", s);
            in.put("speed", v);
            try (OrtSession.Result r = session.run(in, run)) {
                FloatBuffer wb = ((OnnxTensor) r.get("waveform").get()).getFloatBuffer();
                LongBuffer db = ((OnnxTensor) r.get("durations").get()).getLongBuffer();
                float[] w = new float[wb.remaining()];
                wb.get(w);
                long[] dur = new long[db.remaining()];
                db.get(dur);
                return trim(w, dur, keepStart);
            }
        } finally {
            synchronized (this) {
                running = null;
                run.close();
            }
        }
    }

    private static float[] trim(float[] w, long[] dur, boolean keepStart) {
        long total = 0;
        for (long d : dur) total += d;
        int spf = (int) Math.max(1, Math.rint((double) w.length / Math.max(total, 1)));
        int lead = keepStart ? 0 : (int) Math.max(0, dur[0] - 1) * spf;
        int trail = (int) Math.max(0, dur[dur.length - 1] - 1) * spf;
        int from = 0, to = w.length;
        if (lead + trail + spf < w.length) {
            from = lead;
            to = w.length - trail;
        }
        if (!keepStart) { // in the middle of a sentence: no more than 10 ms of quiet on each side of the join
            int a = from;
            while (a < to && Math.abs(w[a]) <= 0.01f) a++;
            if (a < to) from = Math.max(from, a - 240);
        }
        float[] out = new float[to - from];
        for (int i = 0; i < out.length; i++) out[i] = Math.max(-1f, Math.min(1f, w[from + i]));
        int f = Math.min(120, out.length / 8);
        for (int i = 0; i < f; i++) {
            float g = f == 1 ? 0 : (float) i / (f - 1);
            out[i] *= g;
            out[out.length - 1 - i] *= g;
        }
        return out;
    }

    @Override
    public synchronized void cancel() {
        if (running == null) return;
        try {
            running.setTerminate(true);
        } catch (OrtException ignored) {
        }
    }

    @Override
    public void close() {
        try {
            session.close();
        } catch (OrtException ignored) {
        }
    }
}
