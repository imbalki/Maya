package app.maya;

/** Pure rules that keep Maya open unless the task needs another app. */
final class StayOpen {
    private StayOpen() {
    }

    /**
     * True when a Maya chat's agent asks to leave Maya with Home or Recents while one of Maya's own screens is in front.
     * Opening another app with open_app is still allowed.
     */
    static boolean refusesSystemButton(String button, boolean mayaInFront, boolean fromMayaChat) {
        return fromMayaChat && mayaInFront && ("home".equals(button) || "recents".equals(button));
    }
}
