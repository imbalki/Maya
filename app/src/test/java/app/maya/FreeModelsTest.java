package app.maya;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.*;

/**
 * JVM unit tests for E2 free-AI rules: approved list order, live-catalogue checks,
 * no unnamed or unrequested paid model, every row of the failure table, and no retry loops.
 */
public class FreeModelsTest {
    private static FreeModels.CatalogEntry entry(String id, String name, boolean free,
                                                   boolean images, boolean tools,
                                                   boolean retentionKnown, boolean keepsData) {
        return new FreeModels.CatalogEntry(id, name, free, images, tools, retentionKnown, keepsData);
    }

    private static List<FreeModels.CatalogEntry> standardLive() {
        return Arrays.asList(
                entry("opencode/big-pickle", "Big Pickle", true, false, true, true, true),
                entry("opencode/hy4-flash-free", "Hy4 Flash Free", true, true, true, true, false),
                entry("opencode/deepseek-v4.1-flash-free", "DeepSeek V4.1 Flash Free", true, true, true, true, false),
                entry("opencode/paid-pro", "Paid Pro", false, true, true, true, false),
                entry("openrouter/deepseek-v4.1-flash-free", "DeepSeek V4.1 Flash Free", true, true, true, true, false)
        );
    }

    @Test
    public void approvedOrderPutsDeepSeekBeforeHy4AndExcludesOthers() {
        List<String> liveIds = Arrays.asList(
                "opencode/big-pickle",
                "opencode/hy4-flash-free",
                "opencode/deepseek-v4.1-flash-free",
                "opencode/paid-pro",
                "openrouter/deepseek-v4.1-flash-free"
        );
        List<String> approved = FreeModels.matchApproved(standardLive(), liveIds);
        assertEquals(Arrays.asList(
                "opencode/deepseek-v4.1-flash-free",
                "opencode/hy4-flash-free"
        ), approved);

        List<String> retention = FreeModels.retentionFallbackModels(standardLive(), liveIds);
        assertEquals(Collections.singletonList("opencode/big-pickle"), retention);
    }

    @Test
    public void modelMissingImagesToolsFreeOrMarkedKeepsDataIsNotApproved() {
        List<FreeModels.CatalogEntry> entries = Arrays.asList(
                entry("opencode/deepseek-v4.1-flash-free", "DeepSeek V4.1 Flash Free", true, false, true, true, false),
                entry("opencode/hy4-flash-free", "Hy4 Flash Free", true, true, false, true, false),
                entry("opencode/deepseek-v4.1-flash-free-paid", "DeepSeek V4.1 Flash Free", false, true, true, true, false),
                entry("opencode/hy4-flash-free-ret", "Hy4 Flash Free", true, true, true, true, true)
        );
        assertTrue(FreeModels.matchApproved(entries, Collections.<String>emptyList()).isEmpty());
    }

    @Test
    public void parseCatalogueJsonFailsClosedWhenMetadataMissing() {
        String json = "{"
                + "\"opencode\":{\"models\":{"
                + "\"deepseek-v4.1-flash-free\":{"
                + "\"name\":\"DeepSeek V4.1 Flash Free\","
                + "\"cost\":{\"input\":0,\"output\":0},"
                + "\"modalities\":{\"input\":[\"text\",\"image\"]},"
                + "\"tool_call\":true,"
                + "\"zero_data_retention\":true"
                + "},"
                + "\"missing-meta\":{\"name\":\"Unknown\"},"
                + "\"paid-model\":{\"name\":\"Paid\",\"cost\":{\"input\":1,\"output\":2},\"attachment\":true,\"tool_call\":true}"
                + "}}}";
        List<FreeModels.CatalogEntry> parsed = FreeModels.parseCatalogueJson(json);
        assertEquals(3, parsed.size());
        assertEquals(Collections.singletonList("opencode/deepseek-v4.1-flash-free"),
                FreeModels.matchApproved(parsed, Collections.<String>emptyList()));
        assertFalse(FreeModels.isVerifiedFree(parsed, "opencode/missing-meta"));
        assertFalse(FreeModels.isVerifiedFree(parsed, "opencode/paid-model"));

        assertTrue(FreeModels.parseCatalogueJson("").isEmpty());
        assertTrue(FreeModels.parseCatalogueJson("not json").isEmpty());
        assertTrue(FreeModels.parseCatalogueJson("{}").isEmpty());
    }

