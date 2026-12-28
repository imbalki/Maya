package app.maya;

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

/** E6: the OpenRouter browser sign-in, account screens, and guards on where keys and replies may go. Made-up values only. */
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
    public void aBrowserKeyOnlyGoesToAConnectionThatIsAllOpenRouter() {
        Providers.P p = new Providers.P("made-up");
        assertFalse(OpenRouterAuth.onlyOpenRouter(p));
        p.openai = "https://openrouter.ai/api/v1";
        assertTrue(OpenRouterAuth.onlyOpenRouter(p));
        p.anthropic = "https://openrouter.ai/api";
        assertTrue(OpenRouterAuth.onlyOpenRouter(p));
        for (String other : new String[]{"http://192.168.1.20:11434", "https://openrouter.ai.example.com/api",
                "http://openrouter.ai/api", "https://example.com/openrouter.ai"}) {
            p.anthropic = other;
            assertFalse(other, OpenRouterAuth.onlyOpenRouter(p));
        }
    }

    @Test
    public void signingInAgainChangesOnlyThatConnectionAndKeepsTheKeyFirst() throws Exception {
        assertTrue(source("MayaAccountActivity").contains("MayaAccountLogic.OPENROUTER.equals(provider) ? id : null"));
        String auth = source("OpenRouterAuth");
        assertTrue(auth.contains("Providers.P t = Providers.find(target);"));
        int kept = auth.indexOf("Providers.save(c, p, key);");
        assertTrue("the key is kept before the list is asked for", kept > auth.indexOf("go.getAsBoolean()")
                && kept < auth.indexOf("models = Providers.list(key, an, oa);"));
    }

    @Test
    public void aCancelledOpenCodeSignInIsNotTakenForTheNextOne() throws Exception {
        String s = source("AccountSignIn");
        assertTrue(s.contains("oc.step == Account.Step.WAITING_BROWSER && !oc.closing()"));
        assertTrue(s.contains("if (oc.closing()) return;"));
        assertTrue(source("Account").contains("if (opencode() && loginCancelled) Linux.killTree(p);"));
    }

    @Test
    public void nothingStartsWithoutAScreenOrAKnownService() {
        assertFalse(AccountSignIn.start(null, MayaAccountLogic.OPENROUTER, false, null));
        assertFalse(MayaAccountLogic.known("someone-else"));
        assertFalse(MayaAccountLogic.known(null));
    }

    @Test
    public void theSignInCodeNeverLogs() throws Exception {
        for (String cls : new String[]{"AccountSignIn", "SignInCallback", "OpenRouterAuth", "MayaSigningActivity",
                "MayaAccountActivity", "MayaAccountsActivity", "SignInKeeper"}) {
            String s = source(cls);
            assertFalse(cls, s.contains("Log."));
            assertFalse(cls, s.contains("System.out"));
            assertFalse(cls, s.contains("printStackTrace"));
        }
        // the key stays out of Maya's Linux: nothing here writes there
        for (String cls : new String[]{"OpenRouterAuth", "AccountSignIn"}) assertFalse(cls, source(cls).contains("Linux."));
    }

    @Test
    public void aSignInSavesNoDefaultExceptTheKeptFreeOpenRouterFlow() throws Exception {
        for (String cls : new String[]{"AccountSignIn", "MayaSigningActivity", "MayaAccountsActivity"}) {
            String s = source(cls);
            assertFalse(cls, s.contains("setAgentDefault"));
            assertFalse(cls, s.contains("setBackend"));
            assertFalse(cls + " would test a paid model", s.contains("Connections.saved("));
        }
        String auth = source("OpenRouterAuth");
        assertFalse("sign-in does not choose an agent without the free OpenRouter flow", auth.contains("setBackend"));
        assertFalse("sign-in does not run the checking path", auth.contains("Connections.saved("));
        assertTrue("today's free OpenRouter sign-in keeps its default pick",
                auth.contains("if (free && !p.model.isEmpty() && p.model.endsWith(\":free\") && Prefs.agentDefault(c, \"opencode\").isEmpty())"));
        String signedIn = source("Connections");
        int from = signedIn.indexOf("static void signedInNow("), to = signedIn.indexOf("\n    }", from);
        String body = signedIn.substring(from, to);
        assertFalse(body.contains("Default"));
        assertFalse(body.contains(" check("));
    }

    @Test
    public void kiloCodeIsNotPartOfAccounts() throws Exception {
        String strings = new String(Files.readAllBytes(main("res/values/strings_maya_screens.xml").toPath()),
                StandardCharsets.UTF_8);
        assertFalse(strings.contains("Kilo Code"));
        assertFalse(strings.contains("maya_accounts_kilo"));
        assertFalse(strings.contains("maya_signing_kilo"));
        String manifest = new String(Files.readAllBytes(main("AndroidManifest.xml").toPath()), StandardCharsets.UTF_8);
        assertFalse(manifest.contains("Kilo"));
        for (String cls : new String[]{"AccountSignIn", "MayaAccountLogic", "MayaAccountsActivity", "MayaAccountActivity",
                "MayaSigningActivity", "SignInCallback", "SignInKeeper", "OpenRouterAuth"}) {
            String s = source(cls);
            assertFalse(cls, s.contains("Kilo") || s.contains("KILO"));
        }
    }

    @Test
    public void signInReplyMustBeTheOneStartedAndIsUsedOnce() throws Exception {
        String signIn = source("AccountSignIn");
        assertTrue(signIn.contains("now == a && a.step == MayaAccountLogic.Step.WAITING"));
        assertTrue(signIn.contains("MayaAccountLogic.callback(q, a.state)"));
        assertTrue(signIn.contains("if (c == MayaAccountLogic.Callback.IGNORE) return page(R.string.maya_signing_page_old)"));
        assertTrue(signIn.contains("if (c == MayaAccountLogic.Callback.CODE) a.step = MayaAccountLogic.Step.FINISHING"));
        assertTrue(signIn.contains("a.state = a.verifier = null"));
        assertTrue(signIn.contains("a.committed") && signIn.contains("LIMIT_MS"));
        String logic = source("MayaAccountLogic");
        assertTrue(logic.contains("state.equals(q.get(\"state\"))"));
        String pageStart = signIn.substring(signIn.indexOf("private static String page("));
        String page = pageStart.substring(0, pageStart.indexOf("\n    }", pageStart.indexOf("return")));
        assertFalse("the return page repeats no reply values", page.contains("q.get") || page.contains("query"));
    }

    @Test
    public void signInScreensAreProtectedAndKeepKeysOutOfIntents() throws Exception {
        for (String cls : new String[]{"MayaAccountsActivity", "MayaAccountActivity", "MayaSigningActivity"}) {
            String s = source(cls);
            assertTrue(cls + " blocks screenshots and previews", s.contains("MayaLook.secureScreen(this, false, false)"));
            assertFalse(cls + " reads keys itself", s.contains("Secrets.") || s.contains("secretName"));
        }
        String signing = source("MayaSigningActivity");
        assertTrue(signing.contains("onNewIntent(Intent intent)"));
        assertFalse("nothing from the browser intent is used in signing", signing.contains("getIntent().getStringExtra"));
    }

    @Test
    public void existingKeysKeepTheirStorageFormat() throws Exception {
        String secrets = source("Secrets");
        assertTrue("keys stay in the same secrets preferences file",
                secrets.contains("getSharedPreferences(\"secrets\", Context.MODE_PRIVATE)"));
        assertTrue("values stay IV:ciphertext, base64 without wrap",
                secrets.contains("Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP) + \":\"")
                        && secrets.contains("Base64.encodeToString(data, Base64.NO_WRAP)"));
        assertTrue("old values are read by splitting at the colon",
                secrets.contains("s.substring(0, s.indexOf(':'))") && secrets.contains("s.substring(s.indexOf(':') + 1)"));
        String auth = source("OpenRouterAuth");
        assertTrue("sign-in updates the existing OpenRouter service, when all its addresses are OpenRouter's",
                auth.contains("for (Providers.P q : Providers.all()) if (onlyOpenRouter(q)) p = q;"));
        assertTrue("an existing model default is kept", auth.contains("if (p.model.isEmpty())"));
        assertTrue("free filtering applies only when adding a new service",
                auth.contains("if (free && adding)"));
    }

    @Test
    public void signInScreenKeepsItsStateAcrossRotation() throws Exception {
        String signing = source("MayaSigningActivity");
        assertTrue(signing.contains("out.putString(KEY_PROVIDER, provider)"));
        assertTrue(signing.contains("out.putBoolean(KEY_FREE, free)"));
        assertTrue(signing.contains("provider = MayaAccountLogic.known(was) ? was : \"\""));
        assertTrue("coming back to the screen reads the one sign-in under way",
                signing.contains("AccountSignIn.current()"));
    }

    @Test
    public void accountsScreensMakeRoomForLargeText() throws Exception {
        String accounts = source("MayaAccountsActivity");
        assertTrue("large text puts the sign-in button under the account words",
                accounts.contains("MayaLook.effectiveScale(this, s) > 1.4f"));
        assertTrue(accounts.contains("MayaLook.apply(this)"));
        assertTrue(accounts.contains("out.putInt(\"scroll_y\""));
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
