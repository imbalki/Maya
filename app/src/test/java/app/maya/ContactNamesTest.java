package app.maya;

import org.junit.After;
import org.junit.Test;
import org.w3c.dom.Document;
import org.w3c.dom.NodeList;

import java.io.File;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.xml.parsers.DocumentBuilderFactory;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Bug B and S2 decisions: full names from the screen, then the phone book, permission only when needed.
 */
public class ContactNamesTest {

    @After
    public void resetTaskAsk() {
        ContactNames.clearAskedForTests();
        McpServer.CALLER_RUN.remove();
    }

    private static ContactNames.Person p(String name, String... nums) {
        return new ContactNames.Person(name, Arrays.asList(nums));
    }

    private static ContactNames.Book book(ContactNames.Person... people) {
        return ContactNames.listBook(Arrays.asList(people));
    }

    @Test
    public void s0ExactNameStaysNullWithoutContextAndForACutName() {
        assertNull(ContactNames.exactName(null, "shortened"));
        assertNull(ContactNames.exactName(null, "Anna Example"));
        assertNull(ContactNames.exactName(null, "Anna\u2026"));
    }

    @Test
    public void clearWholeNameDoesNotReadContactsAndOffersAlways() {
        ContactNames.Book boom = () -> {
            throw new AssertionError("contacts must not be read for a clear name");
        };
        ContactNames.Verdict v = ContactNames.decide("Anna Example", boom, ContactNames.Access.NOT_ASKED, false);
        assertEquals(ContactNames.Kind.NAMED, v.kind);
        assertEquals("Anna Example", v.display);
        assertTrue(v.offerAlways);
        assertTrue(v.alwaysCounts);
        assertFalse(v.askContacts);
        assertFalse(v.fromPhoneBook);
        assertEquals(Arrays.asList("This time", "Always", "Never"), SendRules.options(!v.offerAlways));
    }

    @Test
    public void namesakesDropAlwaysAndASavedAlwaysDoesNotCount() {
        ContactNames.Book b = book(
                p("Anna Example", "5550101234"),
                p("Anna Example", "5550105678"));
        ContactNames.Verdict v = ContactNames.decide("Anna Example", b, ContactNames.Access.GRANTED, false);
        assertEquals(ContactNames.Kind.NAMED, v.kind);
        assertFalse(v.offerAlways);
        assertFalse(v.alwaysCounts);
        assertEquals(ApprovalRules.Step.ASK,
                ApprovalRules.decide(ApprovalRules.Kind.SEND, SendRules.Choice.ALWAYS, v.alwaysCounts));
        assertEquals(ApprovalRules.Step.REFUSE,
                ApprovalRules.decide(ApprovalRules.Kind.SEND, SendRules.Choice.NEVER, v.alwaysCounts));
        assertEquals(Arrays.asList("This time", "Don't"), SendRules.options(!v.offerAlways));
    }

    @Test
    public void uniqueNumberMatchIsANamedCardWithAlways() {
        ContactNames.Book b = book(p("Anna Example", "+915550101234", "5550101234"));
        ContactNames.Verdict v = ContactNames.decide("+91 555 010 1234", b, ContactNames.Access.GRANTED, false);
        assertEquals(ContactNames.Kind.NAMED, v.kind);
        assertEquals("Anna Example", v.display);
        assertTrue(v.offerAlways);
        assertTrue(v.alwaysCounts);
        assertFalse(v.askContacts);
        assertTrue(v.fromPhoneBook);
        ContactNames.NumberNorm in = (raw, region) -> {
            String plus = ContactNames.plusE164(raw);
            if (plus != null) return plus;
            if (raw == null) return null;
            String d = raw.replaceAll("[^0-9]", "");
            if (d.startsWith("0") && d.length() >= 11) d = d.substring(1);
            return d.length() == 10 ? "+91" + d : null;
        };
        ContactNames.Verdict local = ContactNames.decide("0555 010 1234", b, ContactNames.Access.GRANTED, false,
                in, "IN");
        assertEquals("Anna Example", local.display);
        ContactNames.Verdict spaced = ContactNames.decide("555-010-1234", b, ContactNames.Access.GRANTED, false,
                in, "IN");
        assertEquals("Anna Example", spaced.display);
        ContactNames.Verdict noCountry = ContactNames.decide("555-010-1234", b, ContactNames.Access.GRANTED, false);
        assertEquals(ContactNames.Kind.UNKNOWN, noCountry.kind);
    }

