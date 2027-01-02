package app.maya;

import org.junit.Test;

import java.net.InetAddress;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/** Fault 1: phone product reads use only the browser page's own words and gather facts across one scroll. */
public class PhoneProductReadTest {
    private static final String ITEM = "https://www.shopone.example/item/p/itmTest";
    private static final String PRODUCT_DUMP = "Screen 1080x2340 px\n"
            + "## System window [com.android.systemui] \"Navigation bar\"\n"
            + "[1] ImageView desc=\"Recents\" @237,2272 {click}\n"
            + "## System window [com.sec.android.app.launcher] \"Home\"\n"
            + "[2] FrameLayout pane=\"Edge\" @1040,656\n"
            + "  [3] ViewGroup desc=\"Edge panels\" @1040,656 {click}\n"
            + "## App window [com.android.chrome] \"Shop\"\n"
            + "[10] android.webkit.WebView \"Prestige Induction Cooktop\" @540,400 {scroll}\n"
            + "  [11] android.widget.TextView \"Prestige Induction Cooktop 2000W Black\" @540,520\n"
            + "  [12] android.widget.TextView \"₹3,399\" @540,640\n"
            + "  [13] android.widget.TextView \"M.R.P.: ₹4,999\" @540,700\n"
            + "  [14] android.widget.TextView \"Bank offer: ₹500 off with Sample Bank Card\" @540,760\n"
            + "  [15] android.widget.TextView \"1 year warranty\" @540,820\n"
            + "  [16] android.widget.TextView \"Delivery by Tuesday\" @540,880\n"
            + "  [17] android.widget.TextView \"In stock\" @540,940\n"
            + "  [18] android.widget.Button \"EMI Options\" @680,2169 {click}\n";

    @Test
    public void phoneProductPageGetsCleanLinesAndFactsFromBrowserWordsOnly() {
        ShopPage.PhoneFallback fallback = (url, timeout) -> ShopPage.PhoneReply.success(ITEM, PRODUCT_DUMP);
        ShopPage.Result r = ShopPage.read(ITEM,
                host -> new InetAddress[]{InetAddress.getByName("93.184.216.34")},
                (url, ms) -> new ShopPage.HttpReply(202, "", "", ""), fallback);
        assertTrue(r.ok);
        assertTrue("title is the product, not the screen size: " + r.title, r.title.contains("Prestige Induction Cooktop"));
        String plain = r.plainText;
        assertTrue(plain.contains("Prestige Induction Cooktop 2000W Black"));
        assertTrue(plain.contains("₹3,399"));
        assertTrue(plain.contains("M.R.P.: ₹4,999"));
        assertTrue(plain.contains("Bank offer: ₹500 off with Sample Bank Card"));
        assertTrue(plain.contains("1 year warranty"));
        assertTrue(plain.contains("Delivery by Tuesday"));
        assertTrue(plain.contains("In stock"));
        for (String bad : new String[]{"Screen 1080x2340", "@540,", "{click", "TextView", "ImageView", "Edge panels", "Recents"}) {
            assertFalse("raw dump chrome leaked: " + bad, plain.contains(bad));
        }
        ShopPageMemory memory = new ShopPageMemory();
        ShopPageMemory.Entry entry = memory.keep(r, null, 1000L);
        assertNotNull(entry);
        String reply = entry.reply(1000L, "", false);
        for (String v : new String[]{"Prestige Induction Cooktop", "3,399", "4,999", "Sample Bank Card", "1 year warranty",
                "Tuesday", "In stock"}) {
            assertTrue(v + " missing in " + reply, reply.contains(v));
        }
    }

    @Test
    public void oneScrollFromTopToBottomGathersFactsAndStopsAtSameScreen() {
        String top = "Screen 1080x2340 px\n## App window [com.android.chrome] \"Shop\"\n"
                + "[1] android.webkit.WebView \"Prestige Induction Cooktop\" @540,400 {scroll}\n"
                + "  [2] android.widget.TextView \"Prestige Induction Cooktop 2000W Black\" @540,520\n"
                + "  [3] android.widget.TextView \"₹3,399\" @540,640\n";
        String bottom = "Screen 1080x2340 px\n## App window [com.android.chrome] \"Shop\"\n"
                + "[1] android.webkit.WebView \"Prestige Induction Cooktop\" @540,400 {scroll}\n"
                + "  [4] android.widget.TextView \"Bank offer: ₹500 off with Sample Bank Card\" @540,760\n"
                + "  [5] android.widget.TextView \"1 year warranty\" @540,820\n"
                + "  [6] android.widget.TextView \"In stock\" @540,940\n";
        String[] screens = {top, bottom, bottom};
        AtomicInteger reads = new AtomicInteger(), scrolls = new AtomicInteger();
        String merged = ShopPage.collectPhoneScreens(6, 0,
                () -> screens[Math.min(reads.getAndIncrement(), screens.length - 1)],
                () -> { scrolls.incrementAndGet(); return true; });
        for (String v : new String[]{"Prestige Induction Cooktop 2000W Black", "₹3,399", "Sample Bank Card",
                "1 year warranty", "In stock"}) {
            assertTrue(v + " missing in " + merged, merged.contains(v));
        }
        assertEquals("stopped when the same screen came again", 2, scrolls.get());
        for (String bad : new String[]{"@540,", "{scroll", "WebView", "TextView", "Screen 1080"}) {
            assertFalse(merged, merged.contains(bad));
        }
    }
}
