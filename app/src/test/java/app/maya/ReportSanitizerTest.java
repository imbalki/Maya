package app.maya;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** Pure JVM tests for ReportSanitizer with plainly fake planted values for every provider and PII type. */
public class ReportSanitizerTest {

    @Test
    public void scrubsKeysForEveryProviderMayaUses() {
        String[] planted = {
                "sk-or-v1-FAKE0000000000000000000000",     // OpenRouter
                "sk-proj-FAKE0000000000000000000000",      // OpenAI
                "sk-ant-api03-FAKE00000000000000000",      // Anthropic
                "sk-FAKE00000000000000000000000000",       // DeepSeek / generic
                "AIzaSyFAKE0000000000000000000000000",     // Google AI Studio / Gemini
                "ghp_FAKE00000000000000000000000000",      // GitHub / Copilot
                "github_pat_FAKE00000000000000000000",     // GitHub fine-grained
                "gsk_FAKE00000000000000000000000000",      // Groq
                "xai-FAKE00000000000000000000000000",      // xAI / Grok
                "csk-FAKE00000000000000000000000000",      // Cerebras
                "kilo_FAKE000000000000000000000000",       // Kilo Code
                "ocg_FAKE0000000000000000000000000",       // OpenCode Go
                "sv_FAKE00000000000000000000000000",       // Sarvam
                "AKIAIOSFODNN7EXAMPLE",                    // AWS-style key
                "Bearer eyJfakeHeader.eyJfakeBody.fakeSig", // Bearer JWT
                "api_key=FAKE_ASSIGNED_SECRET_1234",       // Generic assignment
                "api-subscription-key: FAKE_SARVAM_9876",  // Sarvam header style
                "Authorization: Basic ZmFrZTpzZWNyZXQ=",   // Basic auth header
        };
        for (String secret : planted) {
            String cleaned = ReportSanitizer.clean("FAIL Provider: " + secret);
            assertFalse("Secret leaked: " + secret + " -> " + cleaned, cleaned.contains(secret));
            assertFalse("FAKE fragment leaked for: " + secret + " -> " + cleaned,
                    cleaned.contains("FAKE00000000"));
        }
    }

    @Test
    public void scrubsIndianAndForeignPhoneNumbersInSeveralSpellings() {
        String[] phones = {
                "+91 98765 43210",
                "+91-98765-43210",
                "(+91) 98765 43210",
                "09876543210",
                "98765 43210",
                "9876543210",
                "044-2345 6789",
                "0091 9876543210",
                "+1 (555) 123-4567",
                "+44 7700 900123",
                "+65 8123 4567",
                "+971 50 123 4567",
                "555.123.4567",
                "001-555-123-4567"
        };
        for (String phone : phones) {
            String cleaned = ReportSanitizer.clean("Error dialing " + phone + " failed");
            assertFalse("Phone leaked: " + phone + " -> " + cleaned, cleaned.contains(phone));
            assertTrue("Expected mask for: " + phone + " -> " + cleaned, cleaned.contains("[phone removed]"));
        }
    }

    @Test
    public void scrubsEmailsNamesLinksPathsAndAddresses() {
        String raw = "FAIL Account: signed in as fake.person@example.com\n"
                + "FAIL Error sending to Sample Person at https://example.com/callback?token=FAKE123&code=ABC\n"
                + "FAIL User link https://fakeuser:fakepass@example.org/api\n"
                + "FAIL Token path https://example.net/auth/abcdefghijklmnopqrstuvwxyz012345\n"
                + "FAIL File /storage/emulated/0/Download/FakeContact.pdf\n"
                + "FAIL WinPath C:\\Users\\FakePerson\\maya-release.jks\n"
                + "FAIL Contact: Fake Caller\n"
                + "(Maya saw PrivateApp on screen)\n"
                + "FAIL LAN 192.168.1.42 unreachable\n";
        String cleaned = ReportSanitizer.clean(raw);
        assertFalse(cleaned.contains("fake.person@example.com"));
        assertFalse(cleaned.contains("Sample Person"));
        assertFalse(cleaned.contains("FAKE123"));
        assertFalse(cleaned.contains("fakepass"));
        assertFalse(cleaned.contains("abcdefghijklmnopqrstuvwxyz012345"));
        assertFalse(cleaned.contains("FakeContact.pdf"));
        assertFalse(cleaned.contains("FakePerson"));
        assertFalse(cleaned.contains("Fake Caller"));
        assertFalse(cleaned.contains("PrivateApp"));
        assertFalse(cleaned.contains("192.168.1.42"));
    }

