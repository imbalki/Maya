package app.maya;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;

import java.util.List;

import app.maya.web.PageTextCard;

/**
 * AG-1, phone test 20: the "page text" card (PageTextCard) drawn as a picture: the product page's title, price and
 * address on white, labelled so it reads as words taken from the page, not a screenshot.
 */
final class PageTextImage {
    private PageTextImage() {
    }

    static Bitmap render(String store, String title, String price, String url) {
        List<PageTextCard.Block> blocks = PageTextCard.blocks(store == null ? "" : store, title == null ? "" : title,
                price == null ? "" : price, url == null ? "" : url);
        if (blocks.isEmpty()) return null;
        int w = 1080;
        int h = 1080;
        int pad = 64;
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(b);
        cv.drawColor(Color.WHITE);
        Paint band = new Paint();
        band.setColor(0xFFF1EDE7);
        cv.drawRect(0, 0, w, 150, band);
        float y = pad;
        for (PageTextCard.Block k : blocks) {
            final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            switch (k.getSize()) {
                case 1: p.setTextSize(34); p.setColor(0xFF6B6259); break;
                case 2: p.setTextSize(44); p.setColor(0xFF222222); p.setTypeface(Typeface.DEFAULT_BOLD); y += 40; break;
                case 3: p.setTextSize(50); p.setColor(0xFF111111); break;
                case 4: p.setTextSize(84); p.setColor(0xFF0B6E4F); p.setTypeface(Typeface.DEFAULT_BOLD); break;
                default: p.setTextSize(32); p.setColor(0xFF2A5DB0); break;
            }
            List<String> lines = app.maya.lite.TableLayout.wrap(k.getText(), w - 2f * pad, k.getMaxLines(), s -> p.measureText(s));
            Paint.FontMetrics fm = p.getFontMetrics();
            float lh = fm.descent - fm.ascent;
            for (String line : lines) {
                y += lh;
                if (y > h - pad) break;
                cv.drawText(line, pad, y - fm.descent, p);
            }
            y += 22;
        }
        return b;
    }
}
