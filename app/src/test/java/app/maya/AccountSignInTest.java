package app.maya;

import org.json.JSONObject;
import org.junit.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.io.File;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.Map;

import javax.xml.parsers.DocumentBuilderFactory;

import static org.junit.Assert.*;

/** E6: the addresses and forms of the two browser sign-ins, and guards on where the passes may go. Made-up values only. */
public class AccountSignInTest {
    private static final String ANDROID = "http://schemas.android.com/apk/res/android";

    private static File main(String path) {
        File f = new File("src/main/" + path);
        return f.exists() ? f : new File("app/src/main/" + path);
    }

    private static String source(String cls) throws Exception {
        return new String(Files.readAllBytes(main("java/app/maya/" + cls + ".java").toPath()), StandardCharsets.UTF_8);
    }

    @Test
    public void openRouterComesBackToThisPhoneWithTheStateInside() throws Exception {
        URI u = new URI(OpenRouterAuth.authorizeUrl(43210, "made-up-state", "made-up-verifier"));
        assertEquals("https", u.getScheme());
        assertEquals("openrouter.ai", u.getHost());
        Map<String, String> q = MayaAccountLogic.query(u.getRawQuery());
        assertEquals("http://localhost:43210/openrouter-callback?state=made-up-state", q.get("callback_url"));
        assertEquals("S256", q.get("code_challenge_method"));
        assertEquals(OpenRouterAuth.challenge("made-up-verifier"), q.get("code_challenge"));
        assertFalse("the verifier never leaves in the address", u.toString().contains("made-up-verifier"));
    }

    @Test
    public void theChallengeIsTheStandardsOwnExample() {
        assertEquals("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM",
                OpenRouterAuth.challenge("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"));
        assertEquals(43, OpenRouterAuth.random(32).length());
        assertNotEquals(OpenRouterAuth.random(32), OpenRouterAuth.random(32));
    }

    @Test
    public void kiloIsAskedOnlyToRunModels() throws Exception {
        String back = "http://127.0.0.1:43210" + KiloAuth.PATH;
        URI u = new URI(KiloAuth.authorizeUrl("made-up-client", back, "st", "ch"));
        assertTrue(u.toString().startsWith(KiloAuth.ISSUER + "/authorize?"));
        Map<String, String> q = MayaAccountLogic.query(u.getRawQuery());
        assertEquals("code", q.get("response_type"));
        assertEquals("made-up-client", q.get("client_id"));
        assertEquals(back, q.get("redirect_uri"));
        assertEquals("kilo-gateway:inference", q.get("scope"));
        assertEquals("S256", q.get("code_challenge_method"));
        assertEquals("st", q.get("state"));
    }

    @Test
    public void kiloRegistrationHoldsNoSecretAndOnlyThisPhonesAddress() throws Exception {
        JSONObject r = KiloAuth.registration("http://127.0.0.1:1/kilo-callback");
        assertEquals("Maya", r.getString("client_name"));
        assertEquals("none", r.getString("token_endpoint_auth_method"));
        assertEquals("http://127.0.0.1:1/kilo-callback", r.getJSONArray("redirect_uris").getString(0));
        assertEquals(1, r.getJSONArray("redirect_uris").length());
        assertTrue(r.getJSONArray("grant_types").toString().contains("refresh_token"));
    }

    @Test
    public void kiloFormsAreEncoded() {
        Map<String, String> q = MayaAccountLogic.query(KiloAuth.exchangeForm("c&1", "http://127.0.0.1:1/x", "co+de", "v"));
        assertEquals("authorization_code", q.get("grant_type"));
        assertEquals("c&1", q.get("client_id"));
        assertEquals("co+de", q.get("code"));
        assertEquals("v", q.get("code_verifier"));
        q = MayaAccountLogic.query(KiloAuth.renewForm("c", "made-up"));
        assertEquals("refresh_token", q.get("grant_type"));
        assertEquals("made-up", q.get("refresh_token"));
    }

