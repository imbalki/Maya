package app.maya;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** JVM tests for the pure send rules used by the composer and its mic snapshot. */
public class MicRulesTest {
    @Test
    public void snapshotFilesStillInTrayOnly() {
        List<String> snapshot = Arrays.asList("photo", "doc", "song");
        List<String> tray = Arrays.asList("song", "new-photo", "photo");
        assertEquals(Arrays.asList("photo", "song"), MicRules.stillAttached(snapshot, tray));

        // Removed from the tray: not sent. Added meanwhile: not part of the snapshot.
        assertEquals(Collections.singletonList("doc"),
                MicRules.stillAttached(snapshot, Collections.singletonList("doc")));
        assertEquals(Collections.emptyList(),
                MicRules.stillAttached(snapshot, Collections.singletonList("new-photo")));
        assertEquals(Collections.emptyList(),
                MicRules.stillAttached(snapshot, Collections.<String>emptyList()));
        assertEquals(Collections.emptyList(),
                MicRules.stillAttached(Collections.emptyList(), tray));
        assertEquals(Collections.emptyList(), MicRules.stillAttached(null, tray));
        assertEquals(Collections.emptyList(), MicRules.stillAttached(snapshot, null));

        // Duplicates in a malformed snapshot are sent once, in snapshot order.
        assertEquals(Arrays.asList("a", "b"),
                MicRules.stillAttached(Arrays.asList("a", "b", "a"), Arrays.asList("a", "b")));

        // With the only snapshot file removed and no words, the mic's Send has nothing to send.
        assertTrue(MicRules.sends(false, "hello", "", true));
        assertFalse(MicRules.sends(false, "", "", false));
        assertTrue(MicRules.sends(false, "", "", true));
    }
}
