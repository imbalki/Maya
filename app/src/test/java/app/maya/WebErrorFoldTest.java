package app.maya;

import org.json.JSONObject;
import org.junit.Test;

import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** S1: a failed web fetch's StatusCode error is folded like other failed pages, behind a tap. */
public class WebErrorFoldTest {
    @Test
    public void statusCodeErrorsAreWebErrors() {
        assertTrue(WebDigest.errorIsWeb("StatusCode: non 2xx status code (404 GET https://example.com/x)"));
        assertTrue(WebDigest.errorIsWeb("statuscode: non 2xx status code (403)"));
        assertFalse(WebDigest.errorIsWeb("Something else went wrong"));
        assertFalse(WebDigest.errorIsWeb(null));
    }

    @Test
    public void failedFetchUnderAnyNameFoldsIntoOnePlainLine() throws Exception {
        Work w = Work.fromJson(new JSONObject("{\"k\":6,\"t\":\"fetch\",\"p\":\"Used fetch\","
                + "\"s\":\"StatusCode: non 2xx status code (404 GET https://example.com/x)\",\"f\":true}"));
        assertTrue(WebDigest.check(w));
        WebDigest.Tally t = WebDigest.tally(Collections.singletonList(WebDigest.step(w, w.failed)));
        assertEquals("Checked 1 page, 1 did not open", WebDigest.line(t, false));

        Work bash = Work.fromJson(new JSONObject("{\"k\":3,\"t\":\"Bash\",\"p\":\"Ran curl\","
                + "\"s\":\"StatusCode: non 2xx status code (404)\",\"f\":true}"));
        assertFalse("a shell command is not hidden as a web check", WebDigest.check(bash));
    }
}
