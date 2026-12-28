package app.maya;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class MayaModelLogicTest {
    private static MayaModelLogic.Model model(String id, String name, String provider, boolean free,
                                              boolean priceKnown, boolean pictures, boolean tools,
                                              boolean keeps, boolean caps, boolean hasPrice,
                                              double in, double out, long context, String released,
                                              boolean current) {
        return new MayaModelLogic.Model(id, name, provider, free, priceKnown, pictures, tools, keeps,
                caps, hasPrice, in, out, context, released, current);
    }

    private static MayaModelLogic.Model freeSafe(String id, String name) {
        return model(id, name, "opencode", true, true, true, true, false, true,
                true, 0, 0, 128_000, "2026-06-01", false);
    }

    private static MayaModelLogic.Model paidCheap(String id, String name) {
        return model(id, name, "openrouter", false, true, true, true, false, true,
                true, 0.14, 0.28, 128_000, "2026-06-01", false);
    }

    private static MayaModelLogic.Model paidDear(String id, String name) {
        return model(id, name, "openrouter", false, true, true, true, false, true,
                true, 1.10, 4.40, 256_000, "2026-05-01", false);
    }

    private static List<MayaModelLogic.Model> sample() {
        return Arrays.asList(
                freeSafe("opencode/deepseek-v4.1-flash-free", "DeepSeek V4.1 Flash Free"),
                paidCheap("openrouter/deepseek-v4.1-flash", "DeepSeek V4.1 Flash"),
                paidDear("openrouter/strong-model", "Strong model for long tasks"),
                model("openrouter/blind-free", "Blind free", "openrouter", true, true,
                        false, true, false, true, true, 0, 0, 64_000, "2026-04-01", false),
                model("openrouter/keeping", "Keeping model", "openrouter", true, true,
                        true, true, true, true, true, 0, 0, 64_000, "", false),
                model("opencode/unknown-meta", "Unknown metadata", "opencode", false, false,
                        false, false, false, false, false, 0, 0, 0, "", false)
        );
    }

    @Test
    public void filtersSelectOnlyMatchingModels() {
        List<MayaModelLogic.Model> all = sample();
        assertEquals(Arrays.asList("opencode/deepseek-v4.1-flash-free", "openrouter/deepseek-v4.1-flash"),
                ids(MayaModelLogic.filtered(all, MayaModelLogic.Filter.RECOMMENDED, "")));
        assertEquals(Arrays.asList("opencode/deepseek-v4.1-flash-free", "openrouter/blind-free",
                "openrouter/keeping"), ids(MayaModelLogic.filtered(all, MayaModelLogic.Filter.FREE, "")));
        assertEquals(Arrays.asList("opencode/deepseek-v4.1-flash-free", "openrouter/deepseek-v4.1-flash",
                "openrouter/blind-free", "openrouter/keeping"),
                ids(MayaModelLogic.filtered(all, MayaModelLogic.Filter.CHEAP, "")));
        assertEquals(Arrays.asList("opencode/deepseek-v4.1-flash-free", "openrouter/deepseek-v4.1-flash",
                "openrouter/strong-model", "openrouter/keeping"),
                ids(MayaModelLogic.filtered(all, MayaModelLogic.Filter.SEES_PICTURES, "")));
        assertEquals(all.size(), MayaModelLogic.filtered(all, MayaModelLogic.Filter.ALL, "").size());
    }

    @Test
    public void searchMatchesNameIdProviderAndCapabilityWords() {
        List<MayaModelLogic.Model> all = sample();
        assertEquals(Arrays.asList("opencode/deepseek-v4.1-flash-free", "openrouter/deepseek-v4.1-flash"),
                ids(MayaModelLogic.filtered(all, MayaModelLogic.Filter.ALL, "  DEEPSEEK ")));
        assertEquals(Arrays.asList("openrouter/strong-model"),
                ids(MayaModelLogic.filtered(all, MayaModelLogic.Filter.ALL, "strong openrouter")));
        assertEquals(Arrays.asList("opencode/deepseek-v4.1-flash-free", "openrouter/deepseek-v4.1-flash",
                "openrouter/strong-model", "openrouter/keeping"),
                ids(MayaModelLogic.filtered(all, MayaModelLogic.Filter.ALL, "sees pictures")));
        assertTrue(MayaModelLogic.filtered(all, MayaModelLogic.Filter.ALL, "no such model").isEmpty());
        assertEquals(all.size(), MayaModelLogic.filtered(all, MayaModelLogic.Filter.ALL, "   ").size());
    }

    @Test
    public void priceTextUsesOnlyListedNumbersAndNeverExampleTaskClaims() {
        assertEquals("Free", MayaModelLogic.priceText(freeSafe("a", "A")));
        assertEquals("$0.14 per million tokens read, $0.28 per million tokens written",
                MayaModelLogic.priceText(paidCheap("b", "B")));
        assertEquals("Paid", MayaModelLogic.priceText(model("c", "C", "openrouter", false, true,
                true, true, false, true, false, 0, 0, 0, "", false)));
        assertEquals("", MayaModelLogic.priceText(model("d", "D", "opencode", false, false,
                true, true, false, true, false, 0, 0, 200_000, "", false)));
        assertEquals("", MayaModelLogic.priceText(null));
        for (MayaModelLogic.Model m : sample()) {
            assertFalse(MayaModelLogic.priceText(m).contains("per task"));
        }
    }

    @Test
    public void contextAndReleaseAppearOnlyWhenListed() {
        MayaModelLogic.Model full = paidCheap("b", "B");
        assertEquals("Context 128K", MayaModelLogic.contextText(full));
        assertEquals("Released Jun 2026", MayaModelLogic.releaseText(full));
        assertEquals("Context 128K \u00b7 Released Jun 2026", MayaModelLogic.metaLine(full));
        assertEquals("Released May 2026", MayaModelLogic.releaseText(paidDear("x", "X")));
        assertEquals("Context 1M", MayaModelLogic.contextText(model("m", "M", "", true, true,
                true, true, false, true, true, 0, 0, 1_048_576, "", false)));
        MayaModelLogic.Model bare = model("n", "N", "", false, false, false, false, false, false,
                false, 0, 0, 0, "", false);
        assertEquals("", MayaModelLogic.contextText(bare));
        assertEquals("", MayaModelLogic.releaseText(bare));
        assertEquals("", MayaModelLogic.metaLine(bare));
        assertEquals("Released Jun 2026", MayaModelLogic.releaseText(model("e", "E", "", false, false,
                false, false, false, false, false, 0, 0, 0, "1780272000", false)));
    }

    @Test
    public void longListsBuildInPagesAndSearchWaitsAboutTwoHundredMs() {
        assertEquals(40, MayaModelLogic.PAGE_SIZE);
        assertEquals(0, MayaModelLogic.initialShown(0));
        assertEquals(10, MayaModelLogic.initialShown(10));
        assertEquals(40, MayaModelLogic.initialShown(300));
        assertEquals(80, MayaModelLogic.moreShown(40, 300));
        assertEquals(120, MayaModelLogic.moreShown(80, 300));
        assertEquals(300, MayaModelLogic.moreShown(280, 300));
        assertEquals(300, MayaModelLogic.moreShown(300, 300));
        assertTrue(MayaModelLogic.hasMore(40, 300));
        assertFalse(MayaModelLogic.hasMore(300, 300));
        assertFalse(MayaModelLogic.hasMore(0, 0));
        assertEquals(0, MayaModelLogic.clampShown(80, 0));
        assertEquals(40, MayaModelLogic.clampShown(0, 300));
        assertEquals(80, MayaModelLogic.clampShown(80, 300));
        assertEquals(15, MayaModelLogic.clampShown(80, 15));
        assertEquals(200L, MayaModelLogic.SEARCH_DEBOUNCE_MS);
    }

    @Test
    public void modelInUseIsFirstInEveryFilterWhenSearchIsEmpty() {
        MayaModelLogic.Model current = model("openrouter/strong-model", "Strong model for long tasks",
                "openrouter", false, true, true, true, false, true, true, 1.10, 4.40,
                256_000, "2026-05-01", true);
        List<MayaModelLogic.Model> all = new ArrayList<>(sample());
        all.set(2, current);
        for (MayaModelLogic.Filter f : MayaModelLogic.Filter.values()) {
            List<MayaModelLogic.Model> shown = MayaModelLogic.visible(all, f, "");
            assertFalse("empty list for " + f, shown.isEmpty());
            assertEquals("current model first for " + f, "openrouter/strong-model", shown.get(0).id);
            assertTrue(shown.get(0).current);
            List<MayaModelLogic.Model> spaced = MayaModelLogic.visible(all, f, "   ");
            assertEquals("blank search still pins the current model for " + f,
                    "openrouter/strong-model", spaced.get(0).id);
            int currentCount = 0;
            for (MayaModelLogic.Model m : shown) if ("openrouter/strong-model".equals(m.id)) currentCount++;
            assertEquals("current card appears once for " + f, 1, currentCount);
        }
        List<MayaModelLogic.Model> searched = MayaModelLogic.visible(all,
                MayaModelLogic.Filter.ALL, "deepseek");
        assertFalse(searched.isEmpty());
        for (MayaModelLogic.Model m : searched) {
            assertFalse("search does not force a non-matching current model first", m.current);
        }
        List<MayaModelLogic.Model> noCurrent = new ArrayList<>(sample());
        assertEquals("opencode/deepseek-v4.1-flash-free",
                MayaModelLogic.visible(noCurrent, MayaModelLogic.Filter.ALL, "").get(0).id);
    }

    @Test
    public void savedShortListOnlyHidesModelsAtRestInRecommendedAndFree() {
        MayaModelLogic.Model hiddenCheap = new MayaModelLogic.Model(
                "openrouter/hidden-cheap", "Hidden cheap", "openrouter", false, true,
                true, true, false, true, true, 0.14, 0.28, 128_000, "2026-06-01", false, false);
        MayaModelLogic.Model hiddenFree = new MayaModelLogic.Model(
                "openrouter/hidden-free", "Hidden free", "openrouter", true, true,
                true, true, false, true, true, 0, 0, 64_000, "2026-06-01", false, false);
        List<MayaModelLogic.Model> all = new ArrayList<>(sample());
        all.add(hiddenCheap);
        all.add(hiddenFree);
        assertFalse("Recommended at rest keeps the saved short list",
                ids(MayaModelLogic.filtered(all, MayaModelLogic.Filter.RECOMMENDED, ""))
                        .contains("openrouter/hidden-cheap"));
        assertFalse("Free at rest keeps the saved short list",
                ids(MayaModelLogic.filtered(all, MayaModelLogic.Filter.FREE, ""))
                        .contains("openrouter/hidden-free"));
        assertTrue("All at rest shows every listed chat model",
                ids(MayaModelLogic.filtered(all, MayaModelLogic.Filter.ALL, "")).contains("openrouter/hidden-cheap"));
        assertTrue("Cheap at rest shows hidden cheap models",
                ids(MayaModelLogic.filtered(all, MayaModelLogic.Filter.CHEAP, "")).contains("openrouter/hidden-cheap"));
        assertTrue("Sees pictures at rest shows hidden models",
                ids(MayaModelLogic.filtered(all, MayaModelLogic.Filter.SEES_PICTURES, ""))
                        .contains("openrouter/hidden-cheap"));
        assertTrue("any search finds a hidden model",
                ids(MayaModelLogic.filtered(all, MayaModelLogic.Filter.FREE, "hidden free"))
                        .contains("openrouter/hidden-free"));
        assertFalse("blank query keeps short list rule",
                MayaModelLogic.allowedByShortList(hiddenCheap, MayaModelLogic.Filter.RECOMMENDED, "   "));
        assertTrue("hidden model is allowed when searching",
                MayaModelLogic.allowedByShortList(hiddenCheap, MayaModelLogic.Filter.FREE, "hidden"));
    }

    @Test
    public void typedSearchLooksAtEveryChatModelExceptFreeStaysFreeOnly() {
        MayaModelLogic.Model kimi = model("openrouter/kimi-k2", "Kimi K2", "openrouter", false, true,
                false, true, false, true, true, 1.10, 4.40, 256_000, "2026-05-01", false);
        List<MayaModelLogic.Model> all = new ArrayList<>(sample());
        all.add(kimi);
        // Kimi is neither recommended, cheap nor sees-pictures, but typing its name finds it whatever tab is on.
        assertEquals(java.util.Collections.singletonList("openrouter/kimi-k2"),
                ids(MayaModelLogic.filtered(all, MayaModelLogic.Filter.RECOMMENDED, "kimi")));
        assertEquals(java.util.Collections.singletonList("openrouter/kimi-k2"),
                ids(MayaModelLogic.filtered(all, MayaModelLogic.Filter.CHEAP, "kimi")));
        assertEquals(java.util.Collections.singletonList("openrouter/kimi-k2"),
                ids(MayaModelLogic.filtered(all, MayaModelLogic.Filter.SEES_PICTURES, "kimi")));
        assertEquals(java.util.Collections.singletonList("openrouter/kimi-k2"),
                ids(MayaModelLogic.filtered(all, MayaModelLogic.Filter.ALL, "kimi")));
        // Free stays free only while typing.
        assertTrue(MayaModelLogic.filtered(all, MayaModelLogic.Filter.FREE, "kimi").isEmpty());
        assertEquals(Arrays.asList("opencode/deepseek-v4.1-flash-free"),
                ids(MayaModelLogic.filtered(all, MayaModelLogic.Filter.FREE, "deepseek")));
        // The blank Recommended tab still uses the old filter.
        assertEquals(Arrays.asList("opencode/deepseek-v4.1-flash-free", "openrouter/deepseek-v4.1-flash"),
                ids(MayaModelLogic.filtered(all, MayaModelLogic.Filter.RECOMMENDED, "")));
    }

    @Test
    public void hiddenCurrentIsNotForcedIntoShortListAtRestButStillLeadsAllFilters() {
        MayaModelLogic.Model current = new MayaModelLogic.Model(
                "openrouter/hidden-current", "Hidden current", "openrouter", false, true,
                true, true, false, true, true, 0.14, 0.28, 128_000, "2026-06-01", true, false);
        List<MayaModelLogic.Model> all = new ArrayList<>(sample());
        all.add(current);
        assertFalse("Recommended at rest stays the short list",
                ids(MayaModelLogic.visible(all, MayaModelLogic.Filter.RECOMMENDED, ""))
                        .contains("openrouter/hidden-current"));
        assertFalse("Free at rest stays the short list",
                ids(MayaModelLogic.visible(all, MayaModelLogic.Filter.FREE, ""))
                        .contains("openrouter/hidden-current"));
        for (MayaModelLogic.Filter f : new MayaModelLogic.Filter[]{MayaModelLogic.Filter.ALL,
                MayaModelLogic.Filter.CHEAP, MayaModelLogic.Filter.SEES_PICTURES}) {
            List<MayaModelLogic.Model> shown = MayaModelLogic.visible(all, f, "");
            assertEquals("current hidden model leads " + f, "openrouter/hidden-current", shown.get(0).id);
        }
        assertTrue("search finds hidden model",
                ids(MayaModelLogic.visible(all, MayaModelLogic.Filter.RECOMMENDED, "hidden current"))
                        .contains("openrouter/hidden-current"));
    }

    @Test
    public void lastUpdatedIsNotTreatedAsReleaseDate() {
        String json = "{\"opencode\":{\"models\":{\"updated-model\":{"
                + "\"name\":\"Updated Model\",\"cost\":{\"input\":0,\"output\":0},"
                + "\"attachment\":true,\"tool_call\":true,\"last_updated\":\"2026-12-27\"}}}}";
        List<FreeModels.CatalogEntry> parsed = FreeModels.parseCatalogueJson(json);
        assertEquals(1, parsed.size());
        assertEquals("last_updated is not a release date", "", parsed.get(0).released);
        assertEquals("", MayaModelLogic.releaseText(new MayaModelLogic.Model(
                "opencode/updated-model", "Updated Model", "OpenCode", true, true,
                true, true, false, true, true, 0, 0, 0, parsed.get(0).released, false)));
    }

    @Test
    public void paidOrUnknownModelsAskBeforeTakingOverNewChats() {
        assertFalse(MayaModelLogic.requiresPaidConfirm(freeSafe("a", "A")));
        assertTrue(MayaModelLogic.requiresPaidConfirm(paidCheap("b", "B")));
        assertTrue(MayaModelLogic.requiresPaidConfirm(model("u", "U", "opencode", false, false,
                true, true, false, true, false, 0, 0, 0, "", false)));
        assertFalse(MayaModelLogic.requiresPaidConfirm(null));
        assertTrue("an existing paid default is not changed by the first-run defaults",
                !MayaFirstRunLogic.useOpencodeDefaults(false, true, "opencode", "opencode"));
    }

    @Test
    public void catalogueAndProviderListsKeepRealPriceContextAndRelease() throws Exception {
        String json = "{\"opencode\":{\"models\":{\"paid-model\":{"
                + "\"name\":\"Paid Model\",\"cost\":{\"input\":1.5,\"output\":2.5},"
                + "\"limit\":{\"context\":200000},\"attachment\":true,\"tool_call\":true,"
                + "\"release_date\":\"2026-06-15\"}}}}";
        List<FreeModels.CatalogEntry> parsed = FreeModels.parseCatalogueJson(json);
        assertEquals(1, parsed.size());
        FreeModels.CatalogEntry entry = parsed.get(0);
        assertFalse(entry.free);
        assertTrue(entry.hasPrice);
        assertEquals(1.5, entry.priceIn, 0.0001);
        assertEquals(2.5, entry.priceOut, 0.0001);
        assertEquals(200_000L, entry.context);
        assertEquals("2026-06-15", entry.released);

        JSONArray models = Relay.parseModels("{\"data\":[{\"id\":\"paid/vision\",\"name\":\"Vision\","
                + "\"created\":1780272000,\"architecture\":{\"input_modalities\":[\"image\"]},"
                + "\"supported_parameters\":[\"tools\"],\"pricing\":{\"prompt\":\"0.000001\","
                + "\"completion\":\"0.000002\"}}]}", false);
        JSONObject stored = models.getJSONObject(0);
        assertEquals(1780272000L, stored.optLong("created"));
        assertEquals(1.0, stored.optDouble("priceIn"), 0.0001);
        assertEquals(2.0, stored.optDouble("priceOut"), 0.0001);
    }

    private static List<String> ids(List<MayaModelLogic.Model> models) {
        List<String> out = new ArrayList<>();
        for (MayaModelLogic.Model m : models) out.add(m.id);
        return out;
    }
}
