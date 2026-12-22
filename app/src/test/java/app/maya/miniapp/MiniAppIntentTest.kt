package app.maya.miniapp

import app.maya.lite.Planner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** MA-5: a widget or mini app request is the planner's "mini app" job, and Maya's quick helper makes it. */
class MiniAppIntentTest {
    private val owner = "Build me a home-screen widget to track expenses: when I share a payment screenshot, read it and " +
        "add a row with date, time, amount, to whom and remarks, and let me add comments."

    @Test
    fun ma5_newMiniAppRequests() {
        for (t in listOf(owner, "build a widget that tracks expenses from screenshots", "Make a petrol log mini app",
            "create a habit tracker", "Can you make me an app to track my water intake?", "design a widget showing my step goal",
            "Build a widget to remind me to drink water")) assertTrue(t, MiniAppIntent.isNew(t))
        for (t in listOf("add the clock widget to my home screen", "open my fitness tracker app", "build an android app for my shop",
            "make an APK that tracks expenses", "call big friend", "what is a widget?", "Build me a small todo app")) assertFalse(t, MiniAppIntent.isNew(t))
        assertTrue(MiniAppIntent.wantsWidget(owner))
    }

    @Test
    fun ma5_editsNameAnAppMayaHas() {
        val names = listOf("Expense tracker", "Petrol log")
        assertEquals("Expense tracker", MiniAppIntent.editTarget("change my expense tracker to show weekly totals", names))
        assertEquals("Petrol log", MiniAppIntent.editTarget("Add a mileage column to my petrol log", names))
        assertNull(MiniAppIntent.editTarget("change my wallpaper", names))
        assertEquals("Expense tracker", MiniAppIntent.editTarget("fix my widget", listOf("Expense tracker")))
        assertNull(MiniAppIntent.editTarget("fix my widget", names)) // (two: which one isn't said)
        assertTrue(MiniAppIntent.applies("change my expense tracker to show weekly totals", names))
        assertFalse(MiniAppIntent.applies("change my expense tracker to show weekly totals", emptyList()))
    }

    @Test
    fun ma5_planner_classifiesAMiniApp() {
        assertEquals(Planner.Job.MINI_APP, Planner.jobOf("miniapp"))
        assertEquals(Planner.Job.MINI_APP, Planner.jobOf("mini app"))
        assertEquals(Planner.Job.MINI_APP, Planner.jobOf("widget"))
        assertEquals(Planner.Job.CODING, Planner.jobOf("coding"))
        assertEquals(Planner.Job.MINI_APP, Planner.fallback("build a widget that tracks expenses from screenshots").job)
        assertEquals(Planner.Job.MINI_APP, Planner.fallback(owner).job)
        val p = Planner.parse("{\"job\":\"miniapp\",\"entities\":{},\"gaps\":[],\"plan\":{\"steps\":[\"make_mini_app\"],\"done\":\"the widget works\"}}")!!
        assertEquals(Planner.Job.MINI_APP, p.job)
        assertTrue(Planner.SYSTEM.contains("miniapp"))
    }
}
