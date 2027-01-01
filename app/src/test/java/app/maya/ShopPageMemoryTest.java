package app.maya;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.net.InetAddress;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.Assert.*;

public class ShopPageMemoryTest {
    private static final String ITEM = "https://www.flipkart.example/atlas/p/itmTest";
    private static final long NOW = 100_000;
    private static final String PRODUCT = "<h1>Atlas Phone (128 GB, Blue)</h1><div>Price: ₹12,000</div>";
    private static final String PIN_A = "100001", PIN_B = "100002";

    private static ShopPage.Result page(String html) {
        return ShopPage.read(ITEM, host -> new InetAddress[]{InetAddress.getByName("93.184.216.34")},
                (url, ms) -> new ShopPage.HttpReply(200, "", "<html><body>" + html + "</body></html>", ""), null);
    }

    private static ShopPageMemory.Entry read(ShopPageMemory memory, String fields, long when, String html) {
        ShopPageMemory.Read read = memory.begin(ITEM, fields, when);
        assertTrue(read.fetch);
        try {
            assertFalse(memory.begin(ITEM, fields, when).fetch); // one live read for the same link
            return memory.keep(page(html), read, when);
        } finally {
            memory.end(read);
        }
    }

    @Test
    public void keepsTheProductFactsInOneSmallResult() {
        ShopPageMemory memory = new ShopPageMemory();
        memory.ownerSaid("My delivery PIN is " + PIN_A, false);
        ShopPageMemory.Entry entry = read(memory, "", NOW, PRODUCT + "<s>₹14,000</s><div>Coupon: 5% discount</div>"
                + "<div>Bank offer: ₹1,000 off with Sample bank card</div><div>Exchange available up to ₹2,500</div>"
                + "<div>Storage: 256 GB — ₹15,000</div><div>Colour: Blue</div><div>Size: 6.1 inch</div>"
                + "<div>In stock</div><div>Sold by Test Shop</div><div>Delivery to " + PIN_A + " by Tuesday</div>"
                + "<div>7 day returns</div><div>1 year warranty</div><div>4.4 out of 5 (312 ratings)</div>"
                + "<h2>Recommended products</h2><div>1 year gift card</div>");
        String reply = entry.reply(NOW + 60_000, memory.pin(), true);
        for (String value : new String[]{"1 min ago", ITEM, "₹12,000", "₹14,000", "5% discount", "Sample bank card",
                "up to ₹2,500", "256 GB — ₹15,000", "Colour: Blue", "Size: 6.1 inch", "In stock", "Test Shop",
                "Tuesday", "chat's postal PIN", "7 day returns", "1 year warranty", "4.4 out of 5", "312 ratings"}) {
            assertTrue(value + " missing in " + reply, reply.contains(value));
        }
        assertFalse(reply.contains(PIN_A));
        assertFalse(reply.contains("gift card"));
        assertTrue(reply.length() < 1_000);
    }

    @Test
    public void freshFactsAndRepeatedMissingFieldsDoNotReadAgain() {
        ShopPageMemory memory = new ShopPageMemory();
        ShopPageMemory.Entry entry = read(memory, "", NOW, PRODUCT + "<div>In stock</div>");
        assertTrue(entry.reply(NOW, "", false).contains("Not on the page:"));
        assertFalse(memory.begin(ITEM, "stock", NOW + 1).fetch);
        assertFalse(memory.begin(ITEM + "?utm_source=ads", "", NOW + 1).fetch);
        entry = read(memory, "warranty", NOW + 2, PRODUCT + "<div>Sold by Test Shop</div>");
        assertEquals("In stock", entry.facts.get(ShopPageMemory.Field.STOCK));
        assertTrue(entry.earlier.contains(ShopPageMemory.Field.STOCK));
        assertFalse(memory.begin(ITEM, "warranty", NOW + 3).fetch);
        assertTrue(memory.begin(ITEM, "returns", NOW + 3).fetch);
    }

