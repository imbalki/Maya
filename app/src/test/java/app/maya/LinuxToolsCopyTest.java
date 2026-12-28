package app.maya;

import org.junit.Test;

import java.io.File;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** Linux tools card copy: two short sentences, no folder path, no approval-card jargon. */
public class LinuxToolsCopyTest {
    @Test
    public void whatAndRiskAreTheShortWorkshopLines() throws Exception {
        String en = TestFiles.read("src/main/res/values/strings.xml");
        assertTrue(en.contains("name=\"chat_linux_tools_what\">This job needs Maya\\'s workshop, where it makes files and runs commands.<"));
        assertTrue(en.contains("name=\"chat_linux_tools_risk\">A bad web page could try to misuse it, so turn it on only for jobs you asked for.<"));
        assertTrue(en.contains("name=\"chat_linux_tools_title\">Turn on Linux tools?<"));
        assertTrue(en.contains("name=\"chat_linux_tools_carry\">Linux tools are on. Carrying on with your request.<"));
        assertTrue("the AI still gets its own carry-on line",
                TestFiles.read("src/main/java/app/maya/LinuxToolsAsk.java")
                        .contains("Linux tools are on now. Carry on with what the user asked."));
        File res = new File("app/src/main/res");
        if (!res.isDirectory()) res = new File("src/main/res");
        File[] dirs = res.listFiles(f -> f.isDirectory() && f.getName().startsWith("values"));
        assertTrue(dirs != null && dirs.length > 1);
        for (File dir : dirs) {
            File strings = new File(dir, "strings.xml");
            if (!strings.isFile()) continue;
            String xml = TestFiles.read("src/main/res/" + dir.getName() + "/strings.xml");
            String what = slice(xml, "chat_linux_tools_what");
            String risk = slice(xml, "chat_linux_tools_risk");
            if (what == null) continue;
            assertFalse(dir.getName() + " what still names the work folder", what.contains("~/.maya/work"));
            assertFalse(dir.getName() + " risk still names the work folder", risk != null && risk.contains("~/.maya/work"));
            assertFalse(dir.getName() + " risk still names approval cards",
                    risk != null && (risk.toLowerCase().contains("approval")
                            || risk.contains("Freigabe")
                            || risk.contains("approbation")
                            || risk.contains("aprobación")
                            || risk.contains("approvazione")
                            || risk.contains("Goedkeuring")
                            || risk.contains("aprovação")
                            || risk.contains("zatwierdzenia")
                            || risk.contains("подтверждения")
                            || risk.contains("схвалення")
                            || risk.contains("الموافقة")
                            || risk.contains("मंज़ूरी")
                            || risk.contains("persetujuan")
                            || risk.contains("승인")
                            || risk.contains("स्वीकृति")
                            || risk.contains("Onay kart")
                            || risk.contains("Thẻ duyệt")
                            || risk.contains("确认卡片")
                            || risk.contains("承認カード")));
        }
    }

    private static String slice(String xml, String name) {
        String open = "name=\"" + name + "\">";
        int at = xml.indexOf(open);
        if (at < 0) return null;
        int from = at + open.length();
        int to = xml.indexOf("</string>", from);
        return to < 0 ? null : xml.substring(from, to);
    }
}
