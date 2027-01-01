package app.maya;

/** A saved preference redirects only plain reminders, unless Maya was requested for this one. */
final class ReminderPlace {
    private ReminderPlace() {}
    static String route(boolean remind, String place, boolean useMaya) {
        if (!remind || useMaya) return "maya";
        if ("clock".equals(place) || "calendar".equals(place)) return place;
        return "maya";
    }
}
