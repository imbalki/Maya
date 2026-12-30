package app.maya;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * Paying, ordering, sending to a person, deleting and security settings offer no Always
 * and no Only-while-using: they ask every time. An older Always must not let one through.
 */
public class ApprovalLimitsTest {

    @Test
    public void sendingCardOffersNoAlways() throws Exception {
        assertFalse("shipped: Always for one contact in one app", DirectRules.ASK_EVERY_MESSAGE);
        String phone = TestFiles.read("src/main/java/app/maya/DirectPhone.java");
        String card = phone.substring(phone.indexOf("public DirectRules.Answer card("),
                phone.indexOf("static boolean asksNewWords"));
        int gate = card.indexOf("ASK_EVERY_MESSAGE");
        int always = card.indexOf("maya_contact_always_this");
        assertTrue("Always on the sending card is behind the switch", gate >= 0 && always > gate);
        assertTrue(card.contains("maya_contact_this_time"));
        assertTrue(card.contains("maya_contact_never"));
        assertFalse("Only while using the app is not a sending choice",
                card.contains("while using") || card.contains("WHILE_USING"));
        assertTrue("spoken always is this time", card.contains("Pick.THIS_TIME") && card.contains("!a.tapped"));
    }

    @Test
    public void sendingDoesNotSkipOnOlderAlwaysAndDoesNotStoreIt() throws Exception {
        assertFalse("shipped: Always for one contact in one app", DirectRules.ASK_EVERY_MESSAGE);
        DirectRules.Target t = new DirectRules.Target("Anna Example", "+15550101234");
        assertFalse("true value: an older Always does not skip",
                DirectRules.skipByAlways(true, null, false, SendRules.Channel.SMS, null, t));
        DirectRules.Answer tap = new DirectRules.Answer(DirectRules.Pick.ALWAYS, null, 0, true);
        assertFalse("true value: Always is not stored", DirectRules.keepAlwaysFromTap(true, tap, t, SendRules.Channel.SMS));
        String rules = TestFiles.read("src/main/java/app/maya/DirectRules.java");
        assertTrue("the switch is one constant", rules.contains("ASK_EVERY_MESSAGE = false"));
        assertTrue("true value still runs in the helpers", rules.contains("skipByAlways(ASK_EVERY_MESSAGE"));
        assertTrue("Never is still remembered", rules.contains("Pick.NEVER"));
    }

    @Test
    public void payingDeletingAndSecurityHaveNoAlwaysOrWhileUsing() throws Exception {
        assertFalse(Guard.ordinary(Guard.Must.PAY, false, null));
        assertFalse(Guard.ordinary(Guard.Must.DELETE, false, null));
        assertFalse(Guard.ordinary(Guard.Must.SEND, false, null));
        assertFalse(Guard.ordinary(null, true, null));
        assertFalse(Guard.ordinary(null, false, "notification access"));
        assertFalse(Guard.ordinary(null, false, "screen lock"));
        String guard = TestFiles.read("src/main/java/app/maya/Guard.java");
        assertFalse("Guard has no Always store for pay, delete or settings", guard.contains("putAlways"));
        assertTrue("one yes is used up", guard.contains("approvedAt = 0"));
        String tools = TestFiles.read("src/main/java/app/maya/Tools.java");
        int from = tools.indexOf("boolean byRule, boolean otherRisk, Guard.Must must, String match, Guard.Choice ord)");
        int to = tools.indexOf("\n    }", from);
        String ga = tools.substring(from, to);
        int ordinary = ga.indexOf("Guard.ordinary");
        int whileUsing = ga.indexOf("card_while_using");
        int always = ga.indexOf("card_always");
        int ask = ga.indexOf("ask(summary");
        assertTrue(ordinary >= 0);
        assertTrue("Only while using is only on the ordinary branch", whileUsing > ordinary);
        assertTrue("Always is only on the ordinary branch", always > ordinary);
        assertTrue("pay/delete/security keep Approve/Deny/Change", ask >= 0);
        String bubble = TestFiles.read("src/main/java/app/maya/Bubble.java");
        String show = bubble.substring(bubble.indexOf("private void showCard("),
                bubble.indexOf("// ------------------------------------------------------------ cards by voice"));
        assertFalse(show.contains("maya_contact_always"));
        assertFalse(show.contains("card_while_using"));
        assertFalse(show.contains("card_always"));
    }

