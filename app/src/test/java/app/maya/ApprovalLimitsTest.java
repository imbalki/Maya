package app.maya;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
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
    }

    @Test
    public void sendRecipientIsTheTitleOrTheToField() {
        assertEquals("Alice", Guard.sendRecipient("Alice", null));
        assertEquals("Alice Smith", Guard.sendRecipient("Alice Smith", null));
        assertEquals("bob@x.com", Guard.sendRecipient("Compose", "bob@x.com"));
        assertNull("a generic title is not certain", Guard.sendRecipient("Compose", null));
        assertNull(Guard.sendRecipient("New message", null));
        assertTrue(Guard.skipSendConfirm(new Guard.SendSeen(null, "WhatsApp", "hi", null)));
        assertTrue(Guard.skipSendConfirm(new Guard.SendSeen("Alice", "WhatsApp", null, null)));
        assertFalse(Guard.skipSendConfirm(new Guard.SendSeen("Alice", "WhatsApp", "hi", null)));
    }

    @Test
    public void aYesForATextToOnePersonDoesNotSendItToAnother() throws Exception {
        Guard.SendSeen alice = new Guard.SendSeen("Alice", "WhatsApp", "hi", null);
        Guard.SendSeen bob = new Guard.SendSeen("Bob", "WhatsApp", "hi", null);
        Guard.approved("Send hi to Alice", alice);
        assertFalse("Bob is not Alice", Guard.takeApproval(Guard.Must.SEND, true, "hi", false, bob));
        Guard.approved("Send hi to Alice", alice);
        assertTrue(Guard.takeApproval(Guard.Must.SEND, true, "hi", false, alice));

        Guard.SendSeen aliceSmith = new Guard.SendSeen("Alice Smith +15550101234", "WhatsApp", "hi", null);
        Guard.SendSeen bobJones = new Guard.SendSeen("Bob Jones +15550999", "WhatsApp", "hi", null);
        Guard.approved("Send hi to Alice Smith", aliceSmith);
        assertFalse("two-word names", Guard.takeApproval(Guard.Must.SEND, true, "hi", false, bobJones));
        Guard.approved("Send hi to Alice Smith", aliceSmith);
        assertTrue(Guard.takeApproval(Guard.Must.SEND, true, "hi", false, aliceSmith));

        Guard.SendSeen toShop = new Guard.SendSeen("Alice", "WhatsApp", "going to the shop", null);
        Guard.SendSeen toShopBob = new Guard.SendSeen("Bob", "WhatsApp", "going to the shop", null);
        Guard.approved("Send going to the shop", toShop);
        assertFalse("text containing to", Guard.takeApproval(Guard.Must.SEND, true, "going to the shop", false, toShopBob));
        Guard.approved("Send going to the shop", toShop);
        assertTrue(Guard.takeApproval(Guard.Must.SEND, true, "going to the shop", false, toShop));

        Guard.approved("Send hi to Alice", alice);
        assertFalse("null draft is not covered",
                Guard.takeApproval(Guard.Must.SEND, true, null, false, alice));
        Guard.approved("Send hi to Alice", alice);
        assertFalse("null recipient is not covered",
                Guard.takeApproval(Guard.Must.SEND, true, "hi", false, new Guard.SendSeen(null, "WhatsApp", "hi", null)));
        Guard.approved("Send hi to Alice");
        assertFalse("a summary-only yes does not cover a send",
                Guard.takeApproval(Guard.Must.SEND, true, "hi", false, alice));

        Guard.approved("Pay Alice 50");
        assertFalse("Alice's pay yes is not spent on a Pay tap", Guard.takeApproval(Guard.Must.PAY, false, null, true));
        String vpn = Guard.securityCard("VPN", null);
        Guard.approved(vpn);
        assertFalse("a settings card is only the press itself", Guard.takeApproval(null, false, vpn, true));
        String tools = TestFiles.read("src/main/java/app/maya/Tools.java");
        assertTrue(tools.contains("Guard.takeApproval(must,"));
        assertTrue("the press passes who the screen shows", tools.contains("lookSend("));
        assertTrue("confirm for a send is skipped when the press will ask",
                tools.contains("skipSendConfirm"));
        String web = TestFiles.read("src/main/java/app/maya/BrowserTools.java");
        assertTrue(web.contains("Guard.takeApproval(must,"));
        assertTrue("browser send passes the draft and who the page shows",
                web.contains("new Guard.SendSeen") && web.contains("sendRecipient"));
        assertFalse("browser send does not pass content=null",
                web.contains("takeApproval(must, send, null,"));
        String prompt = TestFiles.read("linux/system-prompt.md");
        assertTrue(prompt.contains("Do not call confirm before a pay, delete, settings or send press"));
        String mcp = TestFiles.read("src/main/java/app/maya/McpServer.java");
        assertTrue(mcp.contains("do not call confirm before a pay, delete, settings or send press"));
        String guard = TestFiles.read("src/main/java/app/maya/Guard.java");
        assertFalse("words cannot carry the recipient", guard.contains("recipientOf"));
        assertTrue(guard.contains("class SendSeen"));
        assertTrue(guard.contains("content == null || press == null || press.recipient == null"));
    }
}