    @Test
    public void scrubsHindiAndTamilText() {
        String raw = "FAIL Chat snippet: नमस्ते दुनिया और कल अलार्म लगाओ\n"
                + "FAIL Label: நாளை காலைக்கு அலாரம் வை\n";
        String cleaned = ReportSanitizer.clean(raw);
        assertFalse("Hindi leaked: " + cleaned, cleaned.contains("नमस्ते"));
        assertFalse("Hindi leaked: " + cleaned, cleaned.contains("अलार्म"));
        assertFalse("Tamil leaked: " + cleaned, cleaned.contains("நாளை"));
        assertFalse("Tamil leaked: " + cleaned, cleaned.contains("அலாரம்"));
        assertTrue(cleaned.contains("[text removed]"));
    }

    @Test
    public void preservesDiagnosticVersionsPortsLoopbackAndSettings() {
        String raw = "Maya 2.9.1 (561, GitHub)\n"
                + "ExamplePhone X1, Android 14 (API 34)\n"
                + "Default agent: OpenCode\n"
                + "Settings: background=off, phone_commands=off, browser=off, voice_engine=phone, update_notices=on\n"
                + "OK    Phone tools server: 127.0.0.1:8765\n"
                + "FAIL  Network: opencode.ai\n"
                + "OK    Free space: 4.2 GB\n";
        assertEquals(raw.trim(), ReportSanitizer.clean(raw));
    }

    @Test
    public void handlesNullAndEmptyInput() {
        assertEquals("", ReportSanitizer.clean(null));
        assertEquals("", ReportSanitizer.clean(""));
    }

    @Test
    public void secondNetScrubsUnlabelledNameOddPathShortLocalPhoneHindiTamil() {
        String raw = "FAIL Background: Failed sending to Alice\n"
                + "FAIL Background: User path /mnt/shared/Alice/chat.txt\n"
                + "Error dialing 24456789 failed\n"
                + "FAIL Chat snippet: नमस्ते दुनिया\n"
                + "FAIL Label: நாளை காலைக்கு அலாரம் வை\n";
        String cleaned = ReportSanitizer.clean(raw);
        assertFalse("Unlabelled name leaked: " + cleaned, cleaned.contains("Alice"));
        assertFalse("Odd path leaked: " + cleaned, cleaned.contains("/mnt/shared"));
        assertFalse("Odd path leaked: " + cleaned, cleaned.contains("chat.txt"));
        assertFalse("Short local phone leaked: " + cleaned, cleaned.contains("24456789"));
        assertFalse("Hindi leaked: " + cleaned, cleaned.contains("नमस्ते"));
        assertFalse("Tamil leaked: " + cleaned, cleaned.contains("நாளை"));
    }

    @Test
    public void rawReportRowLookalikeInCleanStillLosesItsNumber() {
        String cleaned = ReportSanitizer.clean("space: works 12345678");
        assertFalse("Raw row lookalike must not bypass sanitizing: " + cleaned,
                cleaned.contains("12345678"));
        assertTrue("Phone-shaped number in raw line is masked: " + cleaned,
                cleaned.contains("[phone removed]"));
        String linux = ReportSanitizer.clean("linux: works 9876543210");
        assertFalse("Raw known-check row lookalike must lose its phone: " + linux,
                linux.contains("9876543210"));
    }

