package app.maya;

import org.junit.Test;

import static org.junit.Assert.*;

/** The Clock or Calendar offer happens once and is never repeated after the user stays silent. */
public class ReminderOfferOnceTest {
    @Test
    public void offerIsMadeOnceAndNotRepeatedOnLaterReminders() throws Exception {
        assertTrue("first Maya reminder offers", ReminderPlace.shouldOffer(true, false));
        assertFalse("later reminders do not offer again", ReminderPlace.shouldOffer(true, true));
        assertFalse("non-reminders never offer", ReminderPlace.shouldOffer(false, false));

        String sched = TestFiles.read("src/main/java/app/maya/Schedules.java");
        assertTrue("scheduler uses the once-only offer rule", sched.contains("ReminderPlace.shouldOffer("));
        assertTrue("scheduler reminds the model not to ask again", sched.contains("Do not offer Clock or Calendar"));
        assertTrue("offer state is saved persistently", sched.contains("putBoolean(\"offered\", true)"));
        assertTrue("the user can still change the place by asking", sched.contains("\"reminder_preference\""));

        String tools = TestFiles.read("src/main/java/app/maya/Tools.java");
        assertTrue("tool guidance says silence means keep saving in Maya and do not ask again",
                tools.contains("If the user does not answer that offer, keep saving reminders in Maya and do not ask about Clock or Calendar again."));
        assertTrue("tool guidance keeps changing the place by asking possible",
                tools.contains("The user can still change the place later by asking."));
    }
}