    @Test
    public void numberWithTwoContactsOrNoneStaysUnknown() {
        ContactNames.Book two = book(
                p("Anna Example", "+915550101234"),
                p("Ravi Kumar", "+915550101234"));
        ContactNames.Verdict v = ContactNames.decide("+91 555 010 1234", two, ContactNames.Access.GRANTED, false);
        assertEquals(ContactNames.Kind.UNKNOWN, v.kind);
        assertFalse(v.offerAlways);
        ContactNames.Verdict none = ContactNames.decide("+91 555 010 9999", book(p("Anna Example", "+915550101234")),
                ContactNames.Access.GRANTED, false);
        assertEquals(ContactNames.Kind.UNKNOWN, none.kind);
    }

    @Test
    public void plus44AndPlus91WithTheSameTenDigitsDoNotMatch() {
        ContactNames.Book b = book(p("Anna Example", "+445550101234"));
        ContactNames.Verdict v = ContactNames.decide("+91 555 010 1234", b, ContactNames.Access.GRANTED, false);
        assertEquals(ContactNames.Kind.UNKNOWN, v.kind);
        ContactNames.Book india = book(p("Ravi Kumar", "+915550101234"));
        ContactNames.Verdict same = ContactNames.decide("+91 5550101234", india, ContactNames.Access.GRANTED, false);
        assertEquals("Ravi Kumar", same.display);
        assertEquals(ContactNames.Kind.NAMED, same.kind);
    }

    @Test
    public void twoAnnasWithAReadCutShortOfferNoAlwaysAndDoNotResolve() {
        ContactNames.Book partial = ContactNames.incompleteBook(Collections.singletonList(
                p("Anna Example", "+915550101234")));
        ContactNames.Verdict named = ContactNames.decide("Anna Example", partial, ContactNames.Access.GRANTED, false);
        assertEquals(ContactNames.Kind.NAMED, named.kind);
        assertFalse(named.offerAlways);
        assertFalse(named.alwaysCounts);
        ContactNames.Verdict number = ContactNames.decide("+91 555 010 1234", partial,
                ContactNames.Access.GRANTED, false);
        assertEquals(ContactNames.Kind.UNKNOWN, number.kind);
        assertFalse(number.offerAlways);
        ContactNames.Verdict cut = ContactNames.decide("Anna\u2026", partial, ContactNames.Access.GRANTED, false);
        assertEquals(ContactNames.Kind.UNKNOWN, cut.kind);
        assertEquals(Arrays.asList("This time", "Don't"), SendRules.options(true));
        ContactNames.Verdict clearNoPermission = ContactNames.decide("Anna Example", partial,
                ContactNames.Access.NOT_ASKED, false);
        assertTrue(clearNoPermission.offerAlways);
        assertTrue(clearNoPermission.alwaysCounts);
        ContactNames.Verdict completed = ContactNames.decide(
                new SendRules.TitlePick("Anna Exa\u2026", "Anna Example"), partial,
                ContactNames.Access.GRANTED, false);
        assertEquals(ContactNames.Kind.SUGGESTION, completed.kind);
        assertFalse(completed.offerAlways);
    }

    @Test
    public void cutNameUniquePrefixIsASuggestionNeverAlways() {
        ContactNames.Book b = book(p("Anna Example", "5550101234"), p("Ravi Kumar", "5550105678"));
        ContactNames.Verdict v = ContactNames.decide("Anna\u2026", b, ContactNames.Access.GRANTED, false);
        assertEquals(ContactNames.Kind.SUGGESTION, v.kind);
        assertEquals("Anna Example", v.display);
        assertFalse(v.offerAlways);
        assertFalse(v.alwaysCounts);
        assertEquals(Arrays.asList("This time", "Don't"), SendRules.options(true));
        assertEquals(ApprovalRules.Step.ASK,
                ApprovalRules.decide(ApprovalRules.Kind.SEND, SendRules.Choice.ALWAYS, v.alwaysCounts));
        assertEquals(ApprovalRules.Step.REFUSE,
                ApprovalRules.decide(ApprovalRules.Kind.SEND, SendRules.Choice.NEVER, v.alwaysCounts));
        ContactNames.Verdict dots = ContactNames.decide("Anna...", b, ContactNames.Access.GRANTED, false);
        assertEquals(ContactNames.Kind.SUGGESTION, dots.kind);
        assertEquals("Anna Example", dots.display);
    }