    @Test
    public void payingNeedsATapEveryTime() {
        for (CardAnswer.Origin o : CardAnswer.Origin.values()) {
            assertEquals(o.name(), o == CardAnswer.Origin.TAP,
                    VoiceAnswers.originMayApprove(MayaCards.Action.PAYMENT, o, true));
        }
        Guard.approved("Pay 20 for the ticket");
        assertFalse("a yes beforehand never covers paying", Guard.takeApproval(Guard.Must.PAY, false, null, true));
        Guard.approved("Delete the note Groceries");
        assertFalse("a yes beforehand never covers deleting", Guard.takeApproval(Guard.Must.DELETE, false, null, true));
        Guard.approved("Send hi to Alice");
        assertFalse("a yes beforehand never covers sending", Guard.takeApproval(Guard.Must.SEND, true, "hi", false));
        assertFalse(Guard.takeApproval(true, "hi"));
        String vpn = Guard.securityCard("VPN", null);
        Guard.approved(vpn);
        assertFalse("a settings card is only the press itself", Guard.takeApproval(null, false, vpn, true));
    }

    @Test
    public void aSendYesNeverCoversALaterSendPress() throws Exception {
        Guard.approved("Send hi to Alice");
        assertFalse("Alice then Bob still asks", Guard.takeApproval(Guard.Must.SEND, true, "hi", false));
        Guard.approved("Send hi to Alice");
        assertFalse("the same words still ask", Guard.takeApproval(Guard.Must.SEND, true, "hi", false));
        String tools = TestFiles.read("src/main/java/app/maya/Tools.java");
        String guard = TestFiles.read("src/main/java/app/maya/Guard.java");
        String web = TestFiles.read("src/main/java/app/maya/BrowserTools.java");
        assertFalse(tools.contains("lookSend("));
        assertFalse(tools.contains("walkSend("));
        assertFalse(tools.contains("walkAttach("));
        assertFalse(guard.contains("class SendSeen"));
        assertFalse(guard.contains("skipSendConfirm"));
        assertFalse(guard.contains("sendRecipient"));
        assertFalse(guard.contains("GENERIC_TITLE"));
        assertFalse(web.contains("SendSeen"));
        assertTrue(tools.contains("Guard.takeApproval(must,"));
        assertTrue(web.contains("Guard.takeApproval(must,"));
        assertFalse("browser send does not pass content=null",
                web.contains("takeApproval(must, send, null,"));
        String confirm = tools.substring(tools.indexOf("case \"confirm\""), tools.indexOf("case \"ask\""));
        int sendMark = confirm.indexOf("Guard.Must.SEND");
        int noCard = confirm.indexOf("go on, Maya asks at the Send button");
        int ask = confirm.indexOf("ask(summary");
        assertTrue("confirm for a send shows no card", sendMark >= 0 && noCard > sendMark && ask > noCard);
        int force = tools.indexOf("Guard.forceSendCard");
        int trust = tools.indexOf("if (\"trust\".equals(mode) && must == null && !settingsAsk)");
        assertTrue("unusual Send after confirm still cards in a trusted app", force >= 0 && trust > force);
        assertTrue(tools.contains("screenSnap("));
        assertTrue(tools.contains("sendCard("));
        assertTrue(tools.contains("Maya can't see who this goes to"));
        assertTrue(tools.contains("with an attachment"));
        assertTrue("re-read just before pressing",
                tools.contains("settleAfterApprove(before,") && tools.contains("!before.same(last)"));
        assertTrue(web.contains("browserSnap"));
        assertTrue(web.contains("Maya can't see who this goes to"));
        assertTrue(web.contains("!before.same(browserSnap"));
        assertTrue(tools.contains("Maya can't tell if something is attached"));
        assertTrue(web.contains("Maya can't tell if something is attached"));
        assertTrue("the compose area is walked, not 12 nodes",
                tools.contains("composeAttach") && tools.contains("walkComposeAttach"));
        assertFalse("the empty paperclip is not an attachment", tools.contains("rowHasAttach"));
        assertTrue("the send mark is a map by job",
                guard.contains("ConcurrentHashMap") && guard.contains("pendingSend")
                        && guard.contains("private static String jobId()"));
        assertFalse(guard.contains("pendingSendFor"));
        assertFalse(guard.contains("pendingSendRun"));
        assertFalse(guard.contains("pendingSendPkg"));
        assertTrue(tools.contains("endSendMarkIfCleared"));
        assertFalse(tools.contains("endSendMarkIfEmpty"));
        assertFalse(tools.contains("contactListRow"));
        assertEquals("", Tools.low(null));
        assertEquals("abc", Tools.low("ABC"));
        assertTrue(tools.contains("low(n.getViewIdResourceName())"));
        assertFalse(tools.contains("str(n.getViewIdResourceName()).toLowerCase"));
        assertFalse(tools.contains("str(p.getClassName()).toLowerCase"));
        int safety = tools.indexOf("\"safety_error\"");
        assertTrue("an exception in the send check shows a card", safety >= 0);
        String catchBit = tools.substring(Math.max(0, safety - 280), Math.min(tools.length(), safety + 280));
        assertTrue(catchBit.contains("catch (InterruptedException"));
        assertTrue(catchBit.contains("catch (Exception"));
        assertTrue(catchBit.contains("Guard.Must.SEND"));
        String prompt = TestFiles.read("linux/system-prompt.md");
        assertTrue(prompt.contains("Call confirm before a send"));
        assertTrue(prompt.contains("Call it last, when the receiver, the text and any attachment are in place"));
        assertTrue(prompt.contains("Do not call confirm before a pay, delete or settings press"));
        String mcp = TestFiles.read("src/main/java/app/maya/McpServer.java");
        assertTrue(mcp.contains("call confirm before a send"));
        assertTrue(mcp.contains("when the receiver, the text and any attachment are in place"));
        assertTrue(mcp.contains("do not call confirm before a pay, delete or settings press"));
        String lite = TestFiles.read("linux/lite-prompt.md");
        assertTrue(lite.contains("Call it before a send"));
        assertTrue(lite.contains("Call it last, when the receiver, the text and any attachment are in place"));
        String spec = tools.substring(tools.indexOf("t.put(tool(\"confirm\""),
                tools.indexOf("t.put(tool(\"ask\""));
        assertTrue(spec.contains("Call confirm before a send"));
        assertTrue(spec.contains("Call it last, when the receiver, the text and any attachment are in place"));
    }

