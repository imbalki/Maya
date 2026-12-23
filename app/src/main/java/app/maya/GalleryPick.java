package app.maya;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * GA-1: which gallery picture attach_picture attaches (GalleryAttach). Pure, for the JVM tests: the newest of the
 * user's own pictures (never Maya's saved step pictures), the newest screenshot, one by its file name, or the newest of
 * a day.
 */
final class GalleryPick {
    private GalleryPick() {
    }

    /** One image in the phone's gallery, as MediaStore lists it. */
    static final class Image {
        final long id, dateAdded, size;
        final String name, bucket, path, mime, uri;

        Image(long id, String name, String bucket, String path, long dateAdded, String mime, String uri, long size) {
            this.id = id;
            this.name = name == null ? "" : name;
            this.bucket = bucket == null ? "" : bucket;
            this.path = path == null ? "" : path;
            this.dateAdded = dateAdded;
            this.mime = mime == null ? "" : mime;
            this.uri = uri == null ? "" : uri;
            this.size = size;
        }
    }

    static boolean isScreenshot(Image i) {
        String low = (i.bucket + " " + i.path).toLowerCase(Locale.ROOT);
        return low.contains("screenshot") || i.name.toLowerCase(Locale.ROOT).startsWith("screenshot");
    }

    /** One of Maya's own saved pictures (Pictures/Maya, "Maya_…"), never the user's gallery picture. */
    static boolean own(Image i) {
        String p = i.path.trim().toLowerCase(Locale.ROOT);
        return i.bucket.equalsIgnoreCase("Maya") || p.endsWith("pictures/maya/") || p.endsWith("pictures/maya") || i.name.startsWith("Maya_");
    }

    private static boolean usable(Image i) {
        return !own(i) && i.size > 0 && !i.uri.isEmpty() && (i.mime.isEmpty() || i.mime.startsWith("image/"));
    }

    private static String stem(String n) {
        String l = n.toLowerCase(Locale.ROOT);
        int dot = l.lastIndexOf('.');
        return dot > 0 ? l.substring(0, dot) : l;
    }

    private static LocalDate dateOf(String day, long nowMs, ZoneId zone) {
        LocalDate today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate();
        String d = day == null ? "" : day.trim().toLowerCase(Locale.ROOT);
        if (d.equals("today")) return today;
        if (d.equals("yesterday")) return today.minusDays(1);
        try {
            return LocalDate.parse(d);
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * The picture asked for, or null when none fits. which: "latest_photo", "latest_screenshot", "named" (name: the file
     * name, whole or without its ending, else a name that holds it) or "day" (day: today, yesterday or YYYY-MM-DD; with
     * screenshot only screenshots count).
     */
    static Image choose(List<Image> images, String which, String name, String day, boolean screenshot, long nowMs, ZoneId zone) {
        List<Image> mine = new ArrayList<>();
        for (Image i : images) if (usable(i)) mine.add(i);
        Collections.sort(mine, (a, b) -> a.dateAdded != b.dateAdded ? Long.compare(b.dateAdded, a.dateAdded) : Long.compare(b.id, a.id));
        String w = which == null ? "latest_photo" : which.trim().toLowerCase(Locale.ROOT);
        switch (w) {
            case "latest_screenshot":
                for (Image i : mine) if (isScreenshot(i)) return i;
                return null;
            case "named": {
                String n = name == null ? "" : name.trim().toLowerCase(Locale.ROOT);
                if (n.isEmpty()) return null;
                for (Image i : mine) if (i.name.toLowerCase(Locale.ROOT).equals(n)) return i;
                for (Image i : mine) if (stem(i.name).equals(stem(n)) || stem(i.name).equals(n)) return i;
                if (n.length() >= 3) for (Image i : mine) if (i.name.toLowerCase(Locale.ROOT).contains(n)) return i;
                return null;
            }
            case "day": {
                LocalDate d = dateOf(day, nowMs, zone);
                if (d == null) return null;
                for (Image i : mine) {
                    if (Instant.ofEpochSecond(i.dateAdded).atZone(zone).toLocalDate().equals(d) && (!screenshot || isScreenshot(i))) return i;
                }
                return null;
            }
            default: // latest_photo
                return mine.isEmpty() ? null : mine.get(0);
        }
    }

    /** "today at 10:42", "yesterday at 09:05", "on 21 Dec": when the picture was added. */
    static String whenSaid(Image i, long nowMs, ZoneId zone) {
        java.time.ZonedDateTime at = Instant.ofEpochSecond(i.dateAdded).atZone(zone);
        LocalDate today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate();
        String clock = String.format(Locale.ROOT, "%02d:%02d", at.getHour(), at.getMinute());
        if (at.toLocalDate().equals(today)) return "today at " + clock;
        if (at.toLocalDate().equals(today.minusDays(1))) return "yesterday at " + clock;
        String m = at.getMonth().name();
        return "on " + at.getDayOfMonth() + " " + m.charAt(0) + m.substring(1, 3).toLowerCase(Locale.ROOT);
    }

}