    @Test
    public void cutNameWithNoneOrSeveralMatchesStaysUnknown() {
        ContactNames.Book none = book(p("Ravi Kumar", "5550101234"));
        assertEquals(ContactNames.Kind.UNKNOWN,
                ContactNames.decide("Anna\u2026", none, ContactNames.Access.GRANTED, false).kind);
        ContactNames.Book several = book(p("Anna Example", "5550101234"), p("Anna Other", "5550105678"));
        ContactNames.Verdict v = ContactNames.decide("Anna\u2026", several, ContactNames.Access.GRANTED, false);
        assertEquals(ContactNames.Kind.UNKNOWN, v.kind);
        assertFalse(v.offerAlways);
    }

    @Test
    public void partialNameIsNeverThePerson() {
        ContactNames.Book b = book(p("Anna Example", "5550101234"));
        ContactNames.Verdict cut = ContactNames.decide("Anna\u2026", b, ContactNames.Access.GRANTED, false);
        assertEquals(ContactNames.Kind.SUGGESTION, cut.kind);
        assertFalse("Anna".equals(cut.display));
        assertEquals("Anna Example", cut.display);
        assertNull(ContactNames.exactName(null, "Anna\u2026"));
        assertTrue(SendRules.vague("Anna\u2026"));
        ContactNames.Verdict tooShort = ContactNames.decide("A\u2026", book(p("Anna Example", "5550101234")),
                ContactNames.Access.GRANTED, false);
        assertEquals(ContactNames.Kind.UNKNOWN, tooShort.kind);
        ContactNames.Verdict namesakeCut = ContactNames.decide("Anna\u2026",
                book(p("Anna", "5550101234"), p("Anna Example", "5550105678")),
                ContactNames.Access.GRANTED, false);
        assertEquals(ContactNames.Kind.UNKNOWN, namesakeCut.kind);
    }

    @Test
    public void groupsBroadcastAndSeveralStayWithoutAlwaysAndDoNotAskContacts() {
        for (String t : Arrays.asList("Family group", "Broadcast list", "Team", "Asha, Ravi", "everyone")) {
            ContactNames.Verdict v = ContactNames.decide(t, book(p("Family group chat", "5550101234")),
                    ContactNames.Access.NOT_ASKED, false);
            assertEquals(t, ContactNames.Kind.UNKNOWN, v.kind);
            assertFalse(t, v.offerAlways);
            assertFalse(t, v.askContacts);
        }
        ContactNames.Verdict empty = ContactNames.decide((String) null, book(p("Anna Example", "5550101234")),
                ContactNames.Access.NOT_ASKED, false);
        assertEquals(ContactNames.Kind.UNKNOWN, empty.kind);
        assertFalse(empty.askContacts);
        assertFalse(empty.offerAlways);
    }

    @Test
    public void permissionAskedOnlyForANumberOrCutName() {
        ContactNames.Book b = book(p("Anna Example", "5550101234"));
        assertFalse(ContactNames.decide("Anna Example", b, ContactNames.Access.NOT_ASKED, false).askContacts);
        assertTrue(ContactNames.decide("555 010 1234", b, ContactNames.Access.NOT_ASKED, false).askContacts);
        assertTrue(ContactNames.decide("Anna\u2026", b, ContactNames.Access.NOT_ASKED, false).askContacts);
        assertTrue(ContactNames.decide("555 010 1234", b, ContactNames.Access.DENIED, false).askContacts);
        assertFalse(ContactNames.decide("555 010 1234", b, ContactNames.Access.GRANTED, false).askContacts);
        assertFalse(ContactNames.decide("555 010 1234", b, ContactNames.Access.NOT_ASKED, true).askContacts);
        assertFalse(ContactNames.decide("Anna\u2026", b, ContactNames.Access.DENIED, true).askContacts);
    }

    @Test
    public void askedThisTaskDoesNotAskAgain() {
        McpServer.CALLER_RUN.set("run-s2");
        assertFalse(ContactNames.askedThisTask());
        ContactNames.markAskedThisTask();
        assertTrue(ContactNames.askedThisTask());
        assertFalse(ContactNames.decide("555 010 1234", book(), ContactNames.Access.NOT_ASKED, true).askContacts);
    }

