package app.maya.web

/**
 * AG-1, phone test 20 (Croma's picture kept coming out black): when the product page's picture can't be taken (blank
 * after every way of drawing it), Maya sends a card made from the page's own words instead: its title, price and
 * address, plainly labelled "page text" so nobody takes it for a screenshot. [fileName] marks such a card in its name,
 * [isCard] reads the mark (the WhatsApp caption then says "page text"), [blocks] lays its words out. Pure; the drawing
 * is Android's (PageTextImage).
 */
object PageTextCard {
    /** The words that label it, on the card and in its caption. */
    const val LABEL = "page text"

    /** "Maya_pagetext_croma_20261222_101500.jpg". */
    @JvmStatic
    fun fileName(store: String?, stamp: String): String {
        val s = store?.lowercase()?.replace(Regex("[^a-z0-9]+"), "")?.take(20).orEmpty().ifEmpty { "store" }
        return "Maya_pagetext_${s}_$stamp.jpg"
    }

    /** Is this picture (its share name) a page-text card? */
    @JvmStatic
    fun isCard(name: String?): Boolean = name?.trim()?.startsWith("Maya_pagetext_") == true

    /** One block of the card: its words, how big (1 the label, 2 the store, 3 the title, 4 the price, 5 the address), lines at most. */
    data class Block(val text: String, val size: Int, val maxLines: Int)

    /** The card's blocks, top to bottom; empty when there is nothing to show (no title, price or address). */
    @JvmStatic
    fun blocks(store: String, title: String, price: String, url: String): List<Block> {
        val t = title.replace(Regex("\\s+"), " ").trim().take(300)
        val p = price.trim().take(40)
        val u = url.trim().take(400)
        if (t.isEmpty() && p.isEmpty() && u.isEmpty()) return emptyList()
        val out = mutableListOf(Block("Page text (the page's picture didn't come out)", 1, 2))
        if (store.isNotBlank()) out += Block(store.trim().take(40), 2, 1)
        if (t.isNotEmpty()) out += Block(t, 3, 4)
        if (p.isNotEmpty()) out += Block(p, 4, 1)
        if (u.isNotEmpty()) out += Block(u, 5, 4)
        return out
    }
}
