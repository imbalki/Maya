package app.maya;

import org.junit.Test;

import java.io.File;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** Pure JVM tests for piece N1: Butter default, saving choices, contrast >= 4.5:1, font choice by script, and scaling. */
public class MayaLookTest {
    private static File asset(String path) {
        File f = new File("src/main/assets/" + path);
        if (!f.isFile()) f = new File("app/src/main/assets/" + path);
        return f;
    }

    @Test
    public void butterIsTheDefaultAndFirstColour() {
        MayaSettings.MemoryStore store = new MayaSettings.MemoryStore();
        assertEquals("Butter", MayaSettings.COLOUR_DEFAULT);
        assertEquals("Butter", MayaSettings.COLOURS[0]);
        assertEquals("Butter", MayaSettings.colour(store));
        assertEquals(MayaSettings.MODE_PHONE, MayaSettings.mode(store));
        assertEquals(MayaSettings.TEXT_STANDARD, MayaSettings.textSize(store));
    }

    @Test
    public void savesAndReadsEveryChoice() {
        MayaSettings.MemoryStore store = new MayaSettings.MemoryStore();
        for (String colour : MayaSettings.COLOURS) {
            MayaSettings.setColour(store, colour);
            assertEquals(colour, MayaSettings.colour(store));
        }
        for (String mode : MayaSettings.MODES) {
            MayaSettings.setMode(store, mode);
            assertEquals(mode, MayaSettings.mode(store));
        }
        for (String size : MayaSettings.TEXT_SIZES) {
            MayaSettings.setTextSize(store, size);
            assertEquals(size, MayaSettings.textSize(store));
        }
    }

    @Test
    public void unknownSavedValuesFallBackToDefaults() {
        MayaSettings.MemoryStore store = new MayaSettings.MemoryStore();
        store.put(MayaSettings.KEY_COLOUR, "NotAColour");
        store.put(MayaSettings.KEY_MODE, "sepia");
        store.put(MayaSettings.KEY_TEXT, "tiny");
        assertEquals("Butter", MayaSettings.colour(store));
        assertEquals(MayaSettings.MODE_PHONE, MayaSettings.mode(store));
        assertEquals(MayaSettings.TEXT_STANDARD, MayaSettings.textSize(store));

        assertEquals("Butter", MayaSettings.colourName(null));
        assertEquals("Butter", MayaSettings.colourName(""));
        assertEquals("Butter", MayaSettings.colourName("butter"));
        MayaSettings.setColour(store, "Unknown");
        assertEquals("Butter", store.get(MayaSettings.KEY_COLOUR, ""));
    }

    @Test
    public void paletteMatchesKitPyValuesForButterAndDark() {
        MayaLook.Palette butter = MayaLook.light("Butter");
        assertEquals(0xFFFFEDB8, butter.field);
        assertEquals(0xFFFFF7DF, butter.field2);
        assertEquals(0xFFFFD469, butter.gold);
        assertEquals(0xFFFFF6DC, butter.goldBg);
        assertEquals(0xFFFFD469, butter.micBg);
        assertEquals(0xFF171A21, butter.micFg);
        assertEquals(0xFF171A21, butter.onField);

        MayaLook.Palette unknown = MayaLook.light("DoesNotExist");
        assertEquals(butter.field, unknown.field);
        assertEquals(butter.gold, unknown.gold);

        MayaLook.Palette dark = MayaLook.dark();
        assertEquals(0xFF14171E, dark.bg);
        assertEquals(0xFFF2F4F7, dark.ink);
        assertEquals(0xFF3A2E0E, dark.field);
        assertEquals(0xFFFFF3D6, dark.onField);
        assertEquals(0xFFF5B21A, dark.micBg);
        assertEquals(0xFF171A21, dark.micFg);
    }

    @Test
    public void contrastIsAtLeastFourPointFiveInAllLightColoursAndDark() {
        for (String colour : MayaSettings.COLOURS) {
            assertPaletteContrast(colour, MayaLook.light(colour));
        }
        assertPaletteContrast("Dark", MayaLook.dark());
    }

    private static void assertPaletteContrast(String name, MayaLook.Palette p) {
        assertRatio(name + " ink/bg", p.ink, p.bg);
        assertRatio(name + " ink/card", p.ink, p.card);
        assertRatio(name + " sub/bg", p.sub, p.bg);
        assertRatio(name + " sub/card", p.sub, p.card);
        assertRatio(name + " onField/field", p.onField, p.field);
        assertRatio(name + " onGold/gold", p.onGold, p.gold);
        assertRatio(name + " ink/goldBg", p.ink, p.goldBg);
        assertRatio(name + " sub/goldBg", p.sub, p.goldBg);
        assertRatio(name + " micFg/micBg", p.micFg, p.micBg);
        assertRatio(name + " blue/bg", p.blue, p.bg);
        assertRatio(name + " blue/card", p.blue, p.card);
        assertRatio(name + " blue/blueBg", p.blue, p.blueBg);
        assertRatio(name + " green/greenBg", p.green, p.greenBg);
        assertRatio(name + " red/redBg", p.red, p.redBg);
        assertRatio(name + " purple/purpleBg", p.purple, p.purpleBg);
        assertRatio(name + " teal/tealBg", p.teal, p.tealBg);
        assertRatio(name + " orange/orangeBg", p.orange, p.orangeBg);
    }

