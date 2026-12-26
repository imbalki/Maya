package app.maya;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.util.Map;

import static org.junit.Assert.*;

/** E6: what a sign-in's answers mean, which model may be offered and at what price, what the screens say. */
public class MayaAccountLogicTest {
    private static final String ISS = "https://issuer.example";

    private static MayaAccountLogic.Callback back(String query, String state, String issuer) {
        return MayaAccountLogic.callback(MayaAccountLogic.query(query), state, issuer);
    }

    @Test
    public void onlyTheWaitingSignInsOwnAnswerCounts() {
        assertEquals(MayaAccountLogic.Callback.CODE, back("state=s1&code=c1", "s1", null));
        assertEquals(MayaAccountLogic.Callback.IGNORE, back("state=other&code=c1", "s1", null));
        assertEquals(MayaAccountLogic.Callback.IGNORE, back("code=c1", "s1", null));
        assertEquals(MayaAccountLogic.Callback.IGNORE, back("state=&code=c1", "", null));
        assertEquals(MayaAccountLogic.Callback.IGNORE, back("state=s1&code=c1", null, null));
        assertEquals(MayaAccountLogic.Callback.IGNORE, back(null, "s1", null));
        assertEquals(MayaAccountLogic.Callback.DENIED, back("state=s1&error=access_denied", "s1", null));
        assertEquals(MayaAccountLogic.Callback.DENIED, back("state=s1&error=x&code=c1", "s1", null));
        assertEquals(MayaAccountLogic.Callback.DENIED, back("state=s1&code=", "s1", null));
    }

    @Test
    public void anotherIssuersAnswerIsTurnedAway() {
        assertEquals(MayaAccountLogic.Callback.CODE, back("state=s&code=c&iss=https%3A%2F%2Fissuer.example", "s", ISS));
        assertEquals(MayaAccountLogic.Callback.IGNORE, back("state=s&code=c&iss=https%3A%2F%2Fother.example", "s", ISS));
        assertEquals(MayaAccountLogic.Callback.IGNORE, back("state=s&code=c", "s", ISS));
    }

    @Test
    public void queryDecodesAndSkipsBrokenPairs() {
        Map<String, String> q = MayaAccountLogic.query("a=1%202&=x&b&c=%zz&d=");
        assertEquals("1 2", q.get("a"));
        assertEquals("", q.get("d"));
        assertEquals(2, q.size());
    }

    @Test
    public void aGrantNeedsBothPassesAndNeverPrintsThem() {
        String ok = "{\"access_token\":\"made-up-a\",\"refresh_token\":\"made-up-r\",\"token_type\":\"Bearer\",\"expires_in\":600}";
        MayaAccountLogic.Grant g = MayaAccountLogic.grant("client", ok, 1_000);
        assertNotNull(g);
        assertEquals(601_000, g.expiresAt);
        assertEquals("Grant", g.toString());
        MayaAccountLogic.Grant again = MayaAccountLogic.Grant.parse(g.json());
        assertEquals("made-up-a", again.access);
        assertEquals("made-up-r", again.refresh);
        assertEquals("client", again.client);
        assertEquals(601_000, again.expiresAt);
        assertNull(MayaAccountLogic.grant("client", ok.replace("made-up-r", ""), 0));
        assertNull(MayaAccountLogic.grant("client", ok.replace("made-up-a", ""), 0));
        assertNull(MayaAccountLogic.grant("client", ok.replace("Bearer", "DPoP"), 0));
        assertNull(MayaAccountLogic.grant("client", ok.replace("600", "0"), 0));
        assertNull(MayaAccountLogic.grant("client", "not json", 0));
        assertNull(MayaAccountLogic.Grant.parse("{}"));
        assertNull(MayaAccountLogic.Grant.parse(null));
    }

    @Test
    public void aPassIsRenewedBeforeItEnds() {
        MayaAccountLogic.Grant g = new MayaAccountLogic.Grant("c", "a", "r", 600_000);
        assertFalse(g.needsRenewal(0));
        assertTrue(g.needsRenewal(600_000 - MayaAccountLogic.RENEW_BEFORE_MS));
        assertTrue(g.valid(599_999));
        assertFalse(g.valid(600_000));
        assertTrue(g.expired().needsRenewal(0));
        assertFalse(g.expired().valid(0));
        assertEquals("r", g.expired().refresh);
    }

    @Test
    public void aUsedRenewalPassIsNeverSentTwice() {
        assertEquals(MayaAccountLogic.Renewal.RENEWED, MayaAccountLogic.renewal(true, 200, true));
        assertEquals(MayaAccountLogic.Renewal.LATER, MayaAccountLogic.renewal(false, 0, false));
        assertEquals(MayaAccountLogic.Renewal.LATER, MayaAccountLogic.renewal(true, 429, false));
        for (int status : new int[]{0, 200, 302, 400, 401, 500, 503}) {
            assertEquals("" + status, MayaAccountLogic.Renewal.ENDED, MayaAccountLogic.renewal(true, status, false));
        }
    }

    private static JSONObject listed(String id, String in, String out) throws Exception {
        JSONObject from = new JSONObject().put("id", id), to = new JSONObject().put("id", id);
        if (in != null) from.put("pricing", new JSONObject().put("prompt", in).put("completion", out));
        MayaAccountLogic.keepPrice(from, to);
        return to;
    }

    @Test
    public void pricesAreKeptPerMillionAndNeverGuessed() throws Exception {
        JSONObject m = listed("a/b", "0.00000025", "0.0000011");
        assertEquals(0.25, m.getDouble("price_in"), 1e-9);
        assertEquals(1.1, m.getDouble("price_out"), 1e-9);
        assertFalse(MayaAccountLogic.free(m));
        assertFalse(MayaAccountLogic.hasPrice(listed("a/b", null, null)));
        assertFalse(MayaAccountLogic.hasPrice(listed("a/b", "-1", "-1")));
        assertFalse(MayaAccountLogic.hasPrice(listed("a/b", "free", "0")));
        assertFalse(MayaAccountLogic.hasPrice(listed("a/b", "NaN", "0")));
    }

