package app.maya;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.Assert.assertEquals;

/** S2: the same finished file shows once under an answer, named or saved, even under another name. */
public class ReplyFilesTest {
    private static String stem(String id) {
        String n = id.replaceFirst("^[0-9a-f]+_", "");
        return n.replaceAll("\\.[A-Za-z0-9]{1,5}$", "").toLowerCase();
    }

    @Test
    public void sameNameUnderBothSourcesShowsOnce() {
        assertEquals(Collections.singletonList("a1_page.png"), ReplyFiles.merge(
                Collections.singletonList("a1_page.png"),
                Collections.singletonList("b2_page.jpg"), ReplyFilesTest::stem, id -> "fp:" + stem(id)));
    }

    @Test
    public void sameBytesUnderAnotherNameShowsOnce() {
        assertEquals(Collections.singletonList("a1_page.png"), ReplyFiles.merge(
                Collections.singletonList("a1_page.png"),
                Collections.singletonList("b2_website_final.png"), ReplyFilesTest::stem, id -> "same"));
    }

    @Test
    public void differentFilesBothShowAndDuplicatesInSavedGo() {
        assertEquals(Arrays.asList("a1_page.png", "b2_report.pdf", "c3_chart.png"), ReplyFiles.merge(
                Collections.singletonList("a1_page.png"),
                Arrays.asList("b2_report.pdf", "b2_report.pdf", "c3_chart.png"),
                ReplyFilesTest::stem, id -> "fp:" + stem(id)));
    }
}
