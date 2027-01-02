package app.maya;

import org.junit.Test;

import java.net.InetAddress;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** Fault 4: the first product read keeps everything, follow-ups use it, and a truly missing fact is read once. */
public class ProductFollowUpTest {
    private static final String ITEM = "https://www.flipkart.example/atlas/p/itmTest";
    private static final long NOW = 100_000;
    private static final String PIN_A = "100001";

    private static ShopPage.Result page(String html) {
        return ShopPage.read(ITEM, host -> new InetAddress[]{InetAddress.getByName("93.184.216.34")},
                (url, ms) -> new ShopPage.HttpReply(200, "", "<html><body>" + html + "</body></html>", ""), null);
    }

    private static ShopPageMemory.Entry read(ShopPageMemory memory, String fields, long when, String html) {
        ShopPageMemory.Read read = memory.begin(ITEM, fields, when);
        assertTrue(read.fetch);
        try {
            return memory.keep(page(html), read, when);
        } finally {
            memory.end(read);
        }
    }

    @Test
    public void firstReadKeepsAllBankOffersDeliveryEmiAndOtherFactsForFollowUps() {
        ShopPageMemory memory = new ShopPageMemory();
        memory.ownerSaid("Delivery PIN: " + PIN_A, false);
        String html = "<h1>Atlas Phone (128 GB, Blue)</h1><div>Price: ₹12,000</div><div>M.R.P.: ₹14,000</div>"
                + "<div>Bank offer: ₹1,000 off with Sample One Bank Credit Card</div>"
                + "<div>Bank offer: ₹2,500 instant discount with Sample Two Bank Debit Card</div>"
                + "<div>Bank offer: ₹500 cashback on Sample Three Bank UPI</div>"
                + "<div>Exchange available up to ₹3,000</div>"
                + "<div>EMI starts at ₹1,250 per month</div>"
                + "<div>In stock</div><div>Sold by Test Shop</div>"
                + "<div>Delivery to " + PIN_A + " by Tuesday</div>"
                + "<div>Express delivery to " + PIN_A + " tomorrow</div>"
                + "<div>7 day returns</div><div>1 year warranty</div><div>4.4 out of 5 (312 ratings)</div>";
        ShopPageMemory.Entry entry = read(memory, "", NOW, html);
        for (ShopPageMemory.Field field : new ShopPageMemory.Field[]{
                ShopPageMemory.Field.PRICE, ShopPageMemory.Field.MRP, ShopPageMemory.Field.BANK,
                ShopPageMemory.Field.EXCHANGE, ShopPageMemory.Field.EMI, ShopPageMemory.Field.STOCK,
                ShopPageMemory.Field.SELLER, ShopPageMemory.Field.DELIVERY, ShopPageMemory.Field.RETURNS,
                ShopPageMemory.Field.WARRANTY, ShopPageMemory.Field.RATING}) {
            assertTrue(field.name() + " missing in " + entry.reply(NOW + 1, memory.pin(), true),
                    !entry.fact(field, memory.pin()).isEmpty());
        }
        String reply = entry.reply(NOW + 60_000, memory.pin(), true);
        for (String expected : new String[]{"Sample One Bank Credit Card", "₹1,000", "Sample Two Bank Debit Card",
                "₹2,500", "Sample Three Bank UPI", "₹500", "EMI starts at ₹1,250 per month",
                "Tuesday", "tomorrow", "chat's postal PIN", "M.R.P.", "₹14,000", "₹3,000", "Test Shop",
                "In stock", "1 year warranty", "4.4 out of 5"}) {
            assertTrue(expected + " missing in " + reply, reply.contains(expected));
        }
        for (String fields : new String[]{"delivery", "bank", "emi", "delivery,bank,emi", "mrp,seller,warranty,rating"}) {
            assertFalse("follow-up on " + fields + " must use kept facts, not open the page again",
                    memory.begin(ITEM, fields, NOW + 61_000).fetch);
        }
        assertTrue(entry.reply(NOW + 61_000, memory.pin(), true).contains("kept in this chat"));
    }

    @Test
    public void trulyMissingFactIsReadAgainOnlyOnceAndSaysSo() {
        ShopPageMemory memory = new ShopPageMemory();
        ShopPageMemory.Entry first = read(memory, "", NOW, "<h1>Atlas Phone</h1><div>Price: ₹12,000</div><div>In stock</div>");
        assertTrue(first.reply(NOW, "", true).contains("Not on the page:"));
        ShopPageMemory.Read again = memory.begin(ITEM, "warranty", NOW + 1);
        assertTrue("a missing fact opens the page once", again.fetch);
        ShopPageMemory.Entry second;
        try {
            second = memory.keep(page("<h1>Atlas Phone</h1><div>Price: ₹12,000</div><div>In stock</div>"), again, NOW + 1);
        } finally {
            memory.end(again);
        }
        String reply = second.reply(NOW + 2, "", false);
        assertTrue(reply, reply.contains("Read this page again once"));
        assertTrue(reply, reply.contains("Warranty"));
        assertTrue(reply, reply.contains("Requested fields checked and absent"));
        assertFalse("same missing fact is never opened again in this job",
                memory.begin(ITEM, "warranty", NOW + 3).fetch);
        assertEquals("In stock", second.facts.get(ShopPageMemory.Field.STOCK));
    }
}

