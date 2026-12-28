package app.maya;

import org.junit.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.xml.parsers.DocumentBuilderFactory;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class MayaModelScreensTest {
    private static File repoFile(String relative) {
        File direct = new File(relative);
        if (direct.isFile()) return direct;
        return new File("app/" + relative);
    }

    private static String read(String relative) throws Exception {
        File file = repoFile(relative);
        assertTrue(relative + " not found", file.isFile());
        return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
    }

    private static int count(String text, String part) {
        int n = 0, at = 0;
        while ((at = text.indexOf(part, at)) >= 0) {
            n++;
            at += part.length();
        }
        return n;
    }

    @Test
    public void routesFromYouHomeBrainAndFreeBusy() throws Exception {
        String you = read("src/main/java/app/maya/MayaYouActivity.java");
        assertTrue("You's Maya's brain opens MayaBrainActivity",
                you.contains("MayaBrainActivity.class"));
        assertFalse("You no longer opens Buddy's agents page for Maya's brain",
                between(you, "case BRAIN:", "case HOW:").contains("openSetupPage(this, \"agents\")"));

        String home = read("src/main/java/app/maya/MayaHomeActivity.java");
        String notice = between(home, "private View notice()", "private void retryNetwork()");
        assertTrue("Home no-brain opens MayaBrainActivity",
                notice.contains("open(MayaBrainActivity.class)"));
        assertTrue("Home free-busy opens MayaFreeBusyActivity",
                notice.contains("open(MayaFreeBusyActivity.class)"));
        assertFalse("Home's no-brain and busy buttons no longer open Add a connection directly",
                notice.contains("connections(AddConnectionActivity.FREE)"));
        assertTrue("Home draft fallback opens MayaBrainActivity",
                between(home, "private void openDraftPicker", "private void sendDraft")
                        .contains("open(MayaBrainActivity.class)"));

        String brain = read("src/main/java/app/maya/MayaBrainActivity.java");
        assertTrue(brain.contains("MayaModelsActivity.class"));
        assertTrue("own account and signed-in accounts open the new Accounts screen",
                count(brain, "MayaAccountsActivity.class") >= 2);
        assertFalse("Brain no longer routes accounts to Buddy's agents page", brain.contains("AddConnectionActivity.class"));
        assertTrue("More AI settings still reaches Buddy's full settings",
                brain.contains("MayaYouUi.openSetupPage(this, \"agents\")"));
        assertTrue(brain.contains("OnPhoneActivity.class"));
        assertTrue(brain.contains("R.string.maya_brain_choose"));
        assertTrue(brain.contains("R.string.maya_brain_own"));
        assertTrue(brain.contains("R.string.maya_brain_accounts"));
        assertTrue(brain.contains("R.string.maya_brain_phone"));
        assertTrue(brain.contains("R.string.maya_brain_more"));
        assertTrue(brain.contains("R.string.maya_brain_footer"));

        String busy = read("src/main/java/app/maya/MayaFreeBusyActivity.java");
        assertTrue(busy.contains("FreeLimitCard.accountIntent(this)"));
        assertTrue(busy.contains("MayaModelsActivity.class"));
        assertTrue(busy.contains("MayaModelsActivity.EXTRA_FILTER"));
        assertTrue(busy.contains("MayaModelLogic.Filter.FREE.key"));
        assertTrue(busy.contains("v -> finish()"));
        assertFalse("FreeBusy writes no limit rule or default itself",
                busy.contains("setAgentDefault") || busy.contains("markLimited"));

        String models = read("src/main/java/app/maya/MayaModelsActivity.java");
        assertTrue(models.contains("MayaModelLogic.Filter"));
        assertTrue("Models screen lists every chat model the services know, not only the short list",
                models.contains("Models.optionsForMaya(agent)"));
        String modelsSrc = read("src/main/java/app/maya/Models.java");
        assertTrue("Buddy pickers keep their own options method",
                modelsSrc.contains("static java.util.List<String[]> options(String backend, boolean services)")
                        && modelsSrc.contains("static java.util.List<String[]> optionsForMaya(String backend)"));
        String providers = read("src/main/java/app/maya/Providers.java");
        assertTrue("choosing a hidden model keeps it offered in Buddy's pickers",
                providers.contains("static synchronized void showModel(Context c, String ref)")
                        && providers.contains("p.shown.add(m);"));
        assertTrue(models.contains("FreeModels.catalogSnapshot(this)"));
        assertTrue(models.contains("OpenRouterModels.priceAmounts(info)"));
        assertTrue(models.contains("EXTRA_FILTER"));
        assertTrue("Add a connection on an empty model screen opens the new Accounts screen",
                models.contains("MayaAccountsActivity.class"));
        assertTrue("list uses the visible ordering", models.contains("MayaModelLogic.visible(models, filter, query)"));
        assertTrue("typing waits before redrawing", models.contains("MayaModelLogic.SEARCH_DEBOUNCE_MS"));
        assertTrue("Show more pages through the logic", models.contains("MayaModelLogic.moreShown("));
        assertTrue("number shown is saved", models.contains("STATE_VISIBLE"));
    }

    @Test
    public void anUpdateKeepsTheDefaultAndNothingPaidIsChosenWithoutATap() throws Exception {
        assertFalse("existing paid default model is never replaced by first-run defaults",
                MayaFirstRunLogic.useOpencodeDefaults(false, true, "opencode", "opencode"));
        assertFalse("existing signed-in setup keeps its default",
                MayaFirstRunLogic.useOpencodeDefaults(true, true, "opencode", "opencode"));

        String models = read("src/main/java/app/maya/MayaModelsActivity.java");
        assertEquals("only the explicit choose method writes the default", 1,
                count(models, "Prefs.setAgentDefault("));
        int choose = models.indexOf("private void choose(");
        int pick = models.indexOf("private void onPick(");
        int paid = models.indexOf("private void confirmPaid(");
        int write = models.indexOf("Prefs.setAgentDefault(");
        assertTrue(write > choose && choose > 0 && pick > 0 && paid > 0);
        String chooseBody = models.substring(choose, Math.min(models.length(), choose + 700));
        assertTrue(chooseBody.contains("Prefs.setAgentDefault(this, agent, model.id)"));
        assertTrue(chooseBody.contains("Providers.markPicked(this, model.id)"));
        assertTrue(chooseBody.contains("ChatHub.get(this).changed()"));
        assertTrue(chooseBody.contains("String agent = Prefs.backend(this)"));
        String pickBody = between(models, "private void onPick(", "private void confirmPaid(");
        int guard = pickBody.indexOf("MayaModelLogic.requiresPaidConfirm(model)");
        int freeChoose = pickBody.indexOf("choose(model);");
        assertTrue("a paid or unknown model asks before choosing", guard >= 0 && freeChoose > guard);
        assertTrue("the tap handler calls the paid confirmation", pickBody.contains("confirmPaid(model);"));
        String paidBody = between(models, "private void confirmPaid(", "private void choose(");
        assertTrue("confirmation only chooses after its positive tap",
                paidBody.indexOf("setPositiveButton(R.string.maya_models_paid_use") >= 0
                        && paidBody.indexOf("choose(model)") > paidBody.indexOf("setPositiveButton"));
        assertTrue("paid question is protected from agent taps",
                paidBody.contains("MayaProtectedDialog.show(dialog, null, false, null)"));
        assertTrue("model cards are protected from agent taps",
                models.contains("MayaProtectedDialog.protect(card)"));
        assertTrue("choosing a hidden model adds it to the service short list",
                chooseBody.contains("Providers.showModel(this, model.id)"));
        assertTrue(MayaModelLogic.requiresPaidConfirm(new MayaModelLogic.Model("p", "Paid", "openrouter",
                false, true, true, true, false, true, true, 0.14, 0.28, 0, "", false)));
        assertFalse(MayaModelLogic.requiresPaidConfirm(new MayaModelLogic.Model("f", "Free", "opencode",
                true, true, true, true, false, true, true, 0, 0, 0, "", false)));

        String brain = read("src/main/java/app/maya/MayaBrainActivity.java");
        String busy = read("src/main/java/app/maya/MayaFreeBusyActivity.java");
        assertFalse("opening Brain never writes the default",
                brain.contains("setAgentDefault") || brain.contains("markPicked"));
        assertFalse("opening FreeBusy never writes the default",
                busy.contains("setAgentDefault") || busy.contains("markPicked"));
    }

    @Test
    public void newScreensUseMayaStringsAndNoMockupNumbers() throws Exception {
        Map<String, String> strings = new HashMap<>();
        for (String xml : new String[]{"src/main/res/values/strings_maya_screens.xml",
                "src/main/res/values/strings.xml"}) {
            Document doc = javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder()
                    .parse(repoFile(xml));
            NodeList nodes = doc.getElementsByTagName("string");
            for (int i = 0; i < nodes.getLength(); i++) {
                Element el = (Element) nodes.item(i);
                strings.put(el.getAttribute("name"), el.getTextContent());
            }
        }
        Pattern ref = Pattern.compile("R\\.string\\.([a-z0-9_]+)");
        Set<String> missing = new HashSet<>();
        String[] files = {
                "src/main/java/app/maya/MayaBrainActivity.java",
                "src/main/java/app/maya/MayaModelsActivity.java",
                "src/main/java/app/maya/MayaFreeBusyActivity.java"
        };
        for (String path : files) {
            String src = read(path);
            Matcher m = ref.matcher(src);
            while (m.find()) {
                if (!strings.containsKey(m.group(1))) missing.add(m.group(1));
            }
            for (String example : new String[]{"$0.14", "$0.28", "$1.10", "$4.40", "per task", "Kilo Code"}) {
                assertFalse(path + " has a mockup example: " + example, src.contains(example));
            }
        }
        assertTrue("Missing strings: " + missing, missing.isEmpty());
        assertTrue(strings.get("maya_brain_footer").contains("It never switches to a paid AI on its own."));
        assertFalse(strings.get("maya_brain_own_sub").contains("Kilo"));
        assertTrue(strings.get("maya_free_busy_body").contains("Your task is kept."));
        assertEquals("Recommended", strings.get("maya_models_filter_recommended"));
        assertEquals("Free", strings.get("maya_models_filter_free"));
        assertEquals("Cheap", strings.get("maya_models_filter_cheap"));
        assertEquals("Sees pictures", strings.get("maya_models_filter_pictures"));
        assertEquals("All", strings.get("maya_models_filter_all"));
        assertEquals("Show more", strings.get("maya_models_show_more"));
        assertTrue(strings.get("maya_brain_more_sub").contains("effort"));
    }

    private static String between(String text, String from, String to) {
        int start = text.indexOf(from);
        int end = text.indexOf(to, start + from.length());
        assertTrue("section not found: " + from, start >= 0 && end > start);
        return text.substring(start, end);
    }
}
