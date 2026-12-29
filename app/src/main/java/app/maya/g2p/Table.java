package app.maya.g2p;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/** A sorted "key TAB value" file kept as one byte array and searched in place (little memory, fast to load). */
final class Table {
    private final byte[] data;
    private final int[] starts;

    Table(byte[] data) {
        this.data = data;
        int n = 0;
        for (byte b : data) if (b == '\n') n++;
        starts = new int[n];
        int line = 0, from = 0;
        for (int i = 0; i < data.length; i++) {
            if (data[i] == '\n') {
                starts[line++] = from;
                from = i + 1;
            }
        }
    }

    String get(String key) {
        byte[] k = key.getBytes(StandardCharsets.UTF_8);
        int lo = 0, hi = starts.length - 1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            int p = starts[mid], i = 0;
            while (i < k.length && data[p + i] != '\t' && data[p + i] == k[i]) i++;
            int c;
            if (i == k.length) c = data[p + i] == '\t' ? 0 : 1;
            else c = data[p + i] == '\t' ? -1 : (data[p + i] & 255) - (k[i] & 255);
            if (c == 0) {
                int s = p + i + 1, e = s;
                while (data[e] != '\n') e++;
                return new String(Arrays.copyOfRange(data, s, e), StandardCharsets.UTF_8);
            }
            if (c < 0) lo = mid + 1;
            else hi = mid - 1;
        }
        return null;
    }
}
