package app.maya;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** A calculator's keys say what they do; a number or a sign anywhere else doesn't. All screens here are made up. */
public class CalculatorKeysTest {
    private static final String SUMS = "com.example.sums", SAMSUNG = "com.sec.android.app.popupcalculator";
    private static final String[] DIGITS = {"1", "2", "3", "4", "5", "6", "7", "8", "9", "0"};
    private static final String[] SIGNS = {"+", "\u2212", "-", "\u00d7", "\u00f7", "=", "%", "(", ")", "( )", ".", "00", "\u00b1"};

    @Test
    public void aCalculatorsKeysPressWithoutACard() {
        for (String box : new String[]{"", "Calculator input field ", "1200", "48\u00d725"}) {
            for (String k : all(DIGITS, SIGNS)) {
                ScreenWalk.Tree key = key(k);
                pad(SUMS, box, key);
                assertTrue(k, ScreenWalk.calculatorKey(key));
            }
        }
    }

    @Test
    public void nothingElseAsksForThem() {
        for (String k : all(DIGITS, SIGNS)) {
            List<String> l = Collections.singletonList(k);
            assertNull(k, SafetyMode.keptTap(l, SAMSUNG));
            assertFalse(k, SafetyMode.publicPostTap(l) || SendRules.callButton(SAMSUNG, l, "") || ApprovalRules.vagueGo(l));
            assertEquals(k, ApprovalRules.Kind.OTHER, ApprovalRules.classifyUnclassified(false, SAMSUNG, false, null, l, "", false,
                    false, false, false, false, false));
            ScreenDecision.Outcome o = ScreenDecision.decide(ScreenDecision.control(k, "", "button", false, false, false),
                    ScreenDecision.screen("Calculator", Collections.singletonList("1200"), null, null, false));
            assertTrue(k + " " + o, o == ScreenDecision.Outcome.SILENT || o == ScreenDecision.Outcome.NAV);
        }
    }

    @Test
    public void aNumberElsewhereStaysNameless() {
        for (String pkg : new String[]{"com.whatsapp", "org.telegram.messenger", "com.google.android.dialer", "in.swiggy.android", "com.example.bank"}) {
            for (String k : new String[]{"4", "+", "="}) {
                ScreenWalk.Tree key = key(k);
                pad(pkg, "hello", key);
                assertAsks(pkg + " " + k, key);
            }
        }
        ScreenWalk.Tree inPage = key("4"), page = ScreenWalk.Tree.webView(0, 0, 1080, 2000);
        for (String k : all(DIGITS, SIGNS)) page.add(key(k));
        page.add(inPage);
        ScreenWalk.Tree.group(0, 0, 1080, 2000, page);
        assertAsks("a web page", inPage);

        for (String k : new String[]{"4", "+", ".", "00"}) {
            ScreenWalk.Tree alone = key(k);
            ScreenWalk.Tree.group(0, 0, 1080, 2000, alone, box("hello", ""));
            assertAsks("a count or a sign by itself", alone);
        }
        ScreenWalk.Tree pin = key("4"), root = ScreenWalk.Tree.group(0, 0, 1080, 2000, pin, key("00"), key("."));
        for (String k : DIGITS) root.add(key(k));
        assertAsks("a pad without signs", pin);
        root.add(key("+"));
        assertTrue(ScreenWalk.calculatorKey(pin));
        root.add(box("", "Enter PIN"));
        assertAsks("a box for a code", pin);
    }

    @Test
    public void iconsAndPricesOnACalculatorStayNameless() {
        for (String k : new String[]{"", "\u2191", "\u2192", "\u2713", "\u2708", "\u27a4", "\u2022", "\u00b7", "12", "\u20b9 4", "4.50"}) {
            ScreenWalk.Tree key = key(k);
            pad(SUMS, "1200", key);
            assertAsks(k, key);
        }
        ScreenWalk.Tree image = new ScreenWalk.Tree("4", "", "", "", "", "android.widget.ImageButton", 0, 0, 90, 90, true, false, false, true, false);
        pad(SUMS, "1200", image);
        assertAsks("a picture", image);
        ScreenWalk.Tree text = ScreenWalk.Tree.text("4", 0, 0, 90, 90);
        pad(SUMS, "1200", text);
        assertAsks("no button", text);
    }

    @Test
    public void onlyKnownCalculatorsSendNothing() throws Exception {
        for (String pkg : new String[]{SAMSUNG, "com.google.android.calculator", "com.android.calculator2"}) {
            assertTrue(pkg, SendRules.calculator(pkg) && SendRules.noCallApp(pkg));
        }
        for (String pkg : new String[]{null, "", SUMS, SAMSUNG + ".x", "com.whatsapp", "com.google.android.keep"}) {
            assertFalse(String.valueOf(pkg), SendRules.calculator(pkg));
        }
        Path p = Paths.get("app/src/main/java/app/maya/Tools.java");
        if (!Files.isRegularFile(p)) p = Paths.get("src/main/java/app/maya/Tools.java");
        String tools = new String(Files.readAllBytes(p), StandardCharsets.UTF_8);
        assertTrue("a paying app by its name on the phone counts too", tools.contains(
                "if (ScreenWalk.calculatorKey(t) && (h == null || h.sameAs(t)) && !Guard.moneyApp(svc, pkg)) return false;"));
        assertTrue(tools.contains("return !SendRules.calculator(pkg) && ScreenWalk.namelessPress(t, h) && wordsWait();"));
    }

    private static void assertAsks(String why, ScreenWalk.Tree n) {
        assertFalse(why, ScreenWalk.calculatorKey(n));
        assertTrue(why, ScreenWalk.namelessPress(n, null));
    }

    private static List<String> all(String[] a, String[] b) {
        List<String> out = new ArrayList<>(Arrays.asList(a));
        out.addAll(Arrays.asList(b));
        return out;
    }

    private static ScreenWalk.Tree key(String words) {
        return new ScreenWalk.Tree(words, "", "", "", "", "android.widget.Button", 0, 0, 90, 90, true, false, false, true, false);
    }

    private static ScreenWalk.Tree box(String words, String hint) {
        return ScreenWalk.Tree.edit(words, "", hint, "text", 0, 300, 1080, 500);
    }

    private static void pad(String pkg, String box, ScreenWalk.Tree key) {
        ScreenWalk.Tree root = ScreenWalk.Tree.group(0, 0, 1080, 2000, box(box, ""), key);
        for (String k : all(DIGITS, SIGNS)) root.add(key(k));
        setPkg(root, pkg);
    }

    private static void setPkg(ScreenWalk.Tree n, String pkg) {
        n.pkg = pkg;
        for (ScreenWalk.Tree k : n.kids) setPkg(k, pkg);
    }
}
