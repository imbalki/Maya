package app.maya;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** Fault 2: a phone results page scrolls through all items (20 items / about 6 screens) as clean lines. */
public class PhoneResultsScrollTest {
    private static String screen(int first, int count) {
        StringBuilder b = new StringBuilder("Screen 1080x2340 px\n"
                + "## System window [com.android.systemui] \"Navigation bar\"\n"
                + "ImageView desc=\"Recents\" @237,2272 {click}\n"
                + "## System window [com.sec.android.app.launcher]\n"
                + "FrameLayout pane=\"Edge\" @1040,656\n"
                + "## App window [com.android.chrome] \"Shop\"\n"
                + "WebView @540,1230 {scroll focused}\n"
                + "TextView \"Results for 'cooktop'(" + (first + count) + ")\" @476,682 {heading}\n");
        for (int i = 0; i < count; i++) {
            int n = first + i;
            b.append("View desc=\"Sample Cooktop Item ").append(n).append("\" @252,1385 {click}\n")
                    .append("TextView \"Sample Cooktop Item ").append(n).append("\" @766,1116\n")
                    .append("TextView \"₹").append(1000 + n).append("\" @610,1341\n")
                    .append("TextView \"₹").append(1500 + n).append("\" @575,1451\n")
                    .append("TextView \"In stock\" @757,1635\n");
        }
        b.append("EditText \"shop.example/search?q=cooktop\" hint=\"Search Google or type URL\" @444,176 {edit}\n")
                .append("ImageButton desc=\"Open the homepage\" @67,176 {click}\n");
        return b.toString();
    }

    @Test
    public void resultsPageCollectsUpToTwentyItemsAsCleanLines() {
        List<String> screens = new ArrayList<>();
        for (int s = 0; s < 8; s++) screens.add(screen(s * 4, 4)); // 32 items across 8 screens
        AtomicInteger reads = new AtomicInteger(), scrolls = new AtomicInteger();
        String out = ShopPage.collectPhoneScreens(ShopPage.PHONE_MAX_SCREENS, ShopPage.PHONE_MAX_ITEMS,
                () -> screens.get(Math.min(reads.getAndIncrement(), screens.size() - 1)),
                () -> { scrolls.incrementAndGet(); return true; });
        assertTrue("first item missing", out.contains("Sample Cooktop Item 0"));
        assertTrue("twenty items should be collected", out.contains("Sample Cooktop Item 19"));
        assertFalse("stopped at 20 items, not the 21st", out.contains("Sample Cooktop Item 20"));
        assertTrue("clean price line", out.contains("₹1000"));
        assertTrue("clean old price line", out.contains("₹1500"));
        assertTrue("clean stock line", out.contains("In stock"));
        assertTrue("stopped early", reads.get() <= 5 && scrolls.get() <= 4);
        for (String bad : new String[]{"Screen 1080", "@252,", "{click", "WebView", "TextView", "Edge", "Navigation bar", "Recents"}) {
            assertFalse("raw dump leaked: " + bad, out.contains(bad));
        }
    }

    @Test
    public void stopsAfterAboutSixScreensWhenItemsKeepComing() {
        List<String> screens = new ArrayList<>();
        for (int s = 0; s < 10; s++) screens.add(screen(s, 1));
        AtomicInteger reads = new AtomicInteger(), scrolls = new AtomicInteger();
        String out = ShopPage.collectPhoneScreens(ShopPage.PHONE_MAX_SCREENS, ShopPage.PHONE_MAX_ITEMS,
                () -> screens.get(Math.min(reads.getAndIncrement(), screens.size() - 1)),
                () -> { scrolls.incrementAndGet(); return true; });
        assertEquals("at most six screens are read", 6, reads.get());
        assertEquals("five scrolls between six screens", 5, scrolls.get());
        for (int i = 0; i < 6; i++) assertTrue(out.contains("Sample Cooktop Item " + i));
        assertFalse("did not read the seventh screen", out.contains("Sample Cooktop Item 6"));
    }
}