    private static void assertRatio(String label, int fg, int bg) {
        double ratio = MayaLook.contrast(fg, bg);
        assertTrue(label + " contrast too low: " + ratio, ratio >= 4.5);
    }

    @Test
    public void fontChoiceMatchesScript() {
        assertEquals(MayaLook.FONT_MUKTA, MayaLook.fontFamilyFor("Hello Maya", false));
        assertEquals(MayaLook.FONT_BALOO2, MayaLook.fontFamilyFor("Hello Maya", true));
        assertEquals(MayaLook.FONT_MUKTA, MayaLook.fontFamilyFor("नमस्ते माया", false));
        assertEquals(MayaLook.FONT_BALOO2, MayaLook.fontFamilyFor("नमस्ते माया", true));
        assertEquals(MayaLook.FONT_MUKTA_MALAR, MayaLook.fontFamilyFor("வணக்கம் மாயா", false));
        assertEquals(MayaLook.FONT_BALOO_THAMBI2, MayaLook.fontFamilyFor("வணக்கம் மாயா", true));
        assertEquals(MayaLook.FONT_MUKTA_MALAR, MayaLook.fontFamilyFor("Call அம்மா", false));
        assertEquals(MayaLook.FONT_BALOO_THAMBI2, MayaLook.fontFamilyFor("Call அம்மா", true));
        assertTrue(MayaLook.containsDevanagari("नमस्ते"));
        assertFalse(MayaLook.containsDevanagari("Hello"));
        assertTrue(MayaLook.containsTamil("வணக்கம்"));
        assertFalse(MayaLook.containsTamil("नमस्ते"));
    }

    @Test
    public void textScalingFollowsKitRule() {
        assertEquals(1.0f, MayaLook.scaleFor(MayaSettings.TEXT_STANDARD), 0.001f);
        assertEquals(1.3f, MayaLook.scaleFor(MayaSettings.TEXT_LARGE), 0.001f);
        assertEquals(2.0f, MayaLook.scaleFor(MayaSettings.TEXT_LARGEST), 0.001f);
        assertEquals(32.0f, MayaLook.scaledSize(16f, 2.0f), 0.01f);
        assertEquals(34.0f, MayaLook.scaledSize(17f, 2.0f), 0.01f);
        assertEquals(42.0f, MayaLook.scaledSize(30f, 2.0f), 0.01f);
        assertEquals(44.8f, MayaLook.scaledSize(32f, 2.0f), 0.01f);
        assertEquals(40.0f, MayaLook.scaledSize(24f, 2.0f), 0.01f);

        // Non-linear platform sp (Android 14+) wins when larger than Maya's setting (reading text).
        assertEquals(56f, MayaLook.chosenTextSizePx(56f, 16f, 1.0f, 2.0f), 0.01f);
        // Maya's larger text setting wins when larger than platform sp.
        assertEquals(64f, MayaLook.chosenTextSizePx(32f, 16f, 2.0f, 2.0f), 0.01f);
        // Never drops below the 16sp reading floor (even for smaller base sizes or system fontScale < 1.0).
        assertEquals(32f, MayaLook.chosenTextSizePx(24f, 12f, 1.0f, 2.0f), 0.01f);
        assertEquals(32f, MayaLook.chosenTextSizePx(27.2f, 16f, 1.0f, 2.0f), 0.01f);
        // Headings 23sp+ keep the approved cap (~40%, or 40sp floor) even when platform sp is larger.
        assertEquals(84f, MayaLook.chosenTextSizePx(110f, 30f, 1.0f, 2.0f), 0.01f);
        assertEquals(80f, MayaLook.chosenTextSizePx(96f, 24f, 2.0f, 2.0f), 0.01f);
        assertEquals(78f, MayaLook.chosenTextSizePx(78f, 30f, 1.0f, 2.0f), 0.01f);
    }

    @Test
    public void fontAssetsAndLicencesExistWithinBudget() {
        long total = 0;
        for (String path : MayaLook.FONT_ASSETS) {
            File f = asset(path);
            assertTrue("Missing font asset: " + path, f.isFile());
            total += f.length();
        }
        for (String path : MayaLook.FONT_LICENCES) {
            File f = asset(path);
            assertTrue("Missing licence file: " + path, f.isFile());
            assertTrue("Empty licence file: " + path, f.length() > 100);
            total += f.length();
        }
        assertTrue("Added fonts exceed 3 MB budget: " + total, total <= 3_000_000L);
    }
}
