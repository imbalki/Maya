package app.maya;

import org.junit.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.xml.parsers.DocumentBuilderFactory;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/** Plain-Java tests for the Build 2 join: bottom bar targets, pair table, and manifest coverage. */
public class MayaJoinTest {
    private static final String ANDROID_NS = "http://schemas.android.com/apk/res/android";

    private static File appDir() {
        File dir = new File("src/main");
        if (dir.isDirectory()) return dir;
        dir = new File("app/src/main");
        assertTrue("app/src/main not found from " + new File(".").getAbsolutePath(), dir.isDirectory());
        return dir;
    }

    private static Set<String> declaredScreens() throws Exception {
        File manifest = new File(appDir(), "AndroidManifest.xml");
        assertTrue("AndroidManifest.xml not found", manifest.isFile());
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        factory.setExpandEntityReferences(false);
        Document doc = factory.newDocumentBuilder().parse(manifest);

        Set<String> declared = new HashSet<>();
        addNames(doc.getElementsByTagName("activity"), declared);
        addNames(doc.getElementsByTagName("activity-alias"), declared);
        return declared;
    }

    private static void addNames(NodeList nodes, Set<String> out) {
        for (int i = 0; i < nodes.getLength(); i++) {
            Element el = (Element) nodes.item(i);
            String name = el.getAttributeNS(ANDROID_NS, "name");
            if (name == null || name.isEmpty()) continue;
            if (name.startsWith(".")) name = name.substring(1);
            int dot = name.lastIndexOf('.');
            if (dot >= 0) name = name.substring(dot + 1);
            out.add(name);
        }
    }

    @Test
    public void setupWaitsForTheKeyOnlyWhenOpenRouterWasPicked() {
        assertTrue("free AI needs no key", MayaJoin.agentsStepDone(true, false, false));
        assertFalse("OpenRouter picked, no key yet", MayaJoin.agentsStepDone(true, true, false));
        assertTrue("OpenRouter key added", MayaJoin.agentsStepDone(true, true, true));
        assertTrue("another agent", MayaJoin.agentsStepDone(false, true, false));
    }

    @Test
    public void barTargetsAndBadgeMatchDesign() {
        assertEquals(3, MayaJoin.BAR_ITEMS.size());

        MayaJoin.BarItem home = MayaJoin.BAR_ITEMS.get(0);
        assertEquals(MayaJoin.BarTab.HOME, home.tab);
        assertEquals(0, home.index);
        assertEquals("app.maya.MayaHomeActivity", home.targetClass);
        assertFalse(home.showsRunningBadge);

        MayaJoin.BarItem activity = MayaJoin.BAR_ITEMS.get(1);
        assertEquals(MayaJoin.BarTab.ACTIVITY, activity.tab);
        assertEquals(1, activity.index);
        assertEquals("app.maya.MayaActivityActivity", activity.targetClass);
        assertTrue(activity.showsRunningBadge);
        assertEquals(MayaJoin.BADGE_INDEX, activity.index);

        MayaJoin.BarItem you = MayaJoin.BAR_ITEMS.get(2);
        assertEquals(MayaJoin.BarTab.YOU, you.tab);
        assertEquals(2, you.index);
        assertEquals("app.maya.MayaYouActivity", you.targetClass);
        assertFalse(you.showsRunningBadge);

        assertEquals(MayaJoin.NAV_HOME, MayaJoin.activeForScreen("app.maya.MayaHomeActivity"));
        assertEquals(MayaJoin.NAV_ACTIVITY, MayaJoin.activeForScreen("app.maya.MayaActivityActivity"));
        assertEquals(MayaJoin.NAV_YOU, MayaJoin.activeForScreen("app.maya.MayaYouActivity"));
        assertEquals(MayaJoin.NAV_NONE, MayaJoin.activeForScreen("app.maya.MainActivity"));
        assertEquals(MayaJoin.NAV_NONE, MayaJoin.activeForScreen("app.maya.MayaChatListActivity"));
        assertEquals(MayaJoin.NAV_NONE, MayaJoin.activeForScreen("app.maya.MonitorActivity"));
        assertEquals(MayaJoin.NAV_NONE, MayaJoin.activeForScreen("app.maya.SetupActivity"));
    }

