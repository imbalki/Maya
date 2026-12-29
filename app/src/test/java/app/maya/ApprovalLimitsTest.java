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
        String guard = TestFiles.read("src/main/java/app/maya/Guard.java");
        assertFalse(guard.contains("WHILE_USING"));
        assertFalse(guard.toLowerCase(java.util.Locale.ROOT).contains("only while using"));
        assertFalse("Guard has no Always store for pay, delete or settings", guard.contains("putAlways"));
        assertTrue("one yes is used up", guard.contains("approvedAt = 0"));
        String bubble = TestFiles.read("src/main/java/app/maya/Bubble.java");
        String show = bubble.substring(bubble.indexOf("private void showCard("),
                bubble.indexOf("// ------------------------------------------------------------ cards by voice"));
        assertFalse(show.contains("maya_contact_always"));
        assertFalse(show.toLowerCase(java.util.Locale.ROOT).contains("only while using"));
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