    @Test
    public void freeNeedsAZeroPriceAndTheServiceSayingSo() throws Exception {
        assertTrue(MayaAccountLogic.free(listed("a/b:free", "0", "0")));
        assertFalse("a zero price alone", MayaAccountLogic.free(listed("a/b", "0", "0")));
        assertFalse("a name alone", MayaAccountLogic.free(listed("a/b:free", "0.000001", "0")));
        assertFalse("no price", MayaAccountLogic.free(listed("a/b:free", null, null)));
        assertFalse(MayaAccountLogic.free(null));
    }

    @Test
    public void dollarsAreShortAndNeverRoundedToNothing() {
        assertEquals("$0", MayaAccountLogic.dollars(0));
        assertEquals("$3", MayaAccountLogic.dollars(3));
        assertEquals("$0.25", MayaAccountLogic.dollars(0.25));
        assertEquals("$0.075", MayaAccountLogic.dollars(0.075));
        assertEquals("$0.0001", MayaAccountLogic.dollars(0.0001));
        assertEquals("under $0.0001", MayaAccountLogic.dollars(0.00001));
    }

    @Test
    public void onlyAPickedOrTheTestedModelIsOfferedAndOnlyWithAPrice() throws Exception {
        JSONObject tested = listed(MayaAccountLogic.TESTED, "0.00000025", "0.0000011"), other = listed("x/dear", "0.00001", "0.00003");
        JSONArray all = new JSONArray().put(other).put(tested);
        assertSame(tested, MayaAccountLogic.offer(all, ""));
        assertSame(other, MayaAccountLogic.offer(all, "x/dear"));
        assertNull("never the first one listed", MayaAccountLogic.offer(new JSONArray().put(other), ""));
        assertNull(MayaAccountLogic.offer(new JSONArray().put(listed(MayaAccountLogic.TESTED, null, null)), ""));
        assertNull("a picked one without a price isn't swapped for another",
                MayaAccountLogic.offer(new JSONArray().put(tested).put(listed("y/z", null, null)), "y/z"));
        assertNull(MayaAccountLogic.offer(null, ""));
    }

    @Test
    public void openCodesPaidModels() {
        assertTrue(MayaAccountLogic.accountModel("opencode-go/m", false));
        assertTrue(MayaAccountLogic.accountModel("opencode/m", false));
        assertFalse(MayaAccountLogic.accountModel("opencode/m-free", true));
        assertFalse(MayaAccountLogic.accountModel("anthropic/m", false));
        assertFalse(MayaAccountLogic.accountModel(null, false));
        assertFalse(MayaAccountLogic.accountModel("", false));
    }

    @Test
    public void freeInUseIsOnlySaidOfOpenCodesOwnFreeModels() {
        assertTrue(MayaAccountLogic.usingFree("opencode", "", false, false));
        assertTrue(MayaAccountLogic.usingFree("opencode", "opencode/x-free", false, true));
        assertFalse(MayaAccountLogic.usingFree("opencode", "opencode/x", false, false));
        assertFalse(MayaAccountLogic.usingFree("opencode", "@s/x", true, false));
        assertFalse(MayaAccountLogic.usingFree("claude", "", false, false));
    }

    @Test
    public void workingIsOnlySaidWhenTheServiceSaidSo() {
        assertEquals(MayaAccountLogic.Status.SAVED, MayaAccountLogic.status(false, false, false, false, false));
        assertEquals(MayaAccountLogic.Status.WORKING, MayaAccountLogic.status(false, false, false, false, true));
        assertEquals(MayaAccountLogic.Status.PROBLEM, MayaAccountLogic.status(false, false, false, true, true));
        assertEquals(MayaAccountLogic.Status.CHECKING, MayaAccountLogic.status(false, false, true, true, true));
        assertEquals(MayaAccountLogic.Status.SIGN_IN_AGAIN, MayaAccountLogic.status(false, true, true, true, true));
        assertEquals(MayaAccountLogic.Status.OFF, MayaAccountLogic.status(true, true, true, true, true));
    }

    @Test
    public void openCodesOldSignInIsNotThisOnesResult() {
        assertEquals(MayaAccountLogic.Step.PREPARING, MayaAccountLogic.openCodeStep("SIGNED_IN", false, false, true));
        assertEquals(MayaAccountLogic.Step.PREPARING, MayaAccountLogic.openCodeStep("WAITING_BROWSER", false, true, false));
        assertEquals(MayaAccountLogic.Step.WAITING, MayaAccountLogic.openCodeStep("WAITING_BROWSER", true, true, false));
        assertEquals(MayaAccountLogic.Step.FINISHING, MayaAccountLogic.openCodeStep("CHECKING", false, true, false));
        assertEquals(MayaAccountLogic.Step.DONE, MayaAccountLogic.openCodeStep("SIGNED_IN", false, true, true));
        assertEquals(MayaAccountLogic.Step.FAILED, MayaAccountLogic.openCodeStep("SIGNED_IN", false, true, false));
        assertEquals(MayaAccountLogic.Step.FAILED, MayaAccountLogic.openCodeStep("ERROR", false, true, true));
        // the names it is given are really Account's
        for (String s : new String[]{"WAITING_BROWSER", "ERROR", "SIGNED_OUT", "NEED_INSTALL", "SIGNED_IN", "CHECKING"}) {
            assertNotNull(Account.Step.valueOf(s));
        }
    }
}