    @Test
    public void neverStartsUnnamedOrPaidModelWithoutUserChoice() {
        // Empty / unknown live list -> refuses instead of returning "" or guessing an id.
        FreeModels.Selection empty = FreeModels.resolveForOpenCode(
                "", "", Collections.<FreeModels.CatalogEntry>emptyList(),
                Collections.<String>emptyList(), Collections.<String>emptySet(),
                Collections.<String>emptySet(), Collections.<String, Long>emptyMap(),
                1000L, false);
        assertFalse(empty.allowed());
        assertNull(empty.model);
        assertEquals(FreeModels.StopKind.NO_APPROVED_MODEL, empty.stopKind);

        // Only paid models in live list -> refuses.
        List<FreeModels.CatalogEntry> paidOnly = Collections.singletonList(
                entry("opencode/paid-model", "Paid Model", false, true, true, true, false));
        FreeModels.Selection paid = FreeModels.resolveForOpenCode(
                null, null, paidOnly, Collections.singletonList("opencode/paid-model"),
                Collections.<String>emptySet(), Collections.<String>emptySet(),
                Collections.<String, Long>emptyMap(), 1000L, false);
        assertFalse(paid.allowed());
        assertNull(paid.model);

        // User's own chosen model is always preserved verbatim.
        FreeModels.Selection userChoice = FreeModels.resolveForOpenCode(
                "@openrouter-1/deepseek/deepseek-v4.1-flash", "", paidOnly,
                Collections.<String>emptyList(), Collections.<String>emptySet(),
                Collections.<String>emptySet(), Collections.<String, Long>emptyMap(),
                1000L, false);
        assertTrue(userChoice.allowed());
        assertTrue(userChoice.isUserChoice);
        assertEquals("@openrouter-1/deepseek/deepseek-v4.1-flash", userChoice.model);
    }

    @Test
    public void retentionOnlyModelsRequireConsent() {
        List<FreeModels.CatalogEntry> onlyBigPickle = Collections.singletonList(
                entry("opencode/big-pickle", "Big Pickle", true, false, true, true, true));
        List<String> ids = Collections.singletonList("opencode/big-pickle");

        FreeModels.Selection ask = FreeModels.selectDefaultFreeModel(
                onlyBigPickle, ids, Collections.<String>emptySet(),
                Collections.<String>emptySet(), Collections.<String, Long>emptyMap(),
                1000L, false);
        assertFalse(ask.allowed());
        assertEquals(FreeModels.StopKind.ASK_DATA_RETENTION, ask.stopKind);

        FreeModels.Selection allowed = FreeModels.selectDefaultFreeModel(
                onlyBigPickle, ids, Collections.<String>emptySet(),
                Collections.<String>emptySet(), Collections.<String, Long>emptyMap(),
                1000L, true);
        assertTrue(allowed.allowed());
        assertTrue(allowed.mayKeepData);
        assertEquals("opencode/big-pickle", allowed.model);
    }

