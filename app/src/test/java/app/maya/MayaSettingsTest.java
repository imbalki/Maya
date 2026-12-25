package app.maya;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** Pure JVM tests for the Settings rows and Advanced visibility; no Android preferences are touched. */
public class MayaSettingsTest {
    @Test
    public void advancedPreferenceContractStaysStable() {
        assertEquals("maya", MayaSettings.PREFS);
        assertEquals("maya_advanced", MayaSettings.KEY_ADVANCED);
    }

    @Test
    public void unavailableFeaturesHaveNoRows() {
        List<MayaSettings.Row> rows = MayaSettings.rows(new MayaSettings.Features(false, false, false, false));
        assertFalse(rows.contains(MayaSettings.Row.BACKGROUND));
        assertFalse(rows.contains(MayaSettings.Row.MEMORY));
        assertFalse(rows.contains(MayaSettings.Row.MINI_APPS));
        assertFalse(rows.contains(MayaSettings.Row.ON_PHONE));
        assertTrue(rows.contains(MayaSettings.Row.MORE_AGENTS));
        assertEquals(MayaSettings.Row.BRAIN, rows.get(0));
        assertEquals(MayaSettings.Row.VOICE, rows.get(1));
        assertEquals(MayaSettings.Row.SAVED_CHOICES, rows.get(2));
        assertEquals(MayaSettings.Row.SHOW_ME_HOW, rows.get(3));
    }

    @Test
    public void availableFeaturesKeepTheirOrder() {
        List<MayaSettings.Row> rows = MayaSettings.rows(new MayaSettings.Features(true, true, true, true));
        int first = rows.indexOf(MayaSettings.Row.BACKGROUND);
        assertTrue(first > rows.indexOf(MayaSettings.Row.HEADER_EXTRAS));
        assertEquals(MayaSettings.Row.MEMORY, rows.get(first + 1));
        assertEquals(MayaSettings.Row.MINI_APPS, rows.get(first + 2));
        assertEquals(MayaSettings.Row.ON_PHONE, rows.get(first + 3));
        assertEquals(MayaSettings.Row.MORE_AGENTS, rows.get(first + 4));
        assertEquals(MayaSettings.Row.HEADER_CHECKS, rows.get(first + 5));
        assertEquals(MayaSettings.Row.ADVANCED, rows.get(first + 6));
        // Fewer checks while testing was removed (S3): the row is gone.
        for (MayaSettings.Row row : rows) {
            assertFalse(row.name().contains("FEWER"));
        }
    }

    @Test
    public void rowListsAreIndependent() {
        MayaSettings.Features features = new MayaSettings.Features(false, false, false, false);
        List<MayaSettings.Row> first = MayaSettings.rows(features);
        first.clear();
        assertFalse(MayaSettings.rows(features).isEmpty());
    }

    @Test
    public void advancedControlsRequireAdvancedAndAnEditablePlace() {
        assertFalse(MayaSettings.showApprovalsBar(false, false));
        assertFalse(MayaSettings.showApprovalsBar(false, true));
        assertFalse(MayaSettings.showApprovalsBar(true, false));
        assertTrue(MayaSettings.showApprovalsBar(true, true));
        assertFalse(MayaSettings.showAppLevels(false));
        assertTrue(MayaSettings.showAppLevels(true));
    }
}
