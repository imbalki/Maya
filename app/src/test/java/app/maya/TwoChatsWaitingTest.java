package app.maya;

import org.junit.Test;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * Pure-JVM tests for Fault 1 (two chats waiting): swapping a queued card forward when opening its chat or tapping
 * Activity's Answer, preserving Change drafts and paused countdowns, never double-speaking or stealing the shown card,
 * and keeping card-id / tap-guard / outside-session / label invariants intact.
 */
public class TwoChatsWaitingTest {

    private static final class StubCard {
        final String id, chat, text;
        final List<String> options;
        final CardQueue.SavedState saved = new CardQueue.SavedState();
        final AtomicInteger answered = new AtomicInteger();
        long shownAt;

        StubCard(String id, String chat, String text, String... opts) {
            this.id = id;
            this.chat = chat;
            this.text = text;
            this.options = opts.length == 0 ? null : Arrays.asList(opts);
        }
    }

    @Test
    public void openingSecondChatSwapsItsCardForwardAndPreservesFirstWithNothingLost() {
        StubCard card1 = new StubCard(CardAnswer.newCardId(), "chat-1", "Red or blue?", "Red", "Blue");
        StubCard card2 = new StubCard(CardAnswer.newCardId(), "chat-2", "Tea or coffee?", "Tea", "Coffee");
        ArrayDeque<StubCard> queued = new ArrayDeque<>();
        queued.add(card2);

        // Card 1 was already announced once, has Change draft words typed, and a running 30 s countdown paused at 18 s.
        assertTrue(CardQueue.shouldAnnounce(card1.saved));
        card1.saved.saveChange("Green please", 5);
        Bubble.Countdown cd = new Bubble.Countdown();
        cd.start(30, 1_000L, false);
        cd.sync(true, false, 1_000L);
        assertEquals(18_000L, cd.remainingMs(13_000L));
        card1.saved.saveCountdown(cd, 13_000L);
        cd.stop();

        // User opens chat-2 -> card-2 becomes active, card-1 goes back to the front of queued.
        CardQueue.Swap<StubCard> swap = CardQueue.swapTo(card1, queued, c -> "chat-2".equals(c.chat), true);
        assertEquals(CardQueue.Swap.Kind.SWAPPED, swap.kind);
        assertSame(card1, swap.previous);
        assertSame(card2, swap.current);
        assertEquals(1, queued.size());
        assertSame(card1, queued.peekFirst());
        assertEquals("count stays 2 for '1 of 2' label", 2, 1 + queued.size());
        assertEquals("swap never answers card-1", 0, card1.answered.get());
        assertEquals("swap never answers card-2", 0, card2.answered.get());

        // Card 2 is announced at most once; card 1 is NOT announced a second time when swapped back.
        assertTrue("card-2 announced first time", CardQueue.shouldAnnounce(card2.saved));
        assertFalse("card-2 never announced twice", CardQueue.shouldAnnounce(card2.saved));

        // Double-tap guard and card-id check stay enforced after swap.
        card2.shownAt = 13_000L;
        assertFalse("old card-1 id cannot answer shown card-2",
                CardAnswer.accepts(card2.id, card1.id, CardAnswer.Origin.TAP, card2.shownAt, 15_000L));
        assertFalse("tap within 350 ms of swap is blocked by double-tap guard",
                CardAnswer.accepts(card2.id, card2.id, CardAnswer.Origin.TAP, card2.shownAt, 13_200L));
        assertTrue("tap after guard reaches card-2",
                CardAnswer.accepts(card2.id, card2.id, CardAnswer.Origin.TAP, card2.shownAt, 13_400L));

        // While card-1 sits in queued, its countdown does not run out unseen.
        assertTrue(card1.saved.hasPausedCountdown());
        assertEquals(18_000L, card1.saved.countdownRemainingMs);
        assertEquals(30_000L, card1.saved.countdownLengthMs);

        // Swapping back to chat-1 restores card-1 with its exact id, text, choices, Change draft, and 18 s countdown.
        CardQueue.Swap<StubCard> back = CardQueue.swapTo(card2, queued, c -> "chat-1".equals(c.chat), true);
        assertEquals(CardQueue.Swap.Kind.SWAPPED, back.kind);
        assertSame(card1, back.current);
        assertFalse("card-1 is never read aloud a second time on swap back", CardQueue.shouldAnnounce(card1.saved));
        assertTrue(card1.saved.changeOpen);
        assertEquals("Green please", card1.saved.changeDraft);
        assertEquals(5, card1.saved.changeSelection);
        assertEquals(Arrays.asList("Red", "Blue"), card1.options);

        cd.restore(card1.saved.countdownLengthMs, card1.saved.countdownRemainingMs);
        assertEquals(30_000L, cd.lengthMs());
        assertEquals("still 18 s remaining even long after swap", 18_000L, cd.remainingMs(90_000L));
        assertFalse("paused restored countdown does not expire unseen", cd.expired(90_000L));
        cd.sync(true, false, 90_000L);
        assertTrue(cd.running());
        assertFalse(cd.expired(107_999L));
        assertTrue(cd.expired(108_000L));
    }