    @Test
    public void failureTableCoversAllRowsAndNoInternet() {
        List<FreeModels.CatalogEntry> live = standardLive();
        List<String> ids = Arrays.asList(
                "opencode/deepseek-v4.1-flash-free",
                "opencode/hy4-flash-free",
                "opencode/big-pickle");
        String first = "opencode/deepseek-v4.1-flash-free";
        String second = "opencode/hy4-flash-free";

        // No internet: distinct from busy/used-up/gone, never marks limited or switches.
        FreeModels.FailureDecision offline = FreeModels.decideAfterFailure(
                false, true, "HTTP 503", first, Collections.singleton(first), 0,
                Collections.<String>emptySet(), Collections.<String, Long>emptyMap(),
                live, ids, 1000L, false);
        assertEquals(FreeModels.FailureKind.NO_INTERNET, offline.kind);
        assertEquals(FreeModels.FailureAction.SHOW_NO_INTERNET, offline.action);
        assertNull(offline.nextModel);
        assertFalse(offline.markLimited);
        assertFalse(offline.markUnavailable);

        FreeModels.FailureDecision dns = FreeModels.decideAfterFailure(
                false, false, "Could not resolve host opencode.ai", first, Collections.singleton(first), 0,
                Collections.<String>emptySet(), Collections.<String, Long>emptyMap(),
                live, ids, 1000L, false);
        assertEquals(FreeModels.FailureKind.NO_INTERNET, dns.kind);

        // Busy: tries another approved free model and says so.
        FreeModels.FailureDecision busy = FreeModels.decideAfterFailure(
                false, false, "HTTP 503 Service unavailable", first, Collections.singleton(first), 0,
                Collections.<String>emptySet(), Collections.<String, Long>emptyMap(),
                live, ids, 1000L, false);
        assertEquals(FreeModels.FailureKind.BUSY, busy.kind);
        assertEquals(FreeModels.FailureAction.SWITCH_FREE, busy.action);
        assertEquals(second, busy.nextModel);
        assertFalse(busy.markLimited);
        assertTrue(busy.message.contains("busy"));

        // Busy after all approved tried -> stops with Try later / Use my own account (never data-retention!).
        Set<String> bothTried = new HashSet<>(Arrays.asList(first, second));
        FreeModels.FailureDecision busyDone = FreeModels.decideAfterFailure(
                false, false, "overloaded", second, bothTried, 1,
                Collections.<String>emptySet(), Collections.<String, Long>emptyMap(),
                live, ids, 1000L, false);
        assertEquals(FreeModels.FailureAction.OFFER_LATER_OR_ACCOUNT, busyDone.action);
        assertNull(busyDone.nextModel);

        // Used up: marks limited and offers Try later / Use my own account.
        FreeModels.FailureDecision usedUp = FreeModels.decideAfterFailure(
                false, false, "Free usage limit reached.", first, Collections.singleton(first), 0,
                Collections.<String>emptySet(), Collections.<String, Long>emptyMap(),
                live, ids, 1000L, false);
        assertEquals(FreeModels.FailureKind.USED_UP, usedUp.kind);
        assertEquals(FreeModels.FailureAction.OFFER_LATER_OR_ACCOUNT, usedUp.action);
        assertTrue(usedUp.markLimited);
        assertNull(usedUp.nextModel);

        // Gone: moves to another approved free model.
        FreeModels.FailureDecision gone = FreeModels.decideAfterFailure(
                false, false, "Model not found", first, Collections.singleton(first), 0,
                Collections.<String>emptySet(), Collections.<String, Long>emptyMap(),
                live, ids, 1000L, false);
        assertEquals(FreeModels.FailureKind.GONE, gone.kind);
        assertEquals(FreeModels.FailureAction.SWITCH_FREE, gone.action);
        assertEquals(second, gone.nextModel);
        assertTrue(gone.markUnavailable);

        // Gone on last approved model when only retention model remains -> ask first.
        FreeModels.FailureDecision goneAsk = FreeModels.decideAfterFailure(
                false, false, "Model not found", second, bothTried, 1,
                Collections.singleton(first), Collections.<String, Long>emptyMap(),
                live, ids, 1000L, false);
        assertEquals(FreeModels.FailureAction.ASK_DATA_RETENTION, goneAsk.action);
        assertNull(goneAsk.nextModel);

        // Gone when nothing free remains at all -> offer Try later / Use my own account.
        List<FreeModels.CatalogEntry> noRetention = Arrays.asList(
                entry(first, "DeepSeek V4.1 Flash Free", true, true, true, true, false),
                entry(second, "Hy4 Flash Free", true, true, true, true, false));
        FreeModels.FailureDecision goneNone = FreeModels.decideAfterFailure(
                false, false, "Model not found", second, bothTried, 1,
                Collections.singleton(first), Collections.<String, Long>emptyMap(),
                noRetention, Arrays.asList(first, second), 1000L, false);
        assertEquals(FreeModels.FailureAction.OFFER_LATER_OR_ACCOUNT, goneNone.action);
        assertNull(goneNone.nextModel);
    }

