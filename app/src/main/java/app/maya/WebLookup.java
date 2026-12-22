package app.maya;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * AG-1, phone test 20 (Maya's browser opened on the phone before "Which iPhone 17?" was asked): the clarify question's
 * lookup reads the brand's lineup page and a store's search page silently, over plain HTTPS, all at once, within a
 * time cap (web_lookup): nothing shows on the phone, nothing is signed in to, no cookies are kept. Each page comes back
 * as its words (Lineup.text). Pages that don't answer in time are left out.
 */
final class WebLookup {
    private static final int MAX_BYTES = 1_500_000;
    private static final int MAX_TEXT = 60_000;
    private static final String AGENT = "Mozilla/5.0 (Linux; Android 11; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) "
            + "Chrome/120.0.0.0 Mobile Safari/537.36";

    private WebLookup() {
    }

    /** {"pages":[{"url","text"}]} for the https addresses in urls, read within budget ms (at most 12 s). */
    static String fetch(JSONArray urls, long budget) {
        return fetch(urls, budget, false);
    }

    /**
     * As above; links (AG-1, phone test 21: Flipkart's search page gave Maya's browser no product cards): each page also
     * with its links to products' own pages ({"links":[[words, address]…]}, Lineup.productLinks).
     */
    static String fetch(JSONArray urls, long budget, boolean links) {
        long ms = Math.max(2000, Math.min(budget <= 0 ? 10_000 : budget, 12_000));
        List<String> list = new ArrayList<>();
        for (int i = 0; urls != null && i < urls.length() && list.size() < 4; i++) {
            String u = urls.optString(i, "").trim();
            if (u.startsWith("https://") && !list.contains(u)) list.add(u);
        }
        JSONArray pages = new JSONArray();
        if (list.isEmpty()) return wrap(pages);
        ExecutorService ex = Executors.newFixedThreadPool(list.size());
        long end = System.currentTimeMillis() + ms;
        try {
            List<Future<String>> fs = new ArrayList<>();
            for (final String u : list) fs.add(ex.submit(() -> get(u, (int) ms)));
            for (int i = 0; i < fs.size(); i++) {
                long left = end - System.currentTimeMillis();
                String html = null;
                try {
                    if (left > 0) html = fs.get(i).get(left, TimeUnit.MILLISECONDS);
                } catch (Exception ignored) {
                    fs.get(i).cancel(true);
                }
                if (html == null || html.isEmpty()) continue;
                String text = app.maya.web.Lineup.text(html);
                if (text.length() > MAX_TEXT) text = text.substring(0, MAX_TEXT);
                try {
                    JSONObject pg = new JSONObject().put("url", list.get(i)).put("text", text);
                    if (links) {
                        JSONArray ls = new JSONArray();
                        for (kotlin.Pair<String, String> l : app.maya.web.Lineup.productLinks(html, list.get(i)))
                            ls.put(new JSONArray().put(l.getFirst()).put(l.getSecond()));
                        pg.put("links", ls);
                    }
                    pages.put(pg);
                } catch (Exception ignored) {
                }
            }
        } finally {
            ex.shutdownNow();
        }
        return wrap(pages);
    }

    private static String wrap(JSONArray pages) {
        try {
            return new JSONObject().put("pages", pages).toString();
        } catch (Exception e) {
            return "{\"pages\":[]}";
        }
    }

    private static String get(String u, int ms) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(u).openConnection();
        try {
            c.setConnectTimeout(ms);
            c.setReadTimeout(ms);
            c.setInstanceFollowRedirects(true);
            c.setUseCaches(false);
            c.setRequestProperty("User-Agent", AGENT);
            c.setRequestProperty("Accept", "text/html,application/xhtml+xml");
            c.setRequestProperty("Accept-Language", "en-IN,en;q=0.9");
            if (c.getResponseCode() / 100 != 2) return null;
            try (InputStream in = c.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[16_384];
                int n;
                while ((n = in.read(buf)) > 0 && out.size() < MAX_BYTES) {
                    if (Thread.currentThread().isInterrupted()) return null;
                    out.write(buf, 0, n);
                }
                return new String(out.toByteArray(), StandardCharsets.UTF_8);
            }
        } finally {
            c.disconnect();
        }
    }
}
