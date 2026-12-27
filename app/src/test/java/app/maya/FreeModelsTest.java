package app.maya;

import org.junit.Test;

import java.util.ArrayList;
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
        // Must pass the non-empty live list (empty liveIds never skips the check).
        assertEquals(Collections.singletonList("opencode/deepseek-v4.1-flash-free"),
                FreeModels.matchApproved(parsed, Collections.singletonList("opencode/deepseek-v4.1-flash-free")));
        assertTrue(FreeModels.matchApproved(parsed, Collections.<String>emptyList()).isEmpty());
        assertFalse(FreeModels.isVerifiedFree(parsed, "opencode/missing-meta"));
        assertFalse(FreeModels.isVerifiedFree(parsed, "opencode/paid-model"));

        assertTrue(FreeModels.parseCatalogueJson("").isEmpty());
        assertTrue(FreeModels.parseCatalogueJson("not json").isEmpty());
        assertTrue(FreeModels.parseCatalogueJson("{}").isEmpty());
    }

    @Test
    public void exactApprovedIdsOnlyRejectsLookalikeNamesAndExperimentalIds() {
        List<FreeModels.CatalogEntry> entries = Arrays.asList(
                entry("opencode/deepseek-v4.1-flash-free-experimental", "DeepSeek V4.1 Flash Free Experimental",
                        true, true, true, false, false),
                entry("opencode/some-other-id", "DeepSeek V4.1 Flash Free",
                        true, true, true, false, false),
                entry("opencode/hy4-flash-free-beta", "Hy4.1 flash Free Beta",
                        true, true, true, false, false),
                // Exact approved ids with missing retention may rely on OpenCode's published 2026-12-25 policy.
                entry("opencode/deepseek-v4.1-flash-free", "DeepSeek V4.1 Flash 1214 Free",
                        true, true, true, false, false),
                entry("opencode/hy4-flash-free", "Hy4.1 flash Free",
                        true, true, true, false, false)
        );
        List<String> liveIds = Arrays.asList(
                "opencode/deepseek-v4.1-flash-free-experimental",
                "opencode/some-other-id",
                "opencode/hy4-flash-free-beta",
                "opencode/deepseek-v4.1-flash-free",
                "opencode/hy4-flash-free"
        );
        assertEquals(Arrays.asList(
                "opencode/deepseek-v4.1-flash-free",
                "opencode/hy4-flash-free"
        ), FreeModels.matchApproved(entries, liveIds));

        // Lookalike/experimental ids must land in retentionFallback (ask consent first), never auto-approved.
        List<String> fallback = FreeModels.retentionFallbackModels(entries, liveIds);
        assertTrue(fallback.contains("opencode/deepseek-v4.1-flash-free-experimental"));
        assertTrue(fallback.contains("opencode/some-other-id"));
        assertTrue(fallback.contains("opencode/hy4-flash-free-beta"));

        // If an exact approved id explicitly reports keepsData=true, it is demoted immediately.
        List<FreeModels.CatalogEntry> demoted = Collections.singletonList(
                entry("opencode/deepseek-v4.1-flash-free", "DeepSeek V4.1 Flash 1214 Free",
                        true, true, true, true, true));
        assertTrue(FreeModels.matchApproved(demoted,
                Collections.singletonList("opencode/deepseek-v4.1-flash-free")).isEmpty());
    }

    @Test
    public void emptyStaleUnreadableOrNewlyPricedListRefusesFreeDefaultRun() {
        List<FreeModels.CatalogEntry> good = standardLive();
        List<String> goodIds = Arrays.asList(
                "opencode/deepseek-v4.1-flash-free",
                "opencode/hy4-flash-free");
        long now = 10_000_000L;

        // Verified fresh works.
        FreeModels.CatalogSnapshot fresh = new FreeModels.CatalogSnapshot(
                FreeModels.CatalogState.VERIFIED_FRESH, good, now - 1000L);
        assertTrue(FreeModels.selectDefaultFreeModel(fresh, goodIds,
                Collections.<String>emptySet(), Collections.<String>emptySet(),
                Collections.<String, Long>emptyMap(), now, false).allowed());

        // Empty live list refuses even with a fresh catalogue (never skips the live-list check).
        FreeModels.Selection emptyLive = FreeModels.selectDefaultFreeModel(fresh, Collections.<String>emptyList(),
                Collections.<String>emptySet(), Collections.<String>emptySet(),
                Collections.<String, Long>emptyMap(), now, false);
        assertFalse(emptyLive.allowed());
        assertEquals(FreeModels.StopKind.LIST_UNAVAILABLE, emptyLive.stopKind);

        // Stale catalogue refuses free default run.
        FreeModels.CatalogState staleState = FreeModels.classifyCatalog(
                true, true, true, good.size(), now - FreeModels.CATALOGUE_MAX_AGE_MS - 1, now,
                FreeModels.CATALOGUE_MAX_AGE_MS);
        assertEquals(FreeModels.CatalogState.STALE, staleState);
        FreeModels.Selection staleSel = FreeModels.resolveForOpenCode("", "",
                new FreeModels.CatalogSnapshot(staleState, good, now - FreeModels.CATALOGUE_MAX_AGE_MS - 1),
                goodIds, Collections.<String>emptySet(), Collections.<String>emptySet(),
                Collections.<String, Long>emptyMap(), now, false);
        assertFalse(staleSel.allowed());
        assertEquals(FreeModels.StopKind.LIST_UNAVAILABLE, staleSel.stopKind);

        // Missing/unreadable catalogue after an earlier good read refuses free default run.
        FreeModels.CatalogState unreadableState = FreeModels.classifyCatalog(
                true, false, false, 0, now, now, FreeModels.CATALOGUE_MAX_AGE_MS);
        assertEquals(FreeModels.CatalogState.MISSING_OR_UNREADABLE, unreadableState);
        FreeModels.Selection unreadableSel = FreeModels.resolveForOpenCode("", "",
                new FreeModels.CatalogSnapshot(unreadableState, Collections.<FreeModels.CatalogEntry>emptyList(), 0),
                goodIds, Collections.<String>emptySet(), Collections.<String>emptySet(),
                Collections.<String, Long>emptyMap(), now, false);
        assertFalse(unreadableSel.allowed());
        assertEquals(FreeModels.StopKind.LIST_UNAVAILABLE, unreadableSel.stopKind);

        // User's own chosen model is NOT blocked by stale/unreadable free catalogue.
        FreeModels.Selection ownModel = FreeModels.resolveForOpenCode("anthropic/claude-sonnet-4-5", "",
                new FreeModels.CatalogSnapshot(unreadableState, Collections.<FreeModels.CatalogEntry>emptyList(), 0),
                Collections.<String>emptyList(), Collections.<String>emptySet(),
                Collections.<String>emptySet(), Collections.<String, Long>emptyMap(), now, false);
        assertTrue(ownModel.allowed());
        assertTrue(ownModel.isUserChoice);
        assertEquals("anthropic/claude-sonnet-4-5", ownModel.model);

        // Newly priced model in refreshed catalogue is refused immediately.
        List<FreeModels.CatalogEntry> newlyPriced = Collections.singletonList(
                entry("opencode/deepseek-v4.1-flash-free", "DeepSeek V4.1 Flash 1214 Free",
                        false, true, true, true, false));
        FreeModels.Selection pricedSel = FreeModels.selectDefaultFreeModel(
                new FreeModels.CatalogSnapshot(FreeModels.CatalogState.VERIFIED_FRESH, newlyPriced, now),
                Collections.singletonList("opencode/deepseek-v4.1-flash-free"),
                Collections.<String>emptySet(), Collections.<String>emptySet(),
                Collections.<String, Long>emptyMap(), now, false);
        assertFalse(pricedSel.allowed());
        assertEquals(FreeModels.StopKind.NO_APPROVED_MODEL, pricedSel.stopKind);
    }

    @Test
    public void neverAutoSwitchesAfterSideEffectButSwitchesAfterReadOnly() {
        assertFalse(FreeModels.isSideEffectTool("mcp__phone__read_screen"));
        assertFalse(FreeModels.isSideEffectTool("screenshot"));
        assertTrue(FreeModels.isSideEffectTool("mcp__phone__tap"));
        assertTrue(FreeModels.isSideEffectTool("mcp__phone__type_text"));
        assertTrue(FreeModels.isSideEffectTool("send_sms"));
        assertTrue(FreeModels.isSideEffectTool("bash"));
        assertTrue(FreeModels.isSideEffectTool("unknown_future_tool")); // fail-closed

        List<FreeModels.CatalogEntry> live = standardLive();
        List<String> ids = Arrays.asList("opencode/deepseek-v4.1-flash-free", "opencode/hy4-flash-free");
        String first = "opencode/deepseek-v4.1-flash-free";

        // Read-only steps only -> auto-switches on BUSY and GONE.
        FreeModels.FailureDecision afterRead = FreeModels.decideAfterFailure(
                false, false, "HTTP 503 Service unavailable", first,
                Collections.singleton(first), 0, Collections.<String>emptySet(),
                Collections.<String, Long>emptyMap(), live, ids, 1000L, false,
                FreeModels.anyActionDone(Arrays.asList("read_screen", "screenshot")), "");
        assertEquals(FreeModels.FailureAction.SWITCH_FREE, afterRead.action);
        assertEquals("opencode/hy4-flash-free", afterRead.nextModel);

        // After a side-effecting tool -> STOPS, says what was done, never switches silently.
        FreeModels.FailureDecision afterTapBusy = FreeModels.decideAfterFailure(
                false, false, "HTTP 503 Service unavailable", first,
                Collections.singleton(first), 0, Collections.<String>emptySet(),
                Collections.<String, Long>emptyMap(), live, ids, 1000L, false,
                FreeModels.anyActionDone(Arrays.asList("read_screen", "mcp__phone__tap")),
                "- Tapped Send");
        assertEquals(FreeModels.FailureAction.STOP_AFTER_ACTION, afterTapBusy.action);
        assertNull(afterTapBusy.nextModel);
        assertTrue(afterTapBusy.message.contains("Tapped Send"));

        FreeModels.FailureDecision afterTapGone = FreeModels.decideAfterFailure(
                false, false, "Model not found", first,
                Collections.singleton(first), 0, Collections.<String>emptySet(),
                Collections.<String, Long>emptyMap(), live, ids, 1000L, false,
                true, "- Typed message");
        assertEquals(FreeModels.FailureAction.STOP_AFTER_ACTION, afterTapGone.action);
        assertNull(afterTapGone.nextModel);
        assertTrue(afterTapGone.markUnavailable);

        // Continuation prompt tells the next model what was already done and not to repeat it.
        String cont = FreeModels.formatContinuationPrompt(first, "- Tapped Send", "Send the photo");
        assertTrue(cont.contains("Tapped Send"));
        assertTrue(cont.contains("Do NOT repeat"));
        assertTrue(cont.contains("Send the photo"));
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
        assertEquals(FreeModels.StopKind.LIST_UNAVAILABLE, empty.stopKind);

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

        // Used up: marks limited and tries another approved free model that can take over.
        FreeModels.FailureDecision usedUp = FreeModels.decideAfterFailure(
                false, false, "Free usage limit reached.", first, Collections.singleton(first), 0,
                Collections.<String>emptySet(), Collections.<String, Long>emptyMap(),
                live, ids, 1000L, false);
        assertEquals(FreeModels.FailureKind.USED_UP, usedUp.kind);
        assertEquals(FreeModels.FailureAction.SWITCH_FREE, usedUp.action);
        assertEquals(second, usedUp.nextModel);
        assertTrue(usedUp.markLimited);
        assertEquals(0L, usedUp.resetAt);

        // Used up on the last approved model: offers Try later / Add a connection with the reset time if known.
        FreeModels.FailureDecision usedUpLast = FreeModels.decideAfterFailure(
                false, false, "Free usage limit reached. Resets in 3h", second, bothTried, 1,
                Collections.<String>emptySet(), Collections.<String, Long>emptyMap(),
                live, ids, 1000L, false);
        assertEquals(FreeModels.FailureKind.USED_UP, usedUpLast.kind);
        assertEquals(FreeModels.FailureAction.OFFER_LATER_OR_ACCOUNT, usedUpLast.action);
        assertTrue(usedUpLast.markLimited);
        assertNull(usedUpLast.nextModel);
        assertEquals(1000L + 3 * Limits.HOUR, usedUpLast.resetAt);

        // Used up with no time given: resetAt stays 0 (unknown, never guessed).
        FreeModels.FailureDecision usedUpNoTime = FreeModels.decideAfterFailure(
                false, false, "Free usage limit reached.", second, bothTried, 1,
                Collections.<String>emptySet(), Collections.<String, Long>emptyMap(),
                live, ids, 1000L, false);
        assertEquals(FreeModels.FailureAction.OFFER_LATER_OR_ACCOUNT, usedUpNoTime.action);
        assertEquals(0L, usedUpNoTime.resetAt);

        // Used up while switching to another approved model: the service-given reset time is kept too.
        FreeModels.FailureDecision usedUpSwitchTimed = FreeModels.decideAfterFailure(
                false, false, "Free usage limit reached. Resets in 3h", first, Collections.singleton(first), 0,
                Collections.<String>emptySet(), Collections.<String, Long>emptyMap(),
                live, ids, 1000L, false);
        assertEquals(FreeModels.FailureAction.SWITCH_FREE, usedUpSwitchTimed.action);
        assertEquals(1000L + 3 * Limits.HOUR, usedUpSwitchTimed.resetAt);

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
    public void freeLimitCardResetTimeIsOnlyWhatTheServiceGave() {
        String id = "opencode/card-reset-check-" + System.nanoTime();
        List<String> approved = Collections.singletonList(id);

        // No time from the service: the model still cools down for an hour, but the card is not given a reset time.
        FreeModels.markLimited(id, 0L, 1_000L);
        assertEquals(0L, FreeModels.freeLimitResetNow(approved, 2_000L));

        // A service-given time is shown.
        FreeModels.markLimited(id, 5_000L, 1_000L);
        assertEquals(5_000L, FreeModels.freeLimitResetNow(approved, 2_000L));
        assertEquals(0L, FreeModels.freeLimitResetNow(approved, 5_000L));

        // A later limit with no time clears the old service time (never falls back to the cooldown).
        FreeModels.markLimited(id, 0L, 6_000L);
        assertEquals(0L, FreeModels.freeLimitResetNow(approved, 7_000L));

        // The earliest service-given time among the approved models wins.
        Map<String, Long> given = new HashMap<>();
        given.put("a", 9_000L);
        given.put("b", 8_000L);
        given.put("c", 0L);
        assertEquals(8_000L, FreeModels.freeLimitReset(
                given, Arrays.asList("a", "b", "c"), 1_000L));
        assertEquals(0L, FreeModels.freeLimitReset(
                given, Collections.singletonList("c"), 1_000L));
    }

    @Test
    public void onlyOneFreeLimitCardStandsUntilMayaAnswers() {
        List<Sessions.Msg> messages = new ArrayList<>();
        assertFalse(FreeModels.hasActiveFreeLimitCard(messages));
        messages.add(new Sessions.Msg(Bubble.Kind.USER, "hello"));
        assertFalse(FreeModels.hasActiveFreeLimitCard(messages));

        Sessions.Msg card = new Sessions.Msg(Bubble.Kind.NOTE, "The free limit is used up.");
        card.freeLimit = true;
        messages.add(card);
        assertTrue(FreeModels.hasActiveFreeLimitCard(messages));

        // Another send that hits the same limit does not add a second card.
        messages.add(new Sessions.Msg(Bubble.Kind.USER, "try again"));
        messages.add(new Sessions.Msg(Bubble.Kind.NOTE, "other note"));
        assertTrue(FreeModels.hasActiveFreeLimitCard(messages));

        // After Maya answers again, a later limit may show its own new card.
        messages.add(new Sessions.Msg(Bubble.Kind.MAYA, "I'm back."));
        assertFalse(FreeModels.hasActiveFreeLimitCard(messages));
    }

    @Test
    public void openCodeFreeLimitFailureRecognisesFreeModelsOnly() {
        List<FreeModels.CatalogEntry> live = standardLive();
        String quoted = "Free usage limit reached. Connect a provider or subscribe to OpenCode Go to keep going, or switch models.";
        assertTrue(FreeModels.isOpenCodeFreeLimitFailure(
                "opencode/deepseek-v4.1-flash-free", quoted, live, 1000L));
        assertTrue(FreeModels.isOpenCodeFreeLimitFailure(
                "opencode/big-pickle", "Free usage limit reached.", Collections.<FreeModels.CatalogEntry>emptyList(), 1000L));
        assertFalse(FreeModels.isOpenCodeFreeLimitFailure(
                "opencode/paid-pro", quoted, live, 1000L));
        assertFalse(FreeModels.isOpenCodeFreeLimitFailure(
                "opencode/deepseek-v4.1-flash-free", "Provider returned error", live, 1000L));
        assertFalse(FreeModels.isOpenCodeFreeLimitFailure(
                "opencode/deepseek-v4.1-flash-free", "HTTP 503", live, 1000L));
        assertFalse(FreeModels.isOpenCodeFreeLimitFailure(
                "opencode/deepseek-v4.1-flash-free", "OpenCode Go weekly usage limit reached.", live, 1000L));
        assertFalse(FreeModels.isOpenCodeFreeLimitFailure(
                "opencode/paid-other", "Free usage limit reached.",
                Collections.singletonList(entry("opencode/paid-other", "Paid Other", false, true, true, true, false)), 1000L));

        // A user-chosen free model at its limit stops with the card instead of a raw error, and never switches.
        List<String> ids = Arrays.asList("opencode/deepseek-v4.1-flash-free", "opencode/hy4-flash-free");
        FreeModels.FailureDecision freeUser = FreeModels.decideAfterFailure(
                true, false, quoted, "opencode/deepseek-v4.1-flash-free",
                Collections.singleton("opencode/deepseek-v4.1-flash-free"), 0,
                Collections.<String>emptySet(), Collections.<String, Long>emptyMap(),
                live, ids, 1000L, false);
        assertEquals(FreeModels.FailureKind.USED_UP, freeUser.kind);
        assertEquals(FreeModels.FailureAction.OFFER_LATER_OR_ACCOUNT, freeUser.action);
        assertNull(freeUser.nextModel);
        assertTrue(freeUser.markLimited);
        assertEquals("This free model has reached its limit for now.", freeUser.message);
    }

    @Test
    public void freeLimitRetryKeepsTaskAndDoesNotClaimAnAction() {
        String cont = FreeModels.formatContinuationPrompt(
                "opencode/deepseek-v4.1-flash-free", "", "Send the message");
        assertTrue(cont.contains("Send the message"));
        assertTrue(cont.contains("Do NOT repeat any step that is already done."));
        assertFalse(cont.contains("(an action on the phone)"));
        assertTrue(cont.contains("no finished steps were recorded"));
        assertTrue(cont.contains("Check on the phone whether the step was already done before you send, call, post or delete anything."));
        assertFalse(cont.contains("stopped before doing anything"));
        FreeModels.ContinuePlan plan = FreeModels.ContinuePlan.build(
                new FreeModels.ContinuationRecord("opencode/deepseek-v4.1-flash-free", "", "Send the message"),
                false, "");
        assertEquals("Send the message", plan.prompt);
        assertNotNull(plan.continuation);
        assertFalse(plan.prompt.contains("Do NOT repeat"));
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