    @Test
    public void userChosenModelNeverSwitchesAndRetriesAreCapped() {
        List<FreeModels.CatalogEntry> live = standardLive();
        List<String> ids = Arrays.asList(
                "opencode/deepseek-v4.1-flash-free",
                "opencode/hy4-flash-free",
                "opencode/big-pickle");

        // User's paid model fails -> NEVER switches to another paid or free model.
        FreeModels.FailureDecision userPaid = FreeModels.decideAfterFailure(
                true, false, "Free usage limit reached.", "opencode/paid-pro",
                Collections.singleton("opencode/paid-pro"), 0,
                Collections.<String>emptySet(), Collections.<String, Long>emptyMap(),
                live, ids, 1000L, true);
        assertEquals(FreeModels.FailureAction.SHOW_ERROR, userPaid.action);
        assertNull(userPaid.nextModel);

        // Switch cap stops endless retries even if another approved model exists.
        FreeModels.FailureDecision capped = FreeModels.decideAfterFailure(
                false, false, "HTTP 503", "opencode/deepseek-v4.1-flash-free",
                Collections.singleton("opencode/deepseek-v4.1-flash-free"),
                FreeModels.MAX_FREE_SWITCHES,
                Collections.<String>emptySet(), Collections.<String, Long>emptyMap(),
                live, ids, 1000L, false);
        assertEquals(FreeModels.FailureAction.OFFER_LATER_OR_ACCOUNT, capped.action);
        assertNull(capped.nextModel);
    }

    @Test
    public void allLimitedResolvesToAllUsedUpAndLiveChangeIsRespected() {
        List<FreeModels.CatalogEntry> live = Arrays.asList(
                entry("opencode/deepseek-v4.1-flash-free", "DeepSeek V4.1 Flash Free", true, true, true, true, false));
        List<String> ids = Collections.singletonList("opencode/deepseek-v4.1-flash-free");
        Map<String, Long> limits = new HashMap<>();
        limits.put("opencode/deepseek-v4.1-flash-free", 5000L);

        FreeModels.Selection usedUp = FreeModels.selectDefaultFreeModel(
                live, ids, Collections.<String>emptySet(),
                Collections.<String>emptySet(), limits, 1000L, false);
        assertFalse(usedUp.allowed());
        assertEquals(FreeModels.StopKind.ALL_USED_UP, usedUp.stopKind);

        // After expiry, it becomes selectable again.
        FreeModels.Selection back = FreeModels.selectDefaultFreeModel(
                live, ids, Collections.<String>emptySet(),
                Collections.<String>emptySet(), limits, 6000L, false);
        assertTrue(back.allowed());
        assertEquals("opencode/deepseek-v4.1-flash-free", back.model);

        // Removed from liveIds -> no longer selectable.
        FreeModels.Selection removed = FreeModels.selectDefaultFreeModel(
                live, Collections.singletonList("opencode/other-model"),
                Collections.<String>emptySet(), Collections.<String>emptySet(),
                Collections.<String, Long>emptyMap(), 6000L, false);
        assertFalse(removed.allowed());
        assertEquals(FreeModels.StopKind.NO_APPROVED_MODEL, removed.stopKind);
    }
}