    @Test
    public void pairTableCoversAllRequiredPairsAndDecisions() throws Exception {
        List<String> required = Arrays.asList(
                "storage", "browser_settings", "browser_live", "search", "transcript",
                "task_and_watch", "check", "look", "backup", "onboarding",
                "brain", "accounts", "account", "models", "free_busy");
        Set<String> declared = declaredScreens();
        for (String key : required) {
            MayaJoin.ScreenPair pair = MayaJoin.pair(key);
            assertNotNull("Missing pair table entry: " + key, pair);
            assertFalse("Blank reason for " + key, pair.reason == null || pair.reason.trim().isEmpty());
            String target = pair.targetScreen();
            assertFalse("Blank target for " + key, target == null || target.trim().isEmpty());
            String cls = simpleClass(stripSection(target));
            assertTrue("Pair target missing from manifest: " + target, declared.contains(cls));
            if (pair.mayaScreen != null && !pair.mayaScreen.isEmpty()) {
                assertTrue("Maya screen missing from manifest: " + pair.mayaScreen,
                        declared.contains(simpleClass(stripSection(pair.mayaScreen))));
            }
        }

        assertTrue(MayaJoin.routeToMaya("check"));
        assertEquals("app.maya.MayaCheckActivity", MayaJoin.pair("check").targetScreen());
        assertTrue(MayaJoin.routeToMaya("browser_live"));
        assertEquals("app.maya.MayaBrowserLiveActivity", MayaJoin.pair("browser_live").targetScreen());
        assertTrue(MayaJoin.routeToMaya("onboarding"));
        assertEquals("app.maya.MayaFirstRunActivity", MayaJoin.pair("onboarding").targetScreen());
        assertTrue(MayaJoin.routeToMaya("brain"));
        assertEquals("app.maya.MayaBrainActivity", MayaJoin.pair("brain").targetScreen());
        assertTrue("Add a connection routes to the new Accounts screen", MayaJoin.routeToMaya("accounts"));
        assertEquals("app.maya.MayaAccountsActivity", MayaJoin.pair("accounts").targetScreen());
        assertTrue("An account routes to the new account detail screen", MayaJoin.routeToMaya("account"));
        assertEquals("app.maya.MayaAccountActivity", MayaJoin.pair("account").targetScreen());
        assertTrue(MayaJoin.routeToMaya("models"));
        assertEquals("app.maya.MayaModelsActivity", MayaJoin.pair("models").targetScreen());
        assertTrue(MayaJoin.routeToMaya("free_busy"));
        assertEquals("app.maya.MayaFreeBusyActivity", MayaJoin.pair("free_busy").targetScreen());

        for (String keptOld : Arrays.asList("storage", "browser_settings", "search", "transcript",
                "task_and_watch", "look", "backup")) {
            assertFalse("Expected old link kept for " + keptOld, MayaJoin.routeToMaya(keptOld));
        }
    }

    @Test
    public void newAccountsScreensKeepBuddyScreensReachable() throws Exception {
        File srcDir = new File(appDir(), "java/app/maya");
        String brain = new String(Files.readAllBytes(new File(srcDir, "MayaBrainActivity.java").toPath()), StandardCharsets.UTF_8);
        String models = new String(Files.readAllBytes(new File(srcDir, "MayaModelsActivity.java").toPath()), StandardCharsets.UTF_8);
        String accounts = new String(Files.readAllBytes(new File(srcDir, "MayaAccountsActivity.java").toPath()), StandardCharsets.UTF_8);
        String account = new String(Files.readAllBytes(new File(srcDir, "MayaAccountActivity.java").toPath()), StandardCharsets.UTF_8);
        String more = new String(Files.readAllBytes(new File(srcDir, "MayaMoreConnectionsActivity.java").toPath()), StandardCharsets.UTF_8);
        String settings = new String(Files.readAllBytes(new File(srcDir, "MayaConnectionSettingsActivity.java").toPath()), StandardCharsets.UTF_8);
        String youUi = new String(Files.readAllBytes(new File(srcDir, "MayaYouUi.java").toPath()), StandardCharsets.UTF_8);
        assertTrue("Brain opens the new Accounts screen from own account and signed-in accounts",
                brain.contains("startActivity(new Intent(this, MayaAccountsActivity.class))"));
        assertTrue("Models' add-connection button opens the new Accounts screen",
                models.contains("startActivity(new Intent(this, MayaAccountsActivity.class))"));
        assertTrue("More providers / paste a key open Buddy's full Add a connection class",
                accounts.contains("MayaMoreConnectionsActivity.class") && more.contains("extends AddConnectionActivity"));
        assertTrue("Model and more settings opens Buddy's full service screen class",
                account.contains("MayaConnectionSettingsActivity.class") && settings.contains("extends ConnectionActivity"));
        assertTrue("All settings still opens Buddy's SetupActivity",
                youUi.contains("new Intent(a, SetupActivity.class)"));
    }

