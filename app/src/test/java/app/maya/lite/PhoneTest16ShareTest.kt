package app.maya.lite

import app.maya.web.ProductCards
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * AG-1, AP-1, phone test 15 (share_table: the WhatsApp text had prices only, ₹ became a payment shortcut, the table's
 * picture stayed on WhatsApp's send screen, and Apple's row was its general page's price).
 */
class PhoneTest16ShareTest {
    private fun table() = PriceTable().apply {
        put(PriceTable.Row("Amazon", "Apple 2025 MacBook Pro M5 Pro, 48GB, 1TB", "₹3,16,990", "https://www.amazon.in/dp/B0FAKE1234"))
        put(PriceTable.Row("Flipkart", "Apple MacBook Pro M5 24GB 1TB", "₹2,59,900", "https://www.flipkart.com/x/p/itm1?pid=COM1",
            closest = "24GB RAM (wanted 48GB)"))
        put(PriceTable.Row("Croma", "", "", "", PriceTable.NOT_FOUND))
        put(PriceTable.Row("Apple Store", "MacBook Pro 14-inch M5", "₹2,39,900", "https://www.apple.com/in/shop/buy-mac/macbook-pro",
            starting = true))
    }

    @Test
    fun ag1_pt16_whatsappText_storeProductRsPriceFullLink_closestStartingNotFound() {
        val w = table().whatsappText("Prices: MacBook Pro M5 48GB/1TB")
        val lines = w.lines()
        assertEquals("*Prices: MacBook Pro M5 48GB/1TB*", lines[0])
        assertEquals("1. Amazon: Apple 2025 MacBook Pro M5 Pro, 48GB, 1TB, Rs 3,16,990, https://www.amazon.in/dp/B0FAKE1234", lines[1])
        assertEquals("2. Flipkart: Apple MacBook Pro M5 24GB 1TB (closest match: 24GB RAM, wanted 48GB), Rs 2,59,900, " +
            "https://www.flipkart.com/x/p/itm1?pid=COM1", lines[2])
        assertEquals("3. Croma: not found", lines[3])
        assertEquals("4. Apple Store: MacBook Pro 14-inch M5, starting price Rs 2,39,900, https://www.apple.com/in/shop/buy-mac/macbook-pro", lines[4])
        assertEquals(PriceTable.SOURCE_NOTE, lines.last())
        // no ₹ (WhatsApp's payment shortcut), every link whole and at its line's end
        assertFalse(w, w.contains("₹"))
        for (l in lines.drop(1).filter { it.contains("http") }) assertTrue(l, Regex("https://\\S+$").containsMatchIn(l))
    }

    @Test
    fun ag1_pt16_chatAndPicture_keepRupeeSign_showClosestAndStarting() {
        val t = table()
        val md = t.markdown("T")
        assertTrue(md, md.contains("| Flipkart | Apple MacBook Pro M5 24GB 1TB (closest match: 24GB RAM, wanted 48GB) | ₹2,59,900 |"))
        assertTrue(md, md.contains("| Apple Store | MacBook Pro 14-inch M5 | ₹2,39,900 (starting price) |"))
        assertEquals("₹2,39,900 (starting price)", t.imageCells()[3][2])
        assertTrue(t.imageCells()[1][1].endsWith("(closest match: 24GB RAM, wanted 48GB)"))
        // the picture is drawn from the JSON: closest and starting go with it
        val j = t.toJson("T").getJSONArray("rows")
        assertEquals("24GB RAM (wanted 48GB)", j.getJSONObject(1).getString("closest"))
        assertTrue(j.getJSONObject(3).getBoolean("starting"))
        assertTrue(t.summary("x").contains("Apple Store: ₹2,39,900 (starting price)"))
    }

    @Test
    fun ag1_pt16_rupees_andClosestWords() {
        assertEquals("Rs 3,16,990", PriceTable.rupees("₹3,16,990"))
        assertEquals("Rs 2,82,900", PriceTable.rupees("₹ 2,82,900"))
        assertEquals("24GB RAM, wanted 48GB, 512GB storage, wanted 1TB",
            PriceTable.closestWords("24GB RAM (wanted 48GB), 512GB storage (wanted 1TB)"))
    }

    @Test
    fun ap1_pt16_jid_fromTheContactsNumber() {
        assertEquals("919876543210@s.whatsapp.net", WhatsAppShare.jid("+91 98765 43210"))
        assertEquals("919876543210@s.whatsapp.net", WhatsAppShare.jid("+91-98765-43210"))
        assertNull(WhatsAppShare.jid("98765 43210")) // no country code: WhatsApp would guess
        assertNull(WhatsAppShare.jid(null))
        assertEquals("919876543210@s.whatsapp.net", ScreenshotShare.jid("919876543210"))
    }

    @Test
    fun ag1_pt16_longMessage_typedWhole_andAShortReadBackIsCaught() {
        assertTrue(WhatsAppShare.typeWhole("1. Amazon: x, Rs 1, https://a.in/dp/X"))
        assertTrue(WhatsAppShare.typeWhole("line one\nline two"))
        assertTrue(WhatsAppShare.typeWhole("x".repeat(121)))
        assertFalse(WhatsAppShare.typeWhole("Test message from Maya, please ignore"))
        assertTrue(WhatsAppShare.typedShort("Typed 900 characters. The field now reads “*Prices* 1. Amazon…”: check it with read_screen."))
        assertFalse(WhatsAppShare.typedShort("Typed 900 characters."))
        assertTrue(WhatsAppShare.looksLikeTable("Amazon ₹2,89,900\nFlipkart ₹2,84,990"))
        assertFalse(WhatsAppShare.looksLikeTable("Test message from Maya, please ignore"))
        assertFalse(WhatsAppShare.looksLikeTable("Amazon has it for ₹2,89,900"))
    }

    @Test
    fun ag1_ap1_pt16_previewSend_isFoundByItsDescription() {
        val s = LiteScreen.parse(PREVIEW)
        assertTrue(WhatsAppShare.preview(s))
        assertEquals(3, WhatsAppShare.sendOn(s)!!.id)
        // the contact list with a contact ticked: its green arrow
        val picker = LiteScreen.parse(PICKER)
        assertFalse(WhatsAppShare.preview(picker))
        assertEquals(9, WhatsAppShare.sendOn(picker)!!.id)
        assertEquals(2, WhatsAppShare.searchButton(picker)!!.id)
        // the chat after the send: no Send (the mic), and the picture shows in it
        val chat = LiteScreen.parse(CHAT_WITH_PICTURE)
        assertNull(WhatsAppShare.sendOn(chat))
        assertTrue(WhatsAppShare.pictureInChat(chat, "Prices: MacBook Pro M5 (table)"))
        assertTrue(WhatsAppShare.pictureInChat(LiteScreen.parse(CHAT_PHOTO_ONLY), ""))
        assertFalse(WhatsAppShare.pictureInChat(s, "Prices: MacBook Pro M5 (table)"))
        // another app's Send is never taken for WhatsApp's
        assertNull(WhatsAppShare.sendOn(LiteScreen.parse(OTHER_APP)))
    }

    @Test
    fun ag1_pt16_startingPrice_fromThePage_andApplesGeneralPage() {
        assertTrue(PriceText.startsFrom("₹1,69,900", "14-inch MacBook Pro From ₹1,69,900.00 or ₹16,075/mo."))
        assertTrue(PriceText.startsFrom("₹2,39,900", "MacBook Pro — Starting at Rs. 2,39,900"))
        assertFalse(PriceText.startsFrom("₹2,49,900", "MacBook Pro 14-inch, 24GB, 1TB ₹2,49,900.00 Select"))
        val card = ProductCards.card("""<div class="rf-hcard"><h3>MacBook Pro 14-inch M5 chip, 16GB, 512GB</h3><span class="price">From ₹1,69,900.00</span>""" +
            """<a href="/in/shop/buy-mac/macbook-pro/14-inch-m5">Select</a></div>""", "https://www.apple.com/in/shop/buy-mac/macbook-pro")!!
        assertEquals("₹1,69,900", card.price)
        assertTrue(card.starting)
        assertTrue(StoreResearch.appleGeneralPage("https://www.apple.com/in/macbook-pro/"))
        assertTrue(StoreResearch.appleGeneralPage("https://www.apple.com/in/shop/buy-mac/macbook-pro"))
        assertFalse(StoreResearch.appleGeneralPage("https://www.apple.com/in/shop/buy-mac/macbook-pro/14-inch-space-black-m5-pro-48gb-1tb"))
        assertFalse(StoreResearch.appleGeneralPage("https://www.amazon.in/macbook-pro"))
    }

    companion object {
        private const val PREVIEW = "## App window [com.whatsapp] \"WhatsApp\" (active)\n[0] TextView \"big friend\" @200,100\n" +
            "[1] ImageView desc=\"Photo\" @360,700\n[2] EditText \"Add a caption…\" (hint) @300,1400 {click edit focused}\n" +
            "[3] ImageButton desc=\"Send\" @650,1400 {click}"
        private const val PICKER = "## App window [com.whatsapp] \"Send to…\" (active)\n[1] TextView \"Send to…\" @100,80\n" +
            "[2] ImageButton desc=\"Search\" @650,80 {click}\n[3] TextView \"Frequently contacted\" @100,200\n" +
            "[4] TextView \"big friend\" @200,300 {click}\n[5] TextView \"Mom\" @200,400 {click}\n" +
            "[8] TextView \"big friend\" @100,1300\n[9] ImageButton desc=\"Send\" @650,1350 {click}"
        private const val CHAT_WITH_PICTURE = "## App window [com.whatsapp] \"WhatsApp\" (active)\n[0] TextView \"big friend\" @200,100\n" +
            "[1] ImageView desc=\"Photo\" @360,700 {click}\n[2] TextView \"Prices: MacBook Pro M5 (table)\" @360,900\n" +
            "[3] EditText \"Message\" (hint) @300,1400 {click edit}\n[4] ImageButton desc=\"Voice message\" @650,1400 {click}"
        private const val CHAT_PHOTO_ONLY = "## App window [com.whatsapp] \"WhatsApp\" (active)\n[0] TextView \"big friend\" @200,100\n" +
            "[1] ImageView desc=\"Photo\" @360,700 {click}\n" +
            "[3] EditText \"Message\" (hint) @300,1400 {click edit}\n[4] ImageButton desc=\"Voice message\" @650,1400 {click}"
        private const val OTHER_APP = "## App window [com.google.android.apps.messaging] \"Messages\" (active)\n" +
            "[1] EditText \"hi\" @300,1400 {click edit focused}\n[2] ImageButton desc=\"Send SMS\" @650,1400 {click}"
    }
}