    @Test
    public void twoRequestsOnTwoThreadsShareAskedWhenSameRun() throws Exception {
        final CountDownLatch marked = new CountDownLatch(1);
        final AtomicBoolean otherSaw = new AtomicBoolean(false);
        Thread t1 = new Thread(() -> {
            McpServer.CALLER_RUN.set("run-shared");
            ContactNames.markAskedThisTask();
            marked.countDown();
        });
        Thread t2 = new Thread(() -> {
            try {
                if (!marked.await(2, TimeUnit.SECONDS)) return;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
            McpServer.CALLER_RUN.set("run-shared");
            otherSaw.set(ContactNames.askedThisTask());
        });
        t1.start();
        t2.start();
        t1.join(3000);
        t2.join(3000);
        assertTrue(otherSaw.get());
    }

    @Test
    public void twoRequestsOnTwoThreadsKeepAskedSeparateWhenRunsDiffer() throws Exception {
        final CountDownLatch marked = new CountDownLatch(1);
        final AtomicBoolean otherSaw = new AtomicBoolean(true);
        Thread t1 = new Thread(() -> {
            McpServer.CALLER_RUN.set("run-a");
            ContactNames.markAskedThisTask();
            marked.countDown();
        });
        Thread t2 = new Thread(() -> {
            try {
                if (!marked.await(2, TimeUnit.SECONDS)) return;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
            McpServer.CALLER_RUN.set("run-b");
            otherSaw.set(ContactNames.askedThisTask());
        });
        t1.start();
        t2.start();
        t1.join(3000);
        t2.join(3000);
        assertFalse(otherSaw.get());
    }

    @Test
    public void askedKeyedByCallerRunElseChatElseTenMinutes() {
        ContactNames.setAskedNowForTests(1_000L);
        McpServer.CALLER_RUN.set("run-a");
        McpServer.CALLER_CHAT.set("chat-1");
        ContactNames.markAskedThisTask();
        assertTrue(ContactNames.askedThisTask());
        McpServer.CALLER_RUN.set("run-b");
        assertFalse(ContactNames.askedThisTask());
        McpServer.CALLER_RUN.remove();
        assertFalse(ContactNames.askedThisTask());
        ContactNames.markAskedThisTask();
        assertTrue(ContactNames.askedThisTask());
        McpServer.CALLER_CHAT.set("chat-2");
        assertFalse(ContactNames.askedThisTask());
        McpServer.CALLER_CHAT.remove();
        assertFalse(ContactNames.askedThisTask());
        ContactNames.markAskedThisTask();
        assertTrue(ContactNames.askedThisTask());
        ContactNames.setAskedNowForTests(1_000L + 10 * 60 * 1000L);
        assertFalse(ContactNames.askedThisTask());
    }

    @Test
    public void contactsDialogFlagClearsOnEndTimeoutAndDestroy() throws Exception {
        assertFalse(ContactNames.contactsDialogOpen());
        assertEquals(ContactNames.ContactsDialogState.CLOSED, ContactNames.contactsDialogState());
        ContactNames.contactsDialogOpen(true);
        assertTrue(ContactNames.contactsDialogOpen());
        assertEquals(ContactNames.ContactsDialogState.WAITING, ContactNames.contactsDialogState());
        ContactNames.contactsDialogOpen(false);
        assertFalse(ContactNames.contactsDialogOpen());
        assertEquals(ContactNames.ContactsDialogState.CLOSED, ContactNames.contactsDialogState());

        // Timeout leaves the guard in TIMED_OUT_OPEN: permission/installer refused, unknown/other allowed.
        java.util.concurrent.CompletableFuture<Object> never = new java.util.concurrent.CompletableFuture<>();
        Object timedOut = ContactNames.runContactsWait(() -> { }, never, 30, TimeUnit.MILLISECONDS);
        assertNull(timedOut);
        assertEquals(ContactNames.ContactsDialogState.TIMED_OUT_OPEN, ContactNames.contactsDialogState());
        assertTrue(ContactNames.contactsDialogOpen());
        assertEquals(ContactCard.PERMISSION_TOUCH,
                ContactCard.refusePermissionTouch(ContactNames.contactsDialogState(),
                        "com.google.android.permissioncontroller"));
        assertNull(ContactCard.refusePermissionTouch(ContactNames.contactsDialogState(), null));
        assertNull(ContactCard.refusePermissionTouch(ContactNames.contactsDialogState(), "com.whatsapp"));

        // Late onCreate while timed out must not revert TIMED_OUT_OPEN back to WAITING.
        ContactNames.contactsDialogCreated();
        assertEquals(ContactNames.ContactsDialogState.TIMED_OUT_OPEN, ContactNames.contactsDialogState());

        // When Android's dialog finally ends, state returns to CLOSED.
        ContactNames.contactsDialogEnded();
        assertEquals(ContactNames.ContactsDialogState.CLOSED, ContactNames.contactsDialogState());
        assertFalse(ContactNames.contactsDialogOpen());

        // If the activity ended before timeout fires, timeout does not reopen it.
        ContactNames.contactsDialogStarted();
        ContactNames.contactsDialogEnded();
        ContactNames.contactsDialogTimedOut();
        assertEquals(ContactNames.ContactsDialogState.CLOSED, ContactNames.contactsDialogState());

        // If startActivity itself fails, state returns to CLOSED immediately.
        boolean threw = false;
        try {
            ContactNames.runContactsWait(() -> {
                throw new IllegalStateException("no activity");
            }, new java.util.concurrent.CompletableFuture<>(), 30, TimeUnit.MILLISECONDS);
        } catch (IllegalStateException expected) {
            threw = true;
        }
        assertTrue(threw);
        assertEquals(ContactNames.ContactsDialogState.CLOSED, ContactNames.contactsDialogState());

        // Normal completion after finish()/onDestroy() calls ended() returns the result in CLOSED state.
        java.util.concurrent.CompletableFuture<Object> ok = new java.util.concurrent.CompletableFuture<>();
        Object result = ContactNames.runContactsWait(() -> {
            ContactNames.contactsDialogEnded();
            ok.complete(Boolean.TRUE);
        }, ok, 100, TimeUnit.MILLISECONDS);
        assertEquals(Boolean.TRUE, result);
        assertEquals(ContactNames.ContactsDialogState.CLOSED, ContactNames.contactsDialogState());

        ContactNames.contactsDialogOpen(true);
        ContactNames.clearAskedForTests();
        assertFalse(ContactNames.contactsDialogOpen());
        assertEquals(ContactNames.ContactsDialogState.CLOSED, ContactNames.contactsDialogState());
    }

    @Test
    public void dismissedContactsDialogReturnsAtOnce() {
        assertTrue(ContactNames.contactsDialogDismissedOnResume(true, true, false));
        assertFalse(ContactNames.contactsDialogDismissedOnResume(true, false, false));
        assertFalse(ContactNames.contactsDialogDismissedOnResume(true, true, true));
        assertFalse(ContactNames.contactsDialogDismissedOnResume(false, true, false));
    }

    @Test
    public void tapOnlyOpensContactsPermission() {
        assertTrue(ContactNames.tapOpensPermission(CardAnswer.Origin.TAP));
        for (CardAnswer.Origin o : CardAnswer.Origin.values()) {
            if (o == CardAnswer.Origin.TAP) continue;
            assertFalse(o.name(), ContactNames.tapOpensPermission(o));
        }
        assertFalse(ContactNames.tapOpensPermission(null));
    }

    @Test
    public void failingOrSlowContactsStoreLeavesTheCardAsToday() {
        ContactNames.Book fail = () -> {
            throw new IllegalStateException("store failed");
        };
        ContactNames.Verdict v = ContactNames.decide("Anna\u2026", fail, ContactNames.Access.GRANTED, false);
        assertEquals(ContactNames.Kind.UNKNOWN, v.kind);
        assertFalse(v.offerAlways);
        assertFalse(v.askContacts);

        AtomicBoolean started = new AtomicBoolean();
        CountDownLatch entered = new CountDownLatch(1);
        ContactNames.Book slow = () -> {
            started.set(true);
            entered.countDown();
            try {
                Thread.sleep(5_000L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return Collections.emptyList();
            }
            return Collections.singletonList(p("Anna Example", "5550101234"));
        };
        long t0 = System.nanoTime();
        ContactNames.Verdict timed = ContactNames.decide("Anna\u2026", slow, ContactNames.Access.GRANTED, false);
        long ms = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0);
        assertTrue(started.get() || entered.getCount() == 0);
        assertTrue("lookup must not wait out the sleep: " + ms, ms < 3_000L);
        assertEquals(ContactNames.Kind.UNKNOWN, timed.kind);
        assertTrue(ContactNames.load(null, 50L).isEmpty());
    }

    @Test
    public void emojiRtlAndCombiningMarksOnNames() {
        ContactNames.Book b = book(
                p("Anna Example \uD83D\uDE0A", "5550101234"),
                p("منى أحمد", "5550105678"),
                p("Caf\u00e9 Example", "5550109999"));
        ContactNames.Verdict emoji = ContactNames.decide("Anna Example \uD83D\uDE0A", b,
                ContactNames.Access.GRANTED, false);
        assertEquals(ContactNames.Kind.NAMED, emoji.kind);
        assertTrue(emoji.offerAlways);
        ContactNames.Verdict cutEmoji = ContactNames.decide("Anna\u2026", book(p("Anna Example \uD83D\uDE0A", "5550101234")),
                ContactNames.Access.GRANTED, false);
        assertEquals(ContactNames.Kind.SUGGESTION, cutEmoji.kind);
        assertEquals("Anna Example \uD83D\uDE0A", cutEmoji.display);
        ContactNames.Verdict rtl = ContactNames.decide("منى\u2026", book(p("منى أحمد", "5550105678")),
                ContactNames.Access.GRANTED, false);
        assertEquals(ContactNames.Kind.SUGGESTION, rtl.kind);
        assertEquals("منى أحمد", rtl.display);
        ContactNames.Verdict mark = ContactNames.decide("Cafe\u0301\u2026", book(p("Caf\u00e9 Example", "5550109999")),
                ContactNames.Access.GRANTED, false);
        assertEquals(ContactNames.Kind.SUGGESTION, mark.kind);
        assertEquals("Caf\u00e9 Example", mark.display);
    }

    @Test
    public void screenTitleKeepsVisibleTextAndDropsTheRow() {
        List<SendRules.TitleBit> bits = Arrays.asList(
                new SendRules.TitleBit("com.whatsapp:id/conversation_contact_name", "Anna Exa\u2026",
                        "Anna Example", "Anna Example online"));
        SendRules.TitlePick pick = SendRules.titlePick(bits);
        assertEquals("Anna Exa\u2026", pick.shown);
        assertEquals("Anna Example", pick.completed);
        assertEquals("Anna Exa\u2026", SendRules.titleFromBits(bits));
        assertEquals("Anna Exa\u2026", SendRules.titleContact(Collections.singletonList(
                new String[]{"com.whatsapp:id/conversation_contact_name", "Anna Exa\u2026", "Anna Example"})));
        assertTrue(SendRules.cutShort("Anna Exa\u2026"));
        assertEquals("Anna Exa", SendRules.visiblePrefix("Anna Exa\u2026"));
        ScreenWalk.Tree title = ScreenWalk.Tree.title("Anna Exa\u2026", "Anna Example",
                "com.whatsapp:id/conversation_contact_name", 40, 20, 700, 80);
        ScreenWalk.Tree root = ScreenWalk.Tree.win(0, 0, 1080, 1920, title);
        List<SendRules.TitleBit> walked = new java.util.ArrayList<>();
        ScreenWalk.collectTitleBits(root, walked, 0);
        assertEquals("Anna Exa\u2026", SendRules.titleFromBits(walked));
        assertEquals("Anna Example", SendRules.titlePick(walked).completed);
        List<SendRules.TitleBit> fromRow = Arrays.asList(
                new SendRules.TitleBit("com.whatsapp:id/conversation_contact_name", "Anna Exa\u2026",
                        "", "Anna Example online"));
        assertEquals("Anna Exa\u2026", SendRules.titleFromBits(fromRow));
        assertNull(SendRules.titlePick(fromRow).completed);
        boolean foundUncut = false;
        for (SendRules.TitleBit bit : walked) {
            if (bit.desc != null && bit.desc.contains("Anna Example") && !SendRules.cutShort(bit.desc)) {
                foundUncut = true;
            }
        }
        assertTrue(foundUncut);
    }

    @Test
    public void videoCallDescriptionDoesNotReplaceAnna() {
        List<SendRules.TitleBit> bits = Collections.singletonList(
                new SendRules.TitleBit("com.whatsapp:id/conversation_contact_name", "Anna",
                        "Video call Anna", null));
        SendRules.TitlePick pick = SendRules.titlePick(bits);
        assertEquals("Anna", pick.shown);
        assertNull(pick.completed);
        ContactNames.Verdict v = ContactNames.decide(pick, book(p("Anna Example", "5550101234")),
                ContactNames.Access.GRANTED, false);
        assertEquals(ContactNames.Kind.NAMED, v.kind);
        assertEquals("Anna", v.display);
        assertTrue(v.offerAlways);
    }

    @Test
    public void cutTitlePlusBusinessAccountRowStaysCut() {
        List<SendRules.TitleBit> bits = Collections.singletonList(
                new SendRules.TitleBit("com.whatsapp:id/conversation_contact_name", "Anna\u2026",
                        "Anna\u2026 Business account", "Anna\u2026 Business account"));
        SendRules.TitlePick pick = SendRules.titlePick(bits);
        assertEquals("Anna\u2026", pick.shown);
        assertNull(pick.completed);
        ContactNames.Verdict v = ContactNames.decide(pick, book(p("Anna Example", "5550101234")),
                ContactNames.Access.GRANTED, false);
        assertEquals(ContactNames.Kind.SUGGESTION, v.kind);
        assertEquals("Anna Example", v.display);
        assertFalse(v.offerAlways);
    }

    @Test
    public void completedDescriptionIsAlwaysASuggestion() {
        SendRules.TitlePick pick = new SendRules.TitlePick("Anna Exa\u2026", "Anna Example");
        ContactNames.Verdict suggest = ContactNames.decide(pick, book(p("Ravi Kumar", "5550105678")),
                ContactNames.Access.GRANTED, false);
        assertEquals(ContactNames.Kind.SUGGESTION, suggest.kind);
        assertEquals("Anna Example", suggest.display);
        assertFalse(suggest.offerAlways);
        assertFalse(suggest.alwaysCounts);
        assertEquals(Arrays.asList("This time", "Don't"), SendRules.options(!suggest.offerAlways));
        ContactNames.Verdict oneMatch = ContactNames.decide(pick, book(p("Anna Example", "5550101234")),
                ContactNames.Access.GRANTED, false);
        assertEquals(ContactNames.Kind.SUGGESTION, oneMatch.kind);
        assertEquals("Anna Example", oneMatch.display);
        assertFalse(oneMatch.offerAlways);
        assertFalse(oneMatch.alwaysCounts);
        assertEquals(Arrays.asList("This time", "Don't"), SendRules.options(!oneMatch.offerAlways));
    }

    @Test
    public void annaOnlineStaysTheWholeTitle() {
        assertEquals("Anna Online", SendRules.cleanName("Anna Online"));
        assertEquals("Anna Online", SendRules.titleFromBits(Collections.singletonList(
                new SendRules.TitleBit("com.whatsapp:id/conversation_contact_name", "Anna Online",
                        null, null))));
        SendRules.Store s = new SendRules.Store(new java.io.File(
                System.getProperty("java.io.tmpdir"), "s2-anna-online-" + System.nanoTime() + ".tsv"));
        assertTrue(s.put(SendRules.Channel.WHATSAPP, "Anna", SendRules.Choice.ALWAYS));
        assertNull(s.get(SendRules.Channel.WHATSAPP, "Anna Online"));
        ContactNames.Verdict v = ContactNames.decide("Anna Online", book(p("Anna", "5550101234")),
                ContactNames.Access.NOT_ASKED, false);
        assertEquals("Anna Online", v.display);
        assertEquals(ContactNames.Kind.NAMED, v.kind);
    }

    @Test
    public void safetyStringsCarryLooksLikeAndAllowContacts() throws Exception {
        File file = new File("app/src/main/res/values/strings_maya.xml");
        if (!file.isFile()) file = new File("src/main/res/values/strings_maya.xml");
        DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
        f.setNamespaceAware(true);
        f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        Document doc = f.newDocumentBuilder().parse(file);
        NodeList nodes = doc.getElementsByTagName("string");
        java.util.Map<String, String> map = new java.util.HashMap<>();
        for (int i = 0; i < nodes.getLength(); i++) {
            org.w3c.dom.Element e = (org.w3c.dom.Element) nodes.item(i);
            map.put(e.getAttribute("name"), e.getTextContent());
        }
        assertEquals("Looks like %1$s", map.get("maya_contact_looks_like"));
        assertEquals("Allow contacts", map.get("maya_contact_allow"));
        assertTrue(map.get("maya_contact_allow_line").contains("Allow contacts"));
        assertTrue(map.get("maya_contact_allow_tap").toLowerCase().contains("tap"));
        assertFalse(map.get("maya_contact_allow_tap").toLowerCase().contains("maya will press"));
    }
}
