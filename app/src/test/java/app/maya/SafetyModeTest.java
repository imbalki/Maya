package app.maya;

import org.junit.Test;

import java.util.Arrays;

import static org.junit.Assert.*;

/** SM-1: the kept checks of "Fewer checks while testing" (deletes and payments; contacts are SendRules'). */
public class SafetyModeTest {
    @Test
    public void sm1_onByDefault_switchable() {
        boolean was = SafetyMode.fewerChecks();
        SafetyMode.set(false);
        assertFalse(SafetyMode.fewerChecks());
        SafetyMode.set(true);
        assertTrue(SafetyMode.fewerChecks());
        SafetyMode.set(was);
    }

    @Test
    public void sm1_deleteTaps() {
        assertTrue(SafetyMode.deleteTap(Arrays.asList("Uninstall"), "com.android.settings"));
        assertTrue(SafetyMode.deleteTap(Arrays.asList("Delete repository"), "com.github.android"));
        assertTrue(SafetyMode.deleteTap(Arrays.asList("Clear storage"), "com.android.settings"));
        assertFalse(SafetyMode.deleteTap(Arrays.asList("Delete"), "com.google.android.dialer")); // a dialer's backspace
        assertFalse(SafetyMode.deleteTap(Arrays.asList("Send"), "com.whatsapp"));
    }

    @Test
    public void sm1_payTaps() {
        assertTrue(SafetyMode.payTap(Arrays.asList("Pay now")));
        assertTrue(SafetyMode.payTap(Arrays.asList("Place order")));
        assertTrue(SafetyMode.payTap(Arrays.asList("Proceed to pay")));
        assertTrue(SafetyMode.payTap(Arrays.asList("\u20b9 1,299")));
        assertTrue(SafetyMode.payTap(Arrays.asList("Enter UPI PIN")));
        assertFalse(SafetyMode.payTap(Arrays.asList("Payment methods help article explaining everything in detail")));
        assertFalse(SafetyMode.payTap(Arrays.asList("Send")));
    }

    @Test
    public void sm1_keptTap_payFirst() {
        assertEquals(SafetyMode.Kept.PAY, SafetyMode.keptTap(Arrays.asList("Buy now"), "in.amazon.mShop.android.shopping"));
        assertEquals(SafetyMode.Kept.DELETE, SafetyMode.keptTap(Arrays.asList("Delete forever"), "com.google.android.gm"));
        assertNull(SafetyMode.keptTap(Arrays.asList("Compose"), "com.google.android.gm"));
    }

    @Test
    public void sm1_deleteCommands() {
        assertTrue(SafetyMode.deleteCommand("rm -rf /sdcard/Download/x"));
        assertTrue(SafetyMode.deleteCommand("cd repo && git reset --hard HEAD~1"));
        assertTrue(SafetyMode.deleteCommand("pm uninstall com.example.app"));
        assertTrue(SafetyMode.deleteCommand("git push --force origin main"));
        assertFalse(SafetyMode.deleteCommand("ls -la /sdcard"));
        assertFalse(SafetyMode.deleteCommand("echo firm"));
    }
}
