package app.maya.models

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Test

/** Phone test 7, fix 6: the "Model on this phone" service that agents (OpenCode first) use with no sign-in. */
class PhoneModelProviderTest {
    @Test
    fun lm3_service_pointsAtTheBuiltInServer() {
        assertEquals("http://127.0.0.1:8773/v1", PhoneModelProvider.baseUrl())
        assertEquals("maya-local", PhoneModelProvider.ID)
    }

    @Test
    fun lm3_models_carryTheRunningModelAndItsWindow() {
        val a = JSONArray(PhoneModelProvider.modelsJson("gemma-4-e2b", "Gemma 4 E2B", 2048))
        assertEquals(1, a.length())
        val m = a.getJSONObject(0)
        assertEquals("gemma-4-e2b", m.getString("id"))
        assertEquals("Gemma 4 E2B", m.getString("name"))
        assertEquals(2048, m.getInt("window"))
    }
}
