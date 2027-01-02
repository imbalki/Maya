package app.maya;

/** A saved preference redirects only plain reminders, unless Maya was requested for this one. */
final class ReminderPlace {
    private ReminderPlace() {}
    static String route(boolean remind, String place, boolean useMaya) {
        if (!remind || useMaya) return "maya";
        if ("clock".equals(place) || "calendar".equals(place)) return place;
        return "maya";
    }

    /** The Clock or Calendar offer is made once, on the first successful Maya reminder, even if never answered. */
    static boolean shouldOffer(boolean remind, boolean alreadyOffered) {
        return remind && !alreadyOffered;
    }
}
