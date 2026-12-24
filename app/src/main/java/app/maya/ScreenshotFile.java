package app.maya;

/** S0 compile stub; piece S4 fills in screenshot cropping, gallery saving and checked sharing. */
final class ScreenshotFile {
    private ScreenshotFile() {
    }

    /** No file is written by the empty base. */
    static java.io.File save(android.content.Context context, android.graphics.Bitmap image) {
        return null;
    }

    /** False means nothing was shared. */
    static boolean share(android.content.Context context, java.io.File file, String targetApp) {
        return false;
    }
}
