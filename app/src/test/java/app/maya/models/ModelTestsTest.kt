package app.maya.models

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** LM-5: test results per model, and the card's line. */
class ModelTestsTest {
    @get:Rule
    val tmp = TemporaryFolder()
    private val gib = 1024L * 1024 * 1024
    private val narzo = (3.6 * gib).toLong()

    @Test
    fun lm5_storesAndReadsBack() {
        val store = ModelTestStore(File(tmp.root, "t/tests.json"))
        val r = ModelTestRecord("bonsai", "RMX2193", narzo, 3.25, 900L * 1024 * 1024, 12.5, true, atMillis = 1000)
        store.add(r)
        assertEquals(listOf(r), ModelTestStore(File(tmp.root, "t/tests.json")).forModel("bonsai"))
    }

    @Test
    fun lm5_badgePerRamSize_newestWins() {
        val store = ModelTestStore(File(tmp.root, "tests.json"))
        assertNull(store.badge("bonsai", narzo))
        store.add(ModelTestRecord("bonsai", "RMX2193", narzo, 1.0, 800L * 1024 * 1024, 10.0, false, "closed by Android", atMillis = 1))
        assertEquals("Didn't work on a 4 GB phone: closed by Android", store.badge("bonsai", 4L * gib))
        store.add(ModelTestRecord("bonsai", "RMX2193", narzo, 3.25, 900L * 1024 * 1024, 10.0, true, atMillis = 2))
        assertEquals("Tested on a 4 GB phone: 3.3 tokens a second, 900 MB memory", store.badge("bonsai", narzo))
        assertNull("an 8 GB phone has no result yet", store.badge("bonsai", 8L * gib))
        assertNull(store.badge("other", narzo))
    }

    @Test
    fun lm5_ramClassRoundsUp() {
        assertEquals(4, ModelTestRecord.ramClassGb((3.6 * gib).toLong()))
        assertEquals(4, ModelTestRecord.ramClassGb(4L * gib))
        assertEquals(6, ModelTestRecord.ramClassGb((5.5 * gib).toLong()))
    }

    @Test
    fun lm5_keepsTheLastRunsOnly() {
        val store = ModelTestStore(File(tmp.root, "tests.json"))
        repeat(ModelTestStore.MAX + 5) { store.add(ModelTestRecord("m$it", "d", narzo, 1.0, 1, 1.0, true, atMillis = it.toLong())) }
        val all = store.all()
        assertEquals(ModelTestStore.MAX, all.size)
        assertEquals("m5", all.first().modelId)
    }
}