    @Test
    public void afterConfirmOnlyANonHarmlessPressGetsASendCard() {
        String wa = "com.whatsapp";
        Guard.forget("t");
        Guard.markSendConfirm(wa);
        assertFalse("Back", Guard.forceSendCard(wa, "Back", "android:id/up", false));
        assertFalse("Up", Guard.forceSendCard(wa, "Up", "up", false));
        assertFalse("Close", Guard.forceSendCard(wa, "Close", "close", false));
        assertFalse("Cancel", Guard.forceSendCard(wa, "Cancel", null, false));
        assertFalse("Search", Guard.forceSendCard(wa, "Search", "search", false));
        assertFalse("a text box", Guard.forceSendCard(wa, "Message", null, true));
        assertTrue("the mark stays after Back and Cancel",
                Guard.forceSendCard(wa, "Done", null, false));
        Guard.forget("t");
        Guard.markSendConfirm(wa);
        assertTrue("an icon with no label is not harmless", Guard.forceSendCard(wa, null, null, false));
        assertFalse("named Attach gets no card while the mark is on", Guard.forceSendCard(wa, "Attach", null, false));
        assertFalse("Add attachment", Guard.forceSendCard(wa, "Add attachment", null, false));
        assertFalse("Emoji", Guard.forceSendCard(wa, "Emoji", null, false));
        assertTrue("the mark stays after Attach", Guard.forceSendCard(wa, "Done", null, false));
        Guard.forget("t");
        Guard.markSendConfirm(wa);
        assertTrue("a contact-list row gets the card while the mark is on",
                Guard.forceSendCard(wa, "Alice", null, false));
        assertFalse("left the app", Guard.forceSendCard("com.google.android.gm", "Done", null, false));
        assertFalse("leaving ends the mark", Guard.forceSendCard(wa, "Done", null, false));
        Guard.markSendConfirm(wa);
        assertFalse("a missing app does not end the mark", Guard.forceSendCard(null, "Done", null, false));
        assertTrue(Guard.forceSendCard(wa, "Done", null, false));
        Guard.sendCardShown();
        assertTrue("the mark stays when a send card is answered",
                Guard.forceSendCard(wa, "Done", null, false));
        Guard.endSendMarkIfCleared("still typed", "still typed");
        assertTrue("a filled box keeps the mark", Guard.forceSendCard(wa, "Done", null, false));
        Guard.endSendMarkIfCleared("", "");
        assertTrue("an empty box at any other time ends nothing", Guard.forceSendCard(wa, "Done", null, false));
        Guard.endSendMarkIfCleared(null, "");
        assertTrue("an unreadable box before the press ends nothing", Guard.forceSendCard(wa, "Done", null, false));
        Guard.endSendMarkIfCleared("hi", null);
        assertTrue("an unreadable box after the press ends nothing", Guard.forceSendCard(wa, "Done", null, false));
        Guard.endSendMarkIfCleared("hi", "");
        assertFalse("a filled box emptied by an approved press ends the mark",
                Guard.forceSendCard(wa, "Done", null, false));
        Guard.markSendConfirm(wa);
        Guard.screenTaken();
        assertFalse(Guard.forceSendCard(wa, "Done", null, false));
        Guard.markSendConfirm(wa);
        Guard.forget("t");
        assertFalse("the job ending ends the mark", Guard.forceSendCard(wa, "Done", null, false));
    }