    @Test
    public void reportTextTrustsOnlyRowsFromReportLineAndCleansHeaderAndRawLines() {
        java.util.List<String> lines = new java.util.ArrayList<>();
        lines.add(CheckActivity.reportLine("space", "works", null, 12_345_678L));
        lines.add(new String("space: works 12345678"));
        String report = CheckActivity.reportText(
                "Maya 2.9.1 (561, GitHub)\nSupport line: +91 98765 43210\n", lines);
        assertTrue("Free space row made by reportLine stays readable: " + report,
                report.contains("space: works 12 MB"));
        assertFalse("Raw row lookalike passed to reportText is sanitized: " + report,
                report.contains("12345678"));
        assertTrue("Phone in reportText header is sanitized: " + report,
                report.contains("[phone removed]"));
        assertFalse("Header phone number leaked: " + report, report.contains("98765 43210"));
        String rawOnly = CheckActivity.reportText("Header",
                java.util.Collections.singletonList(new String("linux: works 1234567890")));
        assertFalse("A raw row with known-check syntax but not made by reportLine is cleaned: " + rawOnly,
                rawOnly.contains("1234567890"));
    }

    @Test
    public void reportHoldsAllowlistedResultsNotRawProbeText() {
        assertEquals("unknown: unknown", CheckActivity.reportLine(
                "Failed sending to Alice", "User path /mnt/shared/Alice/chat.txt", "98765", null));
        assertEquals("background: failed (start)", CheckActivity.reportLine("background", "failed", "start", null));
        assertEquals("linux: works " + CheckActivity.REPORT_NUMBER_MAX,
                CheckActivity.reportLine("linux", "works", null, CheckActivity.REPORT_NUMBER_MAX + 9));
        assertEquals("space: works 1000000 GB",
                CheckActivity.reportLine("space", "works", null, CheckActivity.REPORT_NUMBER_MAX + 9));
        assertEquals("space: works 4 GB", CheckActivity.reportLine("space", "works", null, 4_200_000_000L));
        assertEquals("space: failed (space) 12 MB",
                CheckActivity.reportLine("space", "failed", "space", 12_345_678L));
        assertEquals("linux: works 0", CheckActivity.reportLine("linux", "works", null, -3L));

        java.util.List<String> lines = new java.util.ArrayList<>();
        lines.add(CheckActivity.reportLine("linux", "failed", "start", null));
        lines.add(CheckActivity.reportLine("background", "failed", "kept", null));
        lines.add(CheckActivity.reportLine("accessibility", "failed", "permission", null));
        String report = CheckActivity.reportText(
                "Maya 2.9.1 (561, GitHub)\nExamplePhone X1, Android 14 (API 34)\nDefault agent: OpenCode\n",
                lines);
        assertTrue(report.contains("linux: failed (start)"));
        assertTrue(report.contains("background: failed (kept)"));
        assertTrue(report.contains("accessibility: failed (permission)"));
        assertFalse("Unlabelled name in report: " + report, report.contains("Alice"));
        assertFalse("Odd path in report: " + report, report.contains("/mnt/shared"));
        assertFalse("Odd path in report: " + report, report.contains("chat.txt"));
        assertFalse("Short local phone in report: " + report, report.contains("24456789"));
        assertFalse("Hindi in report: " + report, report.contains("नमस्ते"));
        assertFalse("Tamil in report: " + report, report.contains("நாளை"));
        assertFalse(report.contains("FAIL"));
        assertFalse(report.contains("stderr"));
    }

    @Test
    public void reportTextKeepsWholeSpaceNumbersAndStillRemovesPhoneNumbers() {
        java.util.List<String> lines = new java.util.ArrayList<>();
        lines.add(CheckActivity.reportLine("space", "works", null, 4_200_000_000L));
        lines.add(CheckActivity.reportLine("space", "failed", "space", 12_345_678L));
        lines.add(CheckActivity.reportLine("linux", "works", null, 1234567890L));
        String report = CheckActivity.reportText(
                "Maya 2.9.1 (561, GitHub)\n"
                        + "ExamplePhone X1, Android 14 (API 34)\n"
                        + "Support line: +91 98765 43210\n",
                lines);
        assertTrue("4_200_000_000 bytes should read as whole GB: " + report,
                report.contains("space: works 4 GB"));
        assertTrue("12_345_678 bytes should read as whole MB: " + report,
                report.contains("space: failed (space) 12 MB"));
        assertTrue("A known check's own number must survive: " + report,
                report.contains("linux: works 1234567890"));
        assertFalse("Fake phone number outside a known check must be removed: " + report,
                report.contains("98765 43210"));
        assertTrue(report.contains("[phone removed]"));
    }
}