    @Test
    public void activityAnswerOnAlreadyShownCardStillSignalsAlreadyShownToSelectItsChat() {
        StubCard card1 = new StubCard(CardAnswer.newCardId(), "chat-1", "Red or blue?", "Red", "Blue");
        StubCard card2 = new StubCard(CardAnswer.newCardId(), "chat-2", "Tea or coffee?", "Tea", "Coffee");
        ArrayDeque<StubCard> queued = new ArrayDeque<>();
        queued.add(card2);

        // Card-1 is already shown (even though the bubble's last open chat was chat-2).
        CardQueue.Swap<StubCard> already = CardQueue.swapTo(card1, queued,
                c -> CardQueue.matchesChatAndText("chat-1", "Red or blue?", c.chat, c.text), true);
        assertEquals(CardQueue.Swap.Kind.ALREADY_SHOWN, already.kind);
        assertSame(card1, already.current);
        assertEquals("queue unchanged", 1, queued.size());
        assertSame(card2, queued.peekFirst());
    }

    @Test
    public void outsideSessionCardsAndPressHoldAreHandledCleanly() {
        StubCard chatCard = new StubCard(CardAnswer.newCardId(), "chat-1", "Red or blue?", "Red", "Blue");
        StubCard outsideA = new StubCard(CardAnswer.newCardId(), null, "Run tool A?");
        StubCard outsideB = new StubCard(CardAnswer.newCardId(), null, "Run tool B?");
        ArrayDeque<StubCard> queued = new ArrayDeque<>();
        queued.add(outsideA);
        queued.add(outsideB);

        // Outside-session cards match by null chat + exact text.
        CardQueue.Swap<StubCard> swapB = CardQueue.swapTo(chatCard, queued,
                c -> CardQueue.matchesChatAndText(null, "Run tool B?", c.chat, c.text), true);
        assertEquals(CardQueue.Swap.Kind.SWAPPED, swapB.kind);
        assertSame(outsideB, swapB.current);
        assertEquals(2, queued.size());

        // Press hold blocks swapping while an approved screen press is finishing.
        CardQueue.Swap<StubCard> held = CardQueue.swapTo(outsideB, queued,
                c -> "chat-1".equals(c.chat), false);
        assertEquals(CardQueue.Swap.Kind.NONE, held.kind);
        assertNull(held.current);
    }

    @Test
    public void stoppedCountdownNeverRestartsAfterSwap() {
        CardQueue.SavedState saved = new CardQueue.SavedState();
        Bubble.Countdown cd = new Bubble.Countdown();
        cd.start(20, 1_000L, false);
        saved.countdownStarted = true;
        cd.stop();
        saved.markCountdownStopped();
        saved.saveCountdown(cd, 5_000L);
        assertFalse("stopped countdown stays stopped across swaps", saved.hasPausedCountdown());
    }

    @Test
    public void bubbleAndChatActivityWireCardSwapAndAlreadyShownChatSelection() throws Exception {
        String bubble = TestFiles.read("src/main/java/app/maya/Bubble.java");
        assertTrue("Bubble swaps queued chat card forward when opening that chat",
                bubble.contains("boolean bringForwardForChat(String chatId)")
                        && bubble.contains("bringForwardForChat(sessions.current.id);"));
        assertTrue("Bubble bringForward selects chat even when card is already shown",
                bubble.contains("if (swap.kind == CardQueue.Swap.Kind.ALREADY_SHOWN)")
                        && bubble.contains("if (cardChat != null && cardChat != sessions.current) sessions.select(cardChat);"));
        assertTrue("Bubble no longer refuses bringForward while countdown or changing is active",
                !bubble.contains("if (pendingConfirm == null || shownCard == null || countdown.active() || changing) return;"));
        assertTrue("Bubble guards against speaking the same card twice",
                bubble.contains("CardQueue.shouldAnnounce(card.saved)")
                        && bubble.contains("CardQueue.shouldAnnounce(next.saved)"));
        assertTrue("Bubble preserves Change draft when hiding/swapping card",
                bubble.contains("saveChangeForHide()") && bubble.contains("restoreSavedChange("));

        String chat = TestFiles.read("src/main/java/app/maya/ChatActivity.java");
        assertTrue("ChatActivity brings this chat's queued card forward on resume and renderApproval",
                chat.contains("bringForwardForChat(ses.id)"));
    }

    @Test
    public void renderApprovalDoesNotStealAnotherChatsActiveBubbleCard() throws Exception {
        String chat = TestFiles.read("src/main/java/app/maya/ChatActivity.java");
        int resumeStart = chat.indexOf("protected void onResume()");
        int resumeEnd = chat.indexOf("protected void onDestroy()");
        assertTrue(resumeStart >= 0 && resumeEnd > resumeStart);
        assertTrue("opening or returning to a chat brings its waiting card forward",
                chat.substring(resumeStart, resumeEnd).contains("bringForwardForChat(ses.id)"));

        int renderStart = chat.indexOf("private void renderApproval()");
        int renderEnd = chat.indexOf("private void hideKeyboardForQuestion()");
        assertTrue(renderStart >= 0 && renderEnd > renderStart);
        assertFalse("redrawing approval card underneath the bubble must not steal another chat's active card",
                chat.substring(renderStart, renderEnd).contains("bringForwardForChat("));
    }
}