    @Test
    public void findsStructuredRatingSellerReturnsAndVariantStock() {
        ShopPageMemory.Entry entry = read(new ShopPageMemory(), "", NOW, "<h1>Atlas Phone</h1>"
                + "<script type=\"application/ld+json\">{\"@type\":\"Product\",\"name\":\"Atlas Phone\","
                + "\"color\":\"Blue\",\"storage\":\"128 GB\",\"aggregateRating\":{\"ratingValue\":4.2,\"ratingCount\":30},"
                + "\"offers\":{\"price\":12000,\"availability\":\"https://schema.org/InStock\","
                + "\"seller\":{\"name\":\"Test Shop\"},\"hasMerchantReturnPolicy\":{\"merchantReturnDays\":7}}}</script>");
        String facts = entry.reply(NOW, "", false);
        for (String expected : new String[]{"Blue, 128 GB ₹12,000", "In Stock", "Test Shop", "Returns: 7 days", "Rating: 4.2", "Rating count: 30"}) {
            assertTrue(expected + " missing in " + facts, facts.contains(expected));
        }
    }

    @Test
    public void ageAndPinChangeRefreshWithAnEmptyDeliveryFieldForTheNewPin() {
        ShopPageMemory memory = new ShopPageMemory();
        memory.ownerSaid("Postal PIN: " + PIN_A, false);
        read(memory, "delivery", NOW, PRODUCT + "<div>Delivery to " + PIN_A + " tomorrow</div>");
        assertFalse(memory.begin(ITEM, "delivery", NOW + ShopPageMemory.FRESH_MS - 1).fetch);
        read(memory, "delivery", NOW + ShopPageMemory.FRESH_MS, PRODUCT + "<div>Delivery to " + PIN_A + " on Friday</div>");
        assertFalse(memory.pinQuestion("What is your UPI PIN?"));
        assertTrue(memory.pinQuestion("What is your delivery PIN?"));
        assertTrue(memory.pinAnswer("What is your delivery PIN?", PIN_B));
        ShopPageMemory.Entry refreshed = read(memory, "delivery", NOW + ShopPageMemory.FRESH_MS + 1, PRODUCT);
        assertEquals("", refreshed.fact(ShopPageMemory.Field.DELIVERY, PIN_B));
        assertFalse(memory.begin(ITEM, "delivery", NOW + ShopPageMemory.FRESH_MS + 2).fetch);
    }

    @Test
    public void onlyAnUnambiguousShopLocationIsTakenFromAHandedBackScreen() {
        String field = "[9] EditText \"" + PIN_A + "\" hint=\"Delivery PIN code\" @32,45 {edit}";
        assertEquals(PIN_A, ShopPageMemory.postalPinOnShopScreen(ITEM, field));
        assertEquals(PIN_B, ShopPageMemory.postalPinOnShopScreen(ITEM, "[9] TextView \"Deliver to " + PIN_B + "\""));
        assertEquals("", ShopPageMemory.postalPinOnShopScreen(ITEM, field + "\nEnter your OTP"));
        assertEquals("", ShopPageMemory.postalPinOnShopScreen(ITEM, field + "\nPayment details"));
        assertEquals("", ShopPageMemory.postalPinOnShopScreen(ITEM, field + "\nPassword"));
        assertEquals("", ShopPageMemory.postalPinOnShopScreen(ITEM, field + "\nTextView \"Location: " + PIN_B + "\""));
        assertEquals("", ShopPageMemory.postalPinOnShopScreen(ITEM, field.replace("Delivery PIN code", "Order number")));
        assertEquals("", ShopPageMemory.postalPinOnShopScreen("https://www.flipkart.example/login", field));
        SearchWatch watch = new SearchWatch("Check Atlas Phone delivery", NOW);
        String screen = field + "\nTextView \"Atlas Phone\"\nTextView \"₹12,000\"\nTextView \"Delivery tomorrow\"";
        assertTrue(watch.postalPinAfterHandBack(ITEM, screen, screen).contains("Delivery PIN code for this chat: " + PIN_A));
        ShopPageMemory.Read read = watch.beginProductRead(ITEM, "delivery");
        assertFalse(read.fetch);
        assertTrue(watch.productReadReply(read, null).contains("tomorrow"));
    }