    @Test
    public void everyScreenStartedInSourceIsDeclaredInManifest() throws Exception {
        Set<String> declared = declaredScreens();
        File srcDir = new File(appDir(), "java/app/maya");
        File[] files = srcDir.listFiles((d, name) -> name.endsWith(".java"));
        assertNotNull("Java source directory missing", files);

        List<Pattern> patterns = Arrays.asList(
                Pattern.compile("Intent\\s*\\([^;]{0,200}?\\b([A-Z][A-Za-z0-9_]*Activity)\\.class"),
                Pattern.compile("\\b(?:open|openActivity|openScreen|go)\\s*\\([^;]{0,120}?\\b([A-Z][A-Za-z0-9_]*Activity)\\.class"),
                Pattern.compile("\\bnavRow\\s*\\([^;]{0,240}?\\b([A-Z][A-Za-z0-9_]*Activity)\\.class")
        );

        Set<String> started = new TreeSet<>();
        List<String> missing = new ArrayList<>();
        for (File file : files) {
            String raw = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
            String code = stripComments(raw);
            for (Pattern pattern : patterns) {
                Matcher matcher = pattern.matcher(code);
                while (matcher.find()) {
                    String cls = matcher.group(1);
                    started.add(cls);
                    if (!declared.contains(cls)) {
                        missing.add(file.getName() + " -> " + cls);
                    }
                }
            }
        }
        for (MayaJoin.BarItem item : MayaJoin.BAR_ITEMS) {
            String cls = simpleClass(item.targetClass);
            started.add(cls);
            if (!declared.contains(cls)) {
                missing.add("MayaJoin.BAR_ITEMS -> " + cls);
            }
        }

        assertTrue("Expected at least 20 launched Activity classes, found " + started.size(), started.size() >= 20);
        assertTrue("Activities started in code but missing from AndroidManifest.xml: " + missing, missing.isEmpty());
    }

    private static String stripSection(String ref) {
        int hash = ref.indexOf('#');
        return hash >= 0 ? ref.substring(0, hash) : ref;
    }

    private static String simpleClass(String fqcn) {
        int dot = fqcn.lastIndexOf('.');
        return dot >= 0 ? fqcn.substring(dot + 1) : fqcn;
    }

    /** Strips // and block comments while preserving string and char literals (so URLs stay intact). */
    private static String stripComments(String src) {
        StringBuilder out = new StringBuilder(src.length());
        int n = src.length();
        int i = 0;
        while (i < n) {
            char c = src.charAt(i);
            if (c == '"' || c == '\'') {
                char quote = c;
                out.append(c);
                i++;
                while (i < n) {
                    char ch = src.charAt(i);
                    out.append(ch);
                    if (ch == '\\' && i + 1 < n) {
                        out.append(src.charAt(i + 1));
                        i += 2;
                        continue;
                    }
                    i++;
                    if (ch == quote) break;
                }
            } else if (c == '/' && i + 1 < n && src.charAt(i + 1) == '/') {
                i += 2;
                while (i < n && src.charAt(i) != '\n') i++;
            } else if (c == '/' && i + 1 < n && src.charAt(i + 1) == '*') {
                i += 2;
                while (i + 1 < n && !(src.charAt(i) == '*' && src.charAt(i + 1) == '/')) i++;
                i += 2;
            } else {
                out.append(c);
                i++;
            }
        }
        return out.toString();
    }
}
