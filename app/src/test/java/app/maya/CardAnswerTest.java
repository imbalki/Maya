package app.maya;

import org.junit.Test;

import java.util.HashSet;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** Card answer origin, unique card IDs, double-tap guard, and notification action URI identity. */
public class CardAnswerTest {
    @Test
    public void nullOriginDefaultsToUnknown() {
        CardAnswer.Answer ans = new CardAnswer.Answer(true, "Yes, always", null);
        assertEquals(CardAnswer.Origin.UNKNOWN, ans.origin);
        assertTrue(ans.approved);
        assertEquals("Yes, always", ans.text);
    }

    @Test
    public void newCardIdsAreDistinct() {
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < 100; i++) {
            String id = CardAnswer.newCardId();
            assertFalse(id.trim().isEmpty());
            assertTrue("Duplicate card ID generated", seen.add(id));
        }
    }

    @Test
    public void staleOrMissingCardIdIsRefusedForEveryOrigin() {
        String current = CardAnswer.newCardId();
        String old = CardAnswer.newCardId();
        assertNotEquals(current, old);
        for (CardAnswer.Origin origin : CardAnswer.Origin.values()) {
            assertFalse(origin.name(), CardAnswer.accepts(current, old, origin, 1000L, 5000L));
            assertFalse(origin.name(), CardAnswer.accepts(current, null, origin, 1000L, 5000L));
            assertFalse(origin.name(), CardAnswer.accepts(null, current, origin, 1000L, 5000L));
            assertFalse(origin.name(), CardAnswer.accepts(null, null, origin, 1000L, 5000L));
            assertTrue(origin.name(), CardAnswer.accepts(current, current, origin, 1000L, 5000L));
        }
    }

    @Test
    public void quickDoubleTapOnReplacementCardIsRefused() {
        String secondCard = CardAnswer.newCardId();
        long shownAt = 10_000L;
        assertFalse(CardAnswer.accepts(secondCard, secondCard, CardAnswer.Origin.TAP, shownAt, shownAt));
        assertFalse(CardAnswer.accepts(secondCard, secondCard, CardAnswer.Origin.TAP, shownAt, shownAt + 120L));
        assertFalse(CardAnswer.accepts(secondCard, secondCard, CardAnswer.Origin.TAP, shownAt,
                shownAt + CardAnswer.TAP_GUARD_MS - 1L));
        assertFalse(CardAnswer.accepts(secondCard, secondCard, CardAnswer.Origin.TAP, shownAt, shownAt - 1L));
        assertTrue(CardAnswer.accepts(secondCard, secondCard, CardAnswer.Origin.TAP, shownAt,
                shownAt + CardAnswer.TAP_GUARD_MS));
        assertTrue(CardAnswer.accepts(secondCard, secondCard, CardAnswer.Origin.TAP, shownAt, shownAt + 1000L));
    }

    @Test
    public void nonTapAnswerIsNotBlockedByDoubleTapGuardButStillNeedsCurrentId() {
        String card1 = CardAnswer.newCardId();
        String card2 = CardAnswer.newCardId();
        long shownAt = 10_000L;
        assertTrue(CardAnswer.accepts(card2, card2, CardAnswer.Origin.SPOKEN, shownAt, shownAt));
        assertTrue(CardAnswer.accepts(card2, card2, CardAnswer.Origin.NOTIFICATION, shownAt, shownAt));
        assertFalse(CardAnswer.accepts(card2, card1, CardAnswer.Origin.SPOKEN, shownAt, shownAt));
        assertFalse(CardAnswer.accepts(card2, card1, CardAnswer.Origin.NOTIFICATION, shownAt, shownAt));
    }

    @Test
    public void actionUrisSeparateCardIdsAndSlotsForApproveDenyAndOptions() {
        String card1 = CardAnswer.newCardId();
        String card2 = CardAnswer.newCardId();

        String card1Opt0 = CardAnswer.actionUri(card1, CardAnswer.optionSlot(0));
        String card2Opt0 = CardAnswer.actionUri(card2, CardAnswer.optionSlot(0));
        String card1Opt1 = CardAnswer.actionUri(card1, CardAnswer.optionSlot(1));
        assertNotEquals(card1Opt0, card2Opt0);
        assertNotEquals(card1Opt0, card1Opt1);
        assertEquals(card1, CardAnswer.cardIdFromUri(card1Opt0));
        assertEquals(card2, CardAnswer.cardIdFromUri(card2Opt0));

        String card1Approve = CardAnswer.actionUri(card1, CardAnswer.SLOT_APPROVE);
        String card1Deny = CardAnswer.actionUri(card1, CardAnswer.SLOT_DENY);
        String card2Approve = CardAnswer.actionUri(card2, CardAnswer.SLOT_APPROVE);
        String card2Deny = CardAnswer.actionUri(card2, CardAnswer.SLOT_DENY);
        assertNotEquals(card1Approve, card1Deny);
        assertNotEquals(card1Approve, card2Approve);
        assertNotEquals(card1Deny, card2Deny);
        assertEquals(card1, CardAnswer.cardIdFromUri(card1Approve));
        assertEquals(card1, CardAnswer.cardIdFromUri(card1Deny));
        assertEquals(card2, CardAnswer.cardIdFromUri(card2Approve));
        assertEquals(card2, CardAnswer.cardIdFromUri(card2Deny));

        assertNull(CardAnswer.actionUri(null, CardAnswer.SLOT_APPROVE));
        assertNull(CardAnswer.actionUri("", CardAnswer.SLOT_APPROVE));
        assertNull(CardAnswer.actionUri(card1, null));
        assertNull(CardAnswer.actionUri(card1, ""));
        assertNull(CardAnswer.cardIdFromUri(null));
        assertNull(CardAnswer.cardIdFromUri("https://example.com/card/" + card1 + "/approve"));
        assertNull(CardAnswer.cardIdFromUri("maya-card://card/" + card1));
        assertNull(CardAnswer.cardIdFromUri("maya-card://card/" + card1 + "/approve/extra"));
        assertNull(CardAnswer.cardIdFromUri("maya-card://card//approve"));
        assertNull(CardAnswer.cardIdFromUri("maya-card://card/" + card1 + "/approve?x=1"));
        assertNull(CardAnswer.cardIdFromUri("maya-card://card/" + card1 + "/approve#frag"));

        assertEquals(card1, CardAnswer.resolvedCardId(card1, card1));
        assertEquals(card1, CardAnswer.resolvedCardId(card1, null));
        assertNull(CardAnswer.resolvedCardId(card1, card2));
        assertNull(CardAnswer.resolvedCardId(null, card2));
        assertNull(CardAnswer.resolvedCardId("", card2));
    }

    @Test
    public void webAnswerRequiresMatchingCardIdEvenWhenTextIsIdentical() {
        String card1 = CardAnswer.newCardId();
        String card2 = CardAnswer.newCardId();
        String sameText = "Tap “Pay now” in Shop";

        // Same text, old card ID -> refused
        assertFalse(CardAnswer.matchesWebAnswer(card2, card1, sameText, sameText));
        // Missing / empty / null card ID -> refused
        assertFalse(CardAnswer.matchesWebAnswer(card2, "", sameText, sameText));
        assertFalse(CardAnswer.matchesWebAnswer(card2, null, sameText, sameText));
        assertFalse(CardAnswer.matchesWebAnswer(null, card2, sameText, sameText));
        // Matching card ID, mismatched text -> refused
        assertFalse(CardAnswer.matchesWebAnswer(card2, card2, sameText, "Different text"));
        // Matching card ID and matching text -> accepted
        assertTrue(CardAnswer.matchesWebAnswer(card2, card2, sameText, sameText));
    }

    @Test
    public void cardChangeDraftSurvivesRotationForSameCardOnly() throws Exception {
        String card1 = CardAnswer.newCardId();
        String card2 = CardAnswer.newCardId();

        CardAnswer.Draft draft = new CardAnswer.Draft(card1, "Say I am running late", 7);
        assertTrue("restores on same card after rotation", draft.matches(card1));
        assertFalse("refuses different card after rotation", draft.matches(card2));
        assertFalse("refuses null or empty card id", draft.matches(null) || draft.matches(""));
        assertEquals("Say I am running late", draft.text);
        assertEquals(7, draft.selection);

        CardAnswer.Draft emptyOrNullId = new CardAnswer.Draft("", "ignored", 2);
        assertFalse(emptyOrNullId.matches(""));
        assertFalse(new CardAnswer.Draft(null, "ignored", 0).matches(null));

        CardAnswer.Draft clamped = new CardAnswer.Draft(card1, "hi", 99);
        assertEquals(2, clamped.selection);
        assertEquals(2, new CardAnswer.Draft(card1, "hi", -1).selection);
        assertEquals("", new CardAnswer.Draft(card1, null, 5).text);

        String chat = TestFiles.read("src/main/java/app/maya/ChatActivity.java");
        assertTrue("ChatActivity saves and restores card Change / Type my own answer draft for the same card",
                chat.contains("out.putString(\"card_input_id\",")
                        && chat.contains("out.putString(\"card_input\",")
                        && chat.contains("out.putInt(\"card_input_at\",")
                        && chat.contains("savedCardDraft.matches(cardId)"));
    }

    @Test
    public void closedGateRejectsLateAnswerAndBubbleAndServiceEnforceIt() throws Exception {
        CardAnswer.Gate timedOut = new CardAnswer.Gate();
        assertTrue(timedOut.isOpen());
        assertTrue(timedOut.tryClose());
        assertFalse(timedOut.isOpen());
        assertFalse("late tap after close must be ignored", timedOut.tryAnswer());
        assertFalse(timedOut.tryClose());

        CardAnswer.Gate answeredFirst = new CardAnswer.Gate();
        assertTrue(answeredFirst.tryAnswer());
        assertFalse(answeredFirst.isOpen());
        assertFalse("close after timely answer does not win", answeredFirst.tryClose());
        assertFalse("second answer is ignored", answeredFirst.tryAnswer());

        String bubble = TestFiles.read("src/main/java/app/maya/Bubble.java");
        assertTrue("Bubble checks ConfirmCallback.isOpen() in answerable",
                bubble.contains("!shownCard.cb.isOpen()"));

        String svc = TestFiles.read("src/main/java/app/maya/MayaService.java");
        assertTrue("MayaService askWithFallback honors answer settled before gate close",
                svc.contains("if (!over.get() || !UNANSWERED.equals(a.text)) {"));

        String sessions = TestFiles.read("src/main/java/app/maya/Sessions.java");
        assertTrue("Sessions.spokenAsk is volatile", sessions.contains("volatile boolean spokenAsk;"));
    }

    @Test
    public void noTapRacingCountdownNeverReportsAutoApproved() throws Exception {
        for (int iter = 0; iter < 50; iter++) {
            final CardAnswer.Gate gate = new CardAnswer.Gate();
            final java.util.concurrent.atomic.AtomicBoolean auto = new java.util.concurrent.atomic.AtomicBoolean();
            final java.util.concurrent.atomic.AtomicReference<Boolean> answer = new java.util.concurrent.atomic.AtomicReference<>();
            final java.util.concurrent.atomic.AtomicReference<String> change = new java.util.concurrent.atomic.AtomicReference<>();
            final java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
            final Bubble.ConfirmCallback cb = MayaService.cardCallback(gate, auto, answer, change, done);

            final java.util.concurrent.CountDownLatch ready = new java.util.concurrent.CountDownLatch(2);
            final java.util.concurrent.CountDownLatch start = new java.util.concurrent.CountDownLatch(1);
            Thread tapNo = new Thread(() -> {
                ready.countDown();
                try { start.await(); } catch (InterruptedException ignored) {}
                cb.onAnswer(new CardAnswer.Answer(false, null, CardAnswer.Origin.TAP));
            });
            Thread autoTimer = new Thread(() -> {
                ready.countDown();
                try { start.await(); } catch (InterruptedException ignored) {}
                cb.onAutoApproved();
            });
            tapNo.start();
            autoTimer.start();
            ready.await();
            start.countDown();
            tapNo.join();
            autoTimer.join();

            assertTrue("one outcome won the gate", done.getCount() == 0);
            if (Boolean.FALSE.equals(answer.get())) {
                assertFalse("No winning the race must never report auto-approved", auto.get());
            } else {
                assertTrue("countdown winning the race approves", Boolean.TRUE.equals(answer.get()) && auto.get());
            }
        }
    }
}
