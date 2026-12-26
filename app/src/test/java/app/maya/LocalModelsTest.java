package app.maya;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** JVM checks for local model discovery and the free-limit options (no Android calls). */
public class LocalModelsTest {
    @Test
    public void probesOnlyUsualLoopbackPorts() {
        List<String> asked = new ArrayList<>();
        LocalModels.Fetcher fake = url -> {
            asked.add(url);
            if (url.equals("http://localhost:11434/v1")) {
                return "{\"object\":\"list\",\"data\":[{\"id\":\"qwen2.5:7b\",\"object\":\"model\"}]}";
            }
            if (url.equals("http://localhost:8080/v1")) {
                return "{\"data\":[{\"id\":\"llama-3.2-3b\"},{\"id\":\"llama-3.2-3b\"}]}";
            }
            throw new java.io.IOException("refused");
        };
        List<LocalModels.Server> found = LocalModels.probeAll(fake);
        assertEquals(Arrays.asList(
                "http://localhost:11434/v1",
                "http://localhost:1234/v1",
                "http://localhost:8080/v1"), asked);
        assertEquals(2, found.size());
        assertEquals(11434, found.get(0).port);
        assertEquals("Ollama", found.get(0).preset);
        assertEquals(Arrays.asList("qwen2.5:7b"), found.get(0).models);
        assertEquals(8080, found.get(1).port);
        assertEquals("llama.cpp", found.get(1).preset);
        assertEquals(Arrays.asList("llama-3.2-3b"), found.get(1).models);
    }

    @Test
    public void onlyLoopbackUrlsAreKnownPorts() {
        assertEquals("http://localhost:11434/v1", LocalModels.serverUrl(LocalModels.OLLAMA_PORT));
        assertEquals("http://localhost:1234/v1", LocalModels.serverUrl(LocalModels.LM_STUDIO_PORT));
        assertEquals("http://localhost:8080/v1", LocalModels.serverUrl(LocalModels.LLAMA_CPP_PORT));
        assertEquals("", LocalModels.presetForPort(9999));
        assertEquals("Ollama", LocalModels.presetForPort(11434));
        assertEquals("LM Studio", LocalModels.presetForPort(1234));
        assertEquals("llama.cpp", LocalModels.presetForPort(8080));
        for (int port : LocalModels.PORTS) {
            String url = LocalModels.serverUrl(port);
            assertTrue(url.contains("localhost"));
            assertFalse(url.contains("192."));
            assertFalse(url.contains("10."));
        }
    }

    @Test
    public void parsesModelIdsAndRejectsJunk() {
        assertEquals(Arrays.asList("a", "b:c"),
                LocalModels.parseModelIds("{\"data\":[{\"id\":\"a\"},{\"id\":\"b:c\"}]}"));
        assertEquals(Arrays.asList("org/model:7b"),
                LocalModels.parseModelIds("{\"data\":[{\"id\":\"org/model:7b\"}]}"));
        assertTrue(LocalModels.parseModelIds(null).isEmpty());
        assertTrue(LocalModels.parseModelIds("not json").isEmpty());
        assertNull(LocalModels.parseServer(11434, "{\"error\":\"nope\"}"));
        assertNull(LocalModels.parseServer(11434, "{\"data\":[]}"));
        assertNotNull(LocalModels.parseServer(1234, "{\"data\":[{\"id\":\"local-model\"}]}"));
    }

    @Test
    public void summaryListsFirstModelsAndCountsTheRest() {
        assertEquals("a, b (+2)", LocalModels.modelSummary(Arrays.asList("a", "b", "c", "d"), 2));
        assertEquals("a", LocalModels.modelSummary(Arrays.asList("a"), 3));
        assertEquals("", LocalModels.modelSummary(Arrays.<String>asList(), 3));
    }

    @Test
    public void newTextLivesInMayaScreensStrings() throws Exception {
        File f = new File("app/src/main/res/values/strings_maya_screens.xml");
        if (!f.isFile()) f = new File("src/main/res/values/strings_maya_screens.xml");
        String xml = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        for (String key : new String[]{"maya_free_limit_used_up", "maya_free_limit_resets",
                "maya_free_limit_reset_unknown", "maya_free_limit_add_account", "maya_free_limit_local_heading",
                "maya_free_limit_use_local", "maya_conn_local_title", "maya_conn_local_server",
                "maya_conn_local_onphone_sub", "maya_conn_local_use_done"}) {
            assertTrue("Missing string " + key, xml.contains("name=\"" + key + "\""));
        }
    }
}
