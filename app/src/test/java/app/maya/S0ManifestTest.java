package app.maya;

import org.junit.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.io.File;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import javax.xml.parsers.DocumentBuilderFactory;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** Source-level checks that CI can prove for S0's declarations and activity-alias routing. */
public class S0ManifestTest {
    private static final String ANDROID = "http://schemas.android.com/apk/res/android";

    private static Document manifest() throws Exception {
        File file = new File("src/main/AndroidManifest.xml");
        if (!file.isFile()) file = new File("app/src/main/AndroidManifest.xml");
        assertTrue("AndroidManifest.xml not found from " + new File(".").getAbsolutePath(), file.isFile());
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        factory.setExpandEntityReferences(false);
        return factory.newDocumentBuilder().parse(file);
    }

    @Test
    public void v1PermissionsAreDeclaredButReadHistoryPermissionsAreNot() throws Exception {
        NodeList nodes = manifest().getElementsByTagName("uses-permission");
        Set<String> permissions = new HashSet<>();
        for (int i = 0; i < nodes.getLength(); i++) {
            permissions.add(((Element) nodes.item(i)).getAttributeNS(ANDROID, "name"));
        }
        assertTrue(permissions.contains("android.permission.READ_CONTACTS"));
        assertTrue(permissions.contains("android.permission.CALL_PHONE"));
        assertTrue(permissions.contains("android.permission.SEND_SMS"));
        assertFalse(permissions.contains("android.permission.READ_CALL_LOG"));
        assertFalse(permissions.contains("android.permission.READ_SMS"));
    }

    @Test
    public void oldCheckNameIsAnAliasToTheMayaSubclass() throws Exception {
        Document doc = manifest();
        Map<String, String> activities = new HashMap<>();
        NodeList activityNodes = doc.getElementsByTagName("activity");
        for (int i = 0; i < activityNodes.getLength(); i++) {
            Element activity = (Element) activityNodes.item(i);
            activities.put(activity.getAttributeNS(ANDROID, "name"), activity.getAttributeNS(ANDROID, "exported"));
        }
        assertTrue(activities.containsKey(".MayaCheckActivity"));
        assertFalse("The old name must be an alias, not a second activity", activities.containsKey(".CheckActivity"));
        assertEquals(CheckActivity.class, MayaCheckActivity.class.getSuperclass());

        NodeList aliases = doc.getElementsByTagName("activity-alias");
        boolean found = false;
        for (int i = 0; i < aliases.getLength(); i++) {
            Element alias = (Element) aliases.item(i);
            if (!".CheckActivity".equals(alias.getAttributeNS(ANDROID, "name"))) continue;
            found = true;
            assertEquals(".MayaCheckActivity", alias.getAttributeNS(ANDROID, "targetActivity"));
            assertEquals("false", alias.getAttributeNS(ANDROID, "exported"));
        }
        assertTrue("CheckActivity alias missing", found);
        assertFalse(activities.containsKey(".MayaSettingsActivity"));
        assertFalse(activities.containsKey(".SavedChoicesActivity"));
        assertFalse(activities.containsKey(".ProvidersActivity"));
    }
}
