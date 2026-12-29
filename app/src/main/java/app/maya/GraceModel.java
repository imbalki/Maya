package app.maya;

/**
 * Grace's model. Its one implementation, OrtGrace, needs ONNX Runtime from Maven and is made by name, so a build
 * without that library (build.sh on a phone) still compiles and simply has no Grace.
 */
interface GraceModel {
    /** Speech at 24 kHz for these token ids. keepStart leaves the quiet before the first sound of a sentence. */
    float[] say(long[] ids, boolean keepStart) throws Exception;

    /** Gives up the run under way, from any thread. */
    void cancel();

    void close();
}
