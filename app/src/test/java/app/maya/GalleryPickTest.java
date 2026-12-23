package app.maya;

import org.junit.Test;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.*;

/** GA-1: which gallery picture attach_picture attaches. */
public class GalleryPickTest {
    private static final ZoneId Z = ZoneId.of("Asia/Kolkata");
    private static final long NOW = LocalDateTime.of(2026, 12, 23, 18, 0).atZone(Z).toInstant().toEpochMilli();

    private static long at(int day, int hour) {
        return LocalDateTime.of(2026, 12, day, hour, 0).atZone(Z).toEpochSecond();
    }

    private static GalleryPick.Image img(long id, String name, String path, long added) {
        return new GalleryPick.Image(id, name, path.contains("Screenshots") ? "Screenshots" : "Camera", path, added,
                "image/jpeg", "content://media/external/images/media/" + id, 1000);
    }

    private final List<GalleryPick.Image> all = Arrays.asList(
            img(1, "IMG_20261221_101500.jpg", "DCIM/Camera/", at(21, 10)),
            img(2, "Screenshot_20261222.png", "Pictures/Screenshots/", at(22, 9)),
            img(3, "IMG_20261223_080000.jpg", "DCIM/Camera/", at(23, 8)),
            img(4, "Maya_step_1.jpg", "Pictures/Maya/", at(23, 17))); // Maya's own: never picked

    @Test
    public void ga1_latestPhoto_skipsMayasOwn() {
        assertEquals(3, GalleryPick.choose(all, "latest_photo", null, null, false, NOW, Z).id);
    }

    @Test
    public void ga1_latestScreenshot() {
        assertEquals(2, GalleryPick.choose(all, "latest_screenshot", null, null, false, NOW, Z).id);
    }

    @Test
    public void ga1_byName() {
        assertEquals(1, GalleryPick.choose(all, "named", "IMG_20261221_101500.jpg", null, false, NOW, Z).id);
        assertEquals(1, GalleryPick.choose(all, "named", "img_20261221_101500", null, false, NOW, Z).id);
        assertNull(GalleryPick.choose(all, "named", "beach.jpg", null, false, NOW, Z));
    }

    @Test
    public void ga1_byDay() {
        assertEquals(3, GalleryPick.choose(all, "day", null, "today", false, NOW, Z).id);
        assertEquals(2, GalleryPick.choose(all, "day", null, "yesterday", false, NOW, Z).id);
        assertEquals(1, GalleryPick.choose(all, "day", null, "2026-12-21", false, NOW, Z).id);
        assertNull(GalleryPick.choose(all, "day", null, "today", true, NOW, Z)); // no screenshot today
    }

    @Test
    public void ga1_whenSaid() {
        assertEquals("today at 08:00", GalleryPick.whenSaid(all.get(2), NOW, Z));
        assertEquals("on 21 Dec", GalleryPick.whenSaid(all.get(0), NOW, Z));
    }
}