    @Test
    public void sendMarkIsAMapPerJob() {
        String wa = "com.whatsapp";
        String gm = "com.google.android.gm";
        try {
            McpServer.CALLER_RUN.set("job1");
            Guard.markSendConfirm(wa);
            McpServer.CALLER_RUN.set("job2");
            Guard.markSendConfirm(gm);
            McpServer.CALLER_RUN.set("job1");
            assertTrue("job 1 still cards in WhatsApp", Guard.forceSendCard(wa, "Done", null, false));
            McpServer.CALLER_RUN.set("job2");
            assertTrue("job 2 still cards in Gmail", Guard.forceSendCard(gm, "Done", null, false));
            McpServer.CALLER_RUN.set("job1");
            assertFalse("job 1 leaving Gmail ends only job 1",
                    Guard.forceSendCard(gm, "Done", null, false));
            McpServer.CALLER_RUN.set("job1");
            assertFalse("job 1's mark is gone", Guard.forceSendCard(wa, "Done", null, false));
            McpServer.CALLER_RUN.set("job2");
            assertTrue("job 2 is still marked", Guard.forceSendCard(gm, "Done", null, false));
        } finally {
            McpServer.CALLER_RUN.remove();
            Guard.forget("t");
        }
    }

    @Test
    public void aSendCardIsForTheScreenAsItIsThen() {
        Guard.ScreenSnap alice = new Guard.ScreenSnap("com.whatsapp", "Alice", "hi", "Send", false);
        Guard.ScreenSnap bob = new Guard.ScreenSnap("com.whatsapp", "Bob", "hi", "Send", false);
        Guard.ScreenSnap same = new Guard.ScreenSnap("com.whatsapp", "Alice", "hi", "Send", false);
        Guard.ScreenSnap changed = new Guard.ScreenSnap("com.whatsapp", "Alice", "bye", "Send", false);
        Guard.ScreenSnap noTitle = new Guard.ScreenSnap("com.whatsapp", null, "hi", "Send", false);
        Guard.ScreenSnap alsoNoTitle = new Guard.ScreenSnap("com.whatsapp", null, "hi", "Send", false);
        Guard.ScreenSnap noApp = new Guard.ScreenSnap(null, "Alice", "hi", "Send", false);
        assertTrue(alice.same(same));
        assertFalse("Alice then Bob", alice.same(bob));
        assertFalse("the text changed after the yes", alice.same(changed));
        assertFalse("a missing title is not Alice", alice.same(noTitle));
        assertTrue("two missing titles are the same screen", noTitle.same(alsoNoTitle));
        assertFalse("a missing app is not WhatsApp", alice.same(noApp));
        assertFalse(alice.same(null));
        Guard.ScreenSnap google = new Guard.ScreenSnap("com.google.android.apps.messaging", "Alice", "hi", "Send", false);
        Guard.ScreenSnap samsung = new Guard.ScreenSnap("com.samsung.android.messaging", "Alice", "hi", "Send", false);
        Guard.ScreenSnap chrome = new Guard.ScreenSnap("com.android.chrome", "Alice", "hi", "Send", false);
        assertFalse("Google Messages then Samsung Messages", google.same(samsung));
        assertFalse(google.same(chrome));
        Guard.ScreenSnap noButton = new Guard.ScreenSnap("com.whatsapp", "Alice", "hi", null, false);
        assertFalse("a missing button is not Send", alice.same(noButton));
        Guard.ScreenSnap withFile = new Guard.ScreenSnap("com.whatsapp", "Alice", "hi", "Send", true);
        Guard.ScreenSnap noFile = new Guard.ScreenSnap("com.whatsapp", "Alice", "hi", "Send", false);
        assertFalse("an attachment then none", withFile.same(noFile));
        Guard.ScreenSnap photo = new Guard.ScreenSnap("com.whatsapp", "Alice", "hi", "Send", Boolean.TRUE, "photo.jpg");
        Guard.ScreenSnap doc = new Guard.ScreenSnap("com.whatsapp", "Alice", "hi", "Send", Boolean.TRUE, "doc.pdf");
        Guard.ScreenSnap samePhoto = new Guard.ScreenSnap("com.whatsapp", "Alice", "hi", "Send", Boolean.TRUE, "photo.jpg");
        assertTrue(photo.same(samePhoto));
        assertFalse("a different attached file", photo.same(doc));
        Guard.ScreenSnap unsure = new Guard.ScreenSnap("com.whatsapp", "Alice", "hi", "Send", null, null);
        assertFalse("seen then unsure", noFile.same(unsure));
        assertTrue(unsure.same(new Guard.ScreenSnap("com.whatsapp", "Alice", "hi", "Send", null, null)));
    }
}