    @Test
    public void kiloRunsInsideOpenCodeOnly() {
        Providers.P p = new Providers.P(KiloAuth.ID);
        p.openai = KiloAuth.BASE;
        assertTrue(p.fits("opencode"));
        for (String other : new String[]{"claude", "codex", "pi", "hermes"}) assertFalse(other, p.fits(other));
    }

    @Test
    public void nothingStartsWithoutAScreenOrAKnownService() {
        assertFalse(AccountSignIn.start(null, MayaAccountLogic.OPENROUTER, false));
        assertFalse(MayaAccountLogic.known("someone-else"));
        assertFalse(MayaAccountLogic.known(null));
    }

    @Test
    public void theSignInCodeNeverLogs() throws Exception {
        for (String cls : new String[]{"AccountSignIn", "SignInCallback", "KiloAuth", "OpenRouterAuth", "MayaSigningActivity",
                "MayaAccountActivity", "MayaAccountsActivity", "SignInKeeper"}) {
            String s = source(cls);
            assertFalse(cls, s.contains("Log."));
            assertFalse(cls, s.contains("System.out"));
            assertFalse(cls, s.contains("printStackTrace"));
        }
        // the passes stay out of Maya's Linux: nothing here writes there, and only Secrets keeps them
        for (String cls : new String[]{"KiloAuth", "OpenRouterAuth", "AccountSignIn"}) assertFalse(cls, source(cls).contains("Linux."));
        assertTrue(source("KiloAuth").contains("Secrets.putNow(c, SECRET"));
    }

    @Test
    public void aSignInMakesNothingTheDefaultByItself() throws Exception {
        for (String cls : new String[]{"AccountSignIn", "KiloAuth", "OpenRouterAuth", "MayaSigningActivity", "MayaAccountsActivity"}) {
            String s = source(cls);
            assertFalse(cls, s.contains("setAgentDefault"));
            assertFalse(cls, s.contains("setBackend"));
            assertFalse(cls + " would test a paid model", s.contains("Connections.saved("));
        }
        String signedIn = source("Connections");
        int from = signedIn.indexOf("static void signedInNow("), to = signedIn.indexOf("\n    }", from);
        String body = signedIn.substring(from, to);
        assertFalse(body.contains("Default"));
        assertFalse(body.contains(" check("));
    }

    @Test
    public void theBrowserMayOnlyShowTheSignInUnderWay() throws Exception {
        DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
        f.setNamespaceAware(true);
        f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        Document doc = f.newDocumentBuilder().parse(main("AndroidManifest.xml"));
        Map<String, Element> all = new HashMap<>();
        for (String tag : new String[]{"activity", "activity-alias", "service"}) {
            NodeList nodes = doc.getElementsByTagName(tag);
            for (int i = 0; i < nodes.getLength(); i++) {
                Element e = (Element) nodes.item(i);
                assertNull("declared twice", all.put(e.getAttributeNS(ANDROID, "name"), e));
            }
        }
        String[][] aliases = {{".AddConnectionActivity", ".MayaAccountsActivity"}, {".ConnectionActivity", ".MayaAccountActivity"}};
        for (String[] a : aliases) {
            assertEquals(a[1], all.get(a[0]).getAttributeNS(ANDROID, "targetActivity"));
            assertEquals("false", all.get(a[0]).getAttributeNS(ANDROID, "exported"));
        }
        for (String own : new String[]{".MayaAccountsActivity", ".MayaAccountActivity", ".MayaMoreConnectionsActivity",
                ".MayaConnectionSettingsActivity", ".MayaSigningActivity", ".SignInKeeper"}) {
            assertEquals(own, "false", all.get(own).getAttributeNS(ANDROID, "exported"));
        }
        assertEquals(".MayaSigningActivity", all.get(".SignInReturn").getAttributeNS(ANDROID, "targetActivity"));
        String s = source("MayaSigningActivity");
        assertFalse("nothing the page sends is read", s.contains("getIntent(") || s.contains("intent.get"));
    }
}
