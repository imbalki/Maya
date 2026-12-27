package app.maya;

/** Where on the screen a thing with no name is, for the card about it. What it is can't be told, so it isn't said. */
final class NamelessSpot {
    /** "the middle of the screen", "the top right of the screen". */
    static String words(int x, int y, int screenW, int screenH) {
        int col = third(x, screenW), row = third(y, screenH);
        String v = row == 0 ? "top" : row == 2 ? "bottom" : "", h = col == 0 ? "left" : col == 2 ? "right" : "";
        return "the " + (v.isEmpty() && h.isEmpty() ? "middle" : (v + " " + h).trim()) + " of the screen";
    }

    private static int third(int at, int size) {
        return size <= 0 ? 1 : Math.max(0, Math.min(2, at * 3 / size));
    }

    private NamelessSpot() {
    }
}
