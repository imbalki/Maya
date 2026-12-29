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
        String phone = TestFiles.read("src/main/java/app/maya/DirectPhone.java");
        String card = phone.substring(phone.indexOf("public DirectRules.Answer card("),
                phone.indexOf("static boolean asksNewWords"));
        assertFalse("Always is not a choice when sending to a person", card.contains("ALWAYS"));
        assertFalse(card.contains("maya_contact_always"));
        assertTrue(card.contains("maya_contact_this_time"));
        assertTrue(card.contains("maya_contact_never"));
        assertFalse("Only while using the app is not a sending choice",
                card.contains("while using") || card.contains("WHILE_USING"));
    }

    @Test
    public void sendingDoesNotSkipOnOlderAlwaysAndDoesNotStoreIt() throws Exception {
        String rules = TestFiles.read("src/main/java/app/maya/DirectRules.java");
        assertFalse("an older Always must not skip the sending card", rules.contains("rules.always("));
        assertFalse("Always is not stored for a send or a call", rules.contains("putAlways"));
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
        assertTrue(Guard.takeApproval(Guard.Must.PAY, false, null, true));
        assertFalse("the yes was already used", Guard.takeApproval(Guard.Must.PAY, false, null, true));
        Guard.approved("Delete the note Groceries");
        assertTrue(Guard.takeApproval(Guard.Must.DELETE, false, null, true));
        assertFalse("the yes was already used", Guard.takeApproval(Guard.Must.DELETE, false, null, true));
    }
}