    @Test
    public void aNewWatchReusesOnlyItsChatsPagesAndPin() {
        SearchWatch first = new SearchWatch("Find Atlas Phone. Delivery PIN " + PIN_A, 1);
        ShopPageMemory.Read read = first.beginProductRead(ITEM, "");
        first.productReadReply(read, page(PRODUCT + "<div>Delivery to " + PIN_A + " tomorrow</div>"));
        first.endProductRead(read);
        SearchWatch second = new SearchWatch("When does it arrive?", 2, false, first, () -> 2);
        read = second.beginProductRead(ITEM, "delivery");
        assertFalse(read.fetch);
        assertTrue(second.productReadReply(read, null).contains("tomorrow"));
        assertEquals(PIN_A, second.rememberedPostalPin());
        String prompt = "Text Asha: my pin code is " + PIN_A;
        assertTrue("the owner's own words reach the AI unchanged", SearchWatch.withPostalPinHint(first, "", prompt).startsWith(prompt));
        assertEquals("the whole answer goes on", PIN_A + " and also check Nova Shop",
                first.postalPinAnswer("What is your delivery PIN code?", PIN_A + " and also check Nova Shop"));
        SearchWatch otherChat = new SearchWatch("When does it arrive?", 2);
        assertTrue(otherChat.beginProductRead(ITEM, "delivery").fetch);
        assertEquals("", otherChat.rememberedPostalPin());
    }

    @Test
    public void knownWrongVariantIsNeverPresentedAsChecked() throws Exception {
        SearchWatch watch = new SearchWatch("Atlas Phone 256 GB price", NOW);
        watch.recordShopPage(page(PRODUCT));
        JSONArray items = new JSONArray().put(new JSONObject().put("url", ITEM)
                .put("name", "Atlas Phone").put("variant", "256 GB").put("price", "₹12,000"));
        assertTrue(watch.showPrices(items, "said", new JSONArray()).startsWith("Price list ready"));
        String reply = watch.consumeUnattachedPriceList();
        assertTrue(reply.contains(ShopPage.SEARCH_PAGE_NOTE));
        assertTrue(reply.contains(ITEM));
        assertFalse(reply.contains("256 GB"));
    }

    @Test
    public void readyListUsesFifteenSecondsOfSilenceAndIsOnlyPostedOnce() throws Exception {
        AtomicLong clock = new AtomicLong(NOW);
        SearchWatch watch = new SearchWatch("Atlas Phone price", NOW, true, null, clock::get);
        watch.recordShopPage(page(PRODUCT));
        JSONArray items = new JSONArray().put(new JSONObject().put("url", ITEM).put("name", "Atlas Phone").put("price", "₹12,000"));
        String another = "https://www.amazon.example/dp/B0TEST1234";
        watch.recordSearchUrls(another);
        items.put(new JSONObject().put("url", another).put("name", "Atlas Phone").put("price", "₹13,000"));
        clock.addAndGet(30_000);
        assertTrue(watch.showPrices(items).startsWith("Price list ready"));
        long ready = clock.get();
        assertFalse(watch.readyPricesSilent(false, false, NOW, from -> ready + 14_999 - from));
        assertFalse(watch.readyPricesSilent(true, false, NOW, from -> ready + 15_000 - from));
        assertFalse(watch.readyPricesSilent(false, true, NOW, from -> ready + 15_000 - from));
        assertFalse(watch.readyPricesSilent(false, false, ready + 5_000, from -> ready + 15_000 - from));
        assertTrue(watch.readyPricesSilent(false, false, NOW, from -> ready + 15_000 - from));
        String list = watch.postReadyPrices();
        assertTrue(list.contains("L1  ₹12,000"));
        assertTrue(watch.spokenShopAnswer(list).contains("₹12,000"));
        assertTrue(watch.spokenShopAnswer(list).contains("₹13,000, check before buying"));
        assertNull(watch.consumeUnattachedPriceList());

        SearchWatch more = new SearchWatch("Find the Atlas Phone price and send it to Asha", NOW, true, null, clock::get);
        more.recordShopPage(page(PRODUCT));
        assertTrue(more.showPrices(new JSONArray().put(new JSONObject().put("url", ITEM).put("name", "Atlas Phone")
                .put("price", "₹12,000"))).startsWith("Price list ready"));
        assertFalse("a request with a step after the prices is not ended early",
                more.readyPricesSilent(false, false, NOW, from -> 60_000));
    }
}
