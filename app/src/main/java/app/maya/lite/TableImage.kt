package app.maya.lite

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * AG-1, phone test 14: the price table as a clean picture (the "screenshot of the table" sent on WhatsApp and kept in
 * the phone's Pictures/Maya): the title, the columns Store / Product / Price / Link (short), a light background, a
 * soft peach header row (Maya's icon colour), lines between rows, readable on a phone. Text is laid out by
 * [TableLayout]; this draws it.
 */
object TableImage {
    private const val WIDTH = 1080
    private const val PAD = 44f
    private val HEADERS = listOf("Store", "Product", "Price", "Link")
    /** Each column's share of the table's width. */
    private val SHARES = floatArrayOf(0.19f, 0.39f, 0.19f, 0.23f)

    private val BG = Color.parseColor("#FFFBF7")
    private val PEACH = Color.parseColor("#EED1BF")
    private val ZEBRA = Color.parseColor("#FBF2EA")
    private val LINE = Color.parseColor("#E6D6CA")
    private val INK = Color.parseColor("#2A2522")
    private val MUTED = Color.parseColor("#7A6E66")
    private val PRICE = Color.parseColor("#1E6B45")

    /** Draws the table that [o] holds ({"title":…, "rows":[{store, product, price, link, note}]}). */
    @JvmStatic
    fun render(o: JSONObject): Bitmap {
        val title = o.optString("title").trim().ifEmpty { "Price comparison" }
        val rows = o.optJSONArray("rows") ?: JSONArray()
        val table = PriceTable()
        for (i in 0 until rows.length()) {
            val r = rows.optJSONObject(i) ?: continue
            table.put(PriceTable.Row(r.optString("store"), r.optString("product"), r.optString("price"),
                r.optString("link"), r.optString("note"), r.optString("closest"), r.optBoolean("starting"), variant = r.optString("variant")))
        }
        val cells = table.imageCells()
        val found = table.all.map { it.found }

        val titleP = paint(52f, INK, bold = true)
        val subP = paint(30f, MUTED)
        val headP = paint(34f, INK, bold = true)
        val cellP = paint(32f, INK)
        val storeP = paint(32f, INK, bold = true)
        val priceP = paint(34f, PRICE, bold = true)
        val noteP = paint(30f, MUTED).apply { typeface = Typeface.create(Typeface.DEFAULT, Typeface.ITALIC) }
        val linkP = paint(28f, Color.parseColor("#3D5BA9"))

        val inner = WIDTH - 2 * PAD
        val widths = SHARES.map { it * inner }
        val cellPad = 16f
        val lineH = 42f
        val titleLines = TableLayout.wrap(title, inner, 2) { titleP.measureText(it) }
        val sub = SimpleDateFormat("d MMM yyyy, h:mm a", Locale.ENGLISH).format(Date()) + " · " + PriceTable.SOURCE_NOTE

        // every row's lines, and its height
        val laid = cells.mapIndexed { i, row ->
            row.mapIndexed { c, text ->
                val p = when {
                    c == 0 -> storeP
                    c == 2 -> if (found[i]) priceP else noteP
                    c == 3 -> linkP
                    else -> cellP
                }
                TableLayout.wrap(text, widths[c] - 2 * cellPad, if (c == 1) 3 else 2) { p.measureText(it) }
            }
        }
        val rowHeights = laid.map { r -> r.maxOf { it.size } * lineH + 2 * cellPad + 6f }
        val headH = lineH + 2 * cellPad + 4f
        val top = PAD + titleLines.size * 62f + 76f
        val height = (top + headH + rowHeights.sum() + PAD + 60f).toInt()

        val bmp = Bitmap.createBitmap(WIDTH, height, Bitmap.Config.ARGB_8888)
        val cv = Canvas(bmp)
        cv.drawColor(BG)
        var y = PAD + 50f
        for (l in titleLines) {
            cv.drawText(l, PAD, y, titleP)
            y += 62f
        }
        cv.drawText(sub, PAD, y - 18f, subP)

        // the frame, the header row
        val frame = RectF(PAD, top, WIDTH - PAD, top + headH + rowHeights.sum())
        val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        fill.color = Color.WHITE
        cv.drawRoundRect(frame, 22f, 22f, fill)
        cv.save()
        val clip = android.graphics.Path().apply { addRoundRect(frame, 22f, 22f, android.graphics.Path.Direction.CW) }
        cv.clipPath(clip)
        fill.color = PEACH
        cv.drawRect(PAD, top, WIDTH - PAD, top + headH, fill)
        var x = PAD
        for (c in HEADERS.indices) {
            cv.drawText(HEADERS[c], x + cellPad, top + cellPad + 32f, headP)
            x += widths[c]
        }
        var ry = top + headH
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = LINE; strokeWidth = 2f }
        for (i in laid.indices) {
            if (i % 2 == 1) {
                fill.color = ZEBRA
                cv.drawRect(PAD, ry, WIDTH - PAD, ry + rowHeights[i], fill)
            }
            x = PAD
            for (c in laid[i].indices) {
                val p = when {
                    c == 0 -> storeP
                    c == 2 -> if (found[i]) priceP else noteP
                    c == 3 -> linkP
                    else -> cellP
                }
                var ty = ry + cellPad + 32f
                for (l in laid[i][c]) {
                    cv.drawText(l, x + cellPad, ty, p)
                    ty += lineH
                }
                x += widths[c]
            }
            ry += rowHeights[i]
            if (i < laid.size - 1) cv.drawLine(PAD, ry, WIDTH - PAD, ry, line)
        }
        cv.restore()
        line.style = Paint.Style.STROKE
        cv.drawRoundRect(frame, 22f, 22f, line)
        cv.drawText("Made with Maya. Full links are in the message.", PAD, height - PAD + 4f, subP)
        return bmp
    }

    private fun paint(size: Float, color: Int, bold: Boolean = false) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = size
        this.color = color
        if (bold) typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
}
