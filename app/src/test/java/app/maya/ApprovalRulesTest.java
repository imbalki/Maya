package app.maya;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** The fixed approval rules and the second tap before an Always is saved. */
public class ApprovalRulesTest {
    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    @Test
    public void fixedKindsAlwaysAsk() {
        assertTrue(ApprovalRules.alwaysAsks(ApprovalRules.Kind.CALL));
        assertTrue(ApprovalRules.alwaysAsks(ApprovalRules.Kind.SEND));
        assertTrue(ApprovalRules.alwaysAsks(ApprovalRules.Kind.PAY));
        assertTrue(ApprovalRules.alwaysAsks(ApprovalRules.Kind.DELETE));
        assertFalse(ApprovalRules.alwaysAsks(ApprovalRules.Kind.OTHER));
    }

    @Test
    public void callsAndSendsUseOnlyTheMatchingSavedContactChoice() {
        for (ApprovalRules.Kind kind : Arrays.asList(ApprovalRules.Kind.CALL, ApprovalRules.Kind.SEND)) {
            assertEquals(ApprovalRules.Step.REFUSE,
                    ApprovalRules.decide(kind, false, SendRules.Choice.NEVER, false));
            assertEquals(ApprovalRules.Step.GO,
                    ApprovalRules.decide(kind, true, SendRules.Choice.ALWAYS, true));
            assertEquals(ApprovalRules.Step.ASK,
                    ApprovalRules.decide(kind, true, SendRules.Choice.ALWAYS, false));
            assertEquals(ApprovalRules.Step.ASK,
                    ApprovalRules.decide(kind, false, null, false));
        }
    }

    @Test
    public void payingAndDeletingCannotBeSkippedByAnySavedChoice() {
        for (ApprovalRules.Kind kind : Arrays.asList(ApprovalRules.Kind.PAY, ApprovalRules.Kind.DELETE)) {
            for (SendRules.Choice saved : SendRules.Choice.values()) {
                assertEquals(ApprovalRules.Step.ASK, ApprovalRules.decide(kind, true, saved, true));
                assertEquals(ApprovalRules.Step.ASK, ApprovalRules.decide(kind, false, saved, true));
            }
        }
    }

    @Test
    public void otherStepsKeepBuddyModeSelection() {
        assertEquals(ApprovalRules.Step.GO,
                ApprovalRules.decide(ApprovalRules.Kind.OTHER, true, null, false));
        assertEquals(ApprovalRules.Step.UPSTREAM,
                ApprovalRules.decide(ApprovalRules.Kind.OTHER, false, null, false));
    }

    @Test
    public void alwaysNeedsAnExactSecondChoice() {
        assertEquals(Arrays.asList("Yes, always", "Just this time", "Don't send"), ApprovalRules.confirmOptions());
        assertEquals(ApprovalRules.AfterAlways.SAVE_AND_GO,
                ApprovalRules.afterAlways(ApprovalRules.YES_ALWAYS));
        assertEquals(ApprovalRules.AfterAlways.GO_ONCE,
                ApprovalRules.afterAlways(ApprovalRules.JUST_THIS_TIME));
        assertEquals(ApprovalRules.AfterAlways.STOP,
                ApprovalRules.afterAlways(ApprovalRules.DONT_SEND));
        assertEquals(ApprovalRules.AfterAlways.STOP, ApprovalRules.afterAlways("Always"));
        assertEquals(ApprovalRules.AfterAlways.STOP, ApprovalRules.afterAlways(null));
    }

    @Test
    public void savedChoicesSortAndRemoveOneChannel() {
        SendRules.Store store = new SendRules.Store(new File(tmp.getRoot(), "rules.tsv"));
        store.put(SendRules.Channel.SMS, "zeta", SendRules.Choice.ALWAYS);
        store.put(SendRules.Channel.CALL, "Alpha", SendRules.Choice.NEVER);
        store.put(SendRules.Channel.SMS, "Alpha", SendRules.Choice.ALWAYS);

        List<ApprovalRules.Saved> saved = ApprovalRules.savedChoices(store);
        assertEquals(3, saved.size());
        assertEquals("Alpha", saved.get(0).name);
        assertEquals(SendRules.Channel.CALL, saved.get(0).channel);
        assertEquals("Alpha", saved.get(1).name);
        assertEquals(SendRules.Channel.SMS, saved.get(1).channel);
        assertEquals("zeta", saved.get(2).name);

        ApprovalRules.remove(store, saved.get(0));
        assertEquals(null, store.get(SendRules.Channel.CALL, "Alpha"));
        assertEquals(SendRules.Choice.ALWAYS, store.get(SendRules.Channel.SMS, "Alpha"));
        assertEquals(2, ApprovalRules.savedChoices(store).size());
    }
}
