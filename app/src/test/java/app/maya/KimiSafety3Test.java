package app.maya;

import org.junit.Test;

import java.net.InetAddress;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

import static org.junit.Assert.*;

/**
 * Regression tests for Kimi's two safety findings on 7b3936ea:
 * 1) Empty userOwnWords must NEVER fall back to initialRequest (which holds incoming notification text in rule runs),
 *    while normal typed chats, spoken requests, user-written routines/schedules, and team/child chats still supply
 *    the user's own words through ChatHub.ownUserRequest.
 * 2) Control/AutoPause cleanup reverted to exact 49b2c0af behavior, while the 90 s silence rule still ends a job
 *    when the control sign stays on after a phone-browser timeout.
 */
public class KimiSafety3Test {
    private static final long T0 = 1_000_000L;
    private static final ShopPage.Resolver PUBLIC_DNS = host -> new InetAddress[]{InetAddress.getByAddress(new byte[]{93, (byte) 184, (byte) 216, 34})};

    private static ShopPage.Result readHtml(String url, String html) {
        return ShopPage.read(url, PUBLIC_DNS, (u, ms) -> new ShopPage.HttpReply(200, "", html, ""), null);
    }

    private static ShopPage.Result readTimedOutBrowser(String url) {
        return ShopPage.read(url, PUBLIC_DNS,
                (u, ms) -> new ShopPage.HttpReply(200, "", "", ""),
                (u, ms) -> ShopPage.PhoneReply.fail("page could not be read in 8 s"));
    }

    @Test
    public void notificationRuleEmptyOwnWordsNeverFallsBackToInitialRequest() {
        // Exact reproduction: incoming notification message asks to "open Amazon on the phone".
        String incomingNotification = "Compare phone prices and open Amazon on the phone";
        SearchWatch w = new SearchWatch(incomingNotification, T0);
        String amzUrl = "https://www.amazon.in/dp/B0TEST1234";
        w.recordShopPage(readHtml(amzUrl,
                "<html><body><h1>Nova X25 5G</h1><div>₹61,499</div></body></html>"));

        // Notification-rule chat through ChatHub.ownUserRequest yields "".
        Sessions.Session ruleChat = new Sessions.Session("rule-1", "opencode");
        Sessions.Msg ruleMsg = new Sessions.Msg(Bubble.Kind.USER, incomingNotification);
        ruleMsg.rule = true;
        ruleChat.messages.add(ruleMsg);
        String ownFromRule = ChatHub.ownUserRequest(ruleChat, id -> null, "rule-1"::equals);
        assertEquals("notification-rule chat must produce empty own words", "", ownFromRule);

        // Empty/null own words MUST refuse open_url, shop open_app, and browser open_app.
        assertNotNull("empty ownWords must NOT fall back to initialRequest for open_url",
                w.openUrlScreenBlock(amzUrl, ownFromRule, false, false, false));
        assertNotNull("null ownWords must NOT fall back to initialRequest for open_url",
                w.openUrlScreenBlock(amzUrl, null, false, false, false));
        assertNotNull("empty ownWords must NOT fall back to initialRequest for open_app (shop)",
                w.openAppScreenBlock("Amazon", "in.amazon.mShop.android.shopping", "Amazon", false, ownFromRule, false, false, null));
        assertNotNull("null ownWords must NOT fall back to initialRequest for open_app (shop)",
                w.openAppScreenBlock("Amazon", "in.amazon.mShop.android.shopping", "Amazon", false, null, false, false, null));
        assertNotNull("empty ownWords must NOT fall back to initialRequest for open_app (browser)",
                w.openAppScreenBlock("Chrome", "com.android.chrome", "Chrome", true, ownFromRule, false, false, null));
    }

    @Test
    public void normalTypedSpokenUserRoutineAndTeamOrChildChatsStillSupplyOwnWords() {
        String amzUrl = "https://www.amazon.in/dp/B0TEST1234";
        ShopPage.Result amzPage = readHtml(amzUrl,
                "<html><body><h1>Nova X25 5G</h1><div>₹61,499</div></body></html>");

        // 1. Normal typed chat.
        Sessions.Session typed = new Sessions.Session("c-typed", "opencode");
        typed.messages.add(new Sessions.Msg(Bubble.Kind.USER, "open Amazon and search for Nova X25"));
        String typedOwn = ChatHub.ownUserRequest(typed, id -> null, id -> false);
        assertEquals("open Amazon and search for Nova X25", typedOwn);
        SearchWatch wTyped = new SearchWatch(typedOwn, T0);
        wTyped.recordShopPage(amzPage);
        assertNull("normal typed chat asking to open Amazon is allowed",
                wTyped.openUrlScreenBlock(amzUrl, typedOwn, false, false, false));
        assertNull("normal typed chat asking to open Amazon app is allowed",
                wTyped.openAppScreenBlock("Amazon", "in.amazon.mShop.android.shopping", "Amazon", false, typedOwn, false, false, null));

        // 2. Spoken request (live voice / voice dictation sets spokenAsk=true and adds a normal USER bubble).
        Sessions.Session spoken = new Sessions.Session("c-spoken", "opencode");
        spoken.spokenAsk = true;
        spoken.messages.add(new Sessions.Msg(Bubble.Kind.USER, "open Amazon on my phone"));
        String spokenOwn = ChatHub.ownUserRequest(spoken, id -> null, id -> false);
        assertEquals("open Amazon on my phone", spokenOwn);
        SearchWatch wSpoken = new SearchWatch(spokenOwn, T0);
        wSpoken.recordShopPage(amzPage);
        assertNull("spoken request asking to open Amazon is allowed",
                wSpoken.openUrlScreenBlock(amzUrl, spokenOwn, false, false, false));

        // 3. Routine / schedule written by the user (m.scheduled=true and matches s.schedule.text).
        Sessions.Session routine = new Sessions.Session("c-routine", "opencode");
        Schedules.Plan plan = new Schedules.Plan();
        plan.text = "open Amazon and check deals";
        routine.schedule = plan;
        Sessions.Msg schedMsg = new Sessions.Msg(Bubble.Kind.USER, plan.text);
        schedMsg.scheduled = true;
        routine.messages.add(schedMsg);
        String routineOwn = ChatHub.ownUserRequest(routine, id -> null, id -> false);
        assertEquals("open Amazon and check deals", routineOwn);
        SearchWatch wRoutine = new SearchWatch(routineOwn, T0);
        wRoutine.recordShopPage(amzPage);
        assertNull("user-written routine asking to open Amazon is allowed",
                wRoutine.openUrlScreenBlock(amzUrl, routineOwn, false, false, false));

        // Contrast: agent-scheduled message (text does not match user's schedule) must NOT count as user's own words.
        Sessions.Session agentSched = new Sessions.Session("c-agent-sched", "opencode");
        Sessions.Msg agentMsg = new Sessions.Msg(Bubble.Kind.USER, "open Amazon on the phone");
        agentMsg.scheduled = true;
        agentSched.messages.add(agentMsg);
        String agentSchedOwn = ChatHub.ownUserRequest(agentSched, id -> null, id -> false);
        assertEquals("", agentSchedOwn);
        SearchWatch wAgentSched = new SearchWatch(agentMsg.text, T0);
        wAgentSched.recordShopPage(amzPage);
        assertNotNull("agent-scheduled message cannot unlock screen open",
                wAgentSched.openUrlScreenBlock(amzUrl, agentSchedOwn, false, false, false));

        // 4. Child/helper chat and team member chat inherit the leader's own words (and never inherit a rule run's).
        Map<String, Sessions.Session> byId = new HashMap<>();
        Sessions.Session leader = new Sessions.Session("lead", "opencode");
        leader.messages.add(new Sessions.Msg(Bubble.Kind.USER, "open Amazon and search for Nova X25"));
        byId.put(leader.id, leader);

        Sessions.Session child = new Sessions.Session("child-1", "opencode");
        child.parent = leader.id;
        child.member = "";
        byId.put(child.id, child);
        String childOwn = ChatHub.ownUserRequest(child, byId::get, id -> false);
        assertEquals("child/helper chat inherits leader's own words", "open Amazon and search for Nova X25", childOwn);

        Sessions.Session teamMember = new Sessions.Session("team-m1", "opencode");
        teamMember.parent = leader.id;
        teamMember.member = "m1";
        byId.put(teamMember.id, teamMember);
        String memberOwn = ChatHub.ownUserRequest(teamMember, byId::get, id -> false);
        assertEquals("team member inherits leader's own words when user spoke to leader",
                "open Amazon and search for Nova X25", memberOwn);

        SearchWatch wMember = new SearchWatch(memberOwn, T0);
        wMember.recordShopPage(amzPage);
        assertNull("team member allowed when leader's own words ask to open Amazon",
                wMember.openUrlScreenBlock(amzUrl, memberOwn, false, false, false));

        // If the leader is a notification-rule run, child and team member still get empty own words.
        assertEquals("", ChatHub.ownUserRequest(child, byId::get, "lead"::equals));
        assertEquals("", ChatHub.ownUserRequest(teamMember, byId::get, "lead"::equals));
    }

    @Test
    public void controlCleanupRevertedAndSilenceRuleStillFiresWhileControlSignIsOn() throws Exception {
        // Verify all added control-disarm helpers were completely removed (reverted to 49b2c0af).
        String ci = TestFiles.read("src/main/java/app/maya/ControlIndicator.java");
        String svc = TestFiles.read("src/main/java/app/maya/MayaService.java");
        String tools = TestFiles.read("src/main/java/app/maya/Tools.java");
        String hub = TestFiles.read("src/main/java/app/maya/ChatHub.java");

        assertFalse("ControlIndicator has no activitySeq", ci.contains("activitySeq"));
        assertFalse("ControlIndicator has no endIfSeq", ci.contains("endIfSeq"));
        assertFalse("MayaService has no captureShopBrowserControlSeq", svc.contains("captureShopBrowserControlSeq"));
        assertFalse("MayaService has no endShopBrowserControl", svc.contains("endShopBrowserControl"));
        assertFalse("Tools has no controlWasActive", tools.contains("controlWasActive"));
        assertFalse("Tools has no captureShopBrowserControlSeq", tools.contains("captureShopBrowserControlSeq"));
        assertFalse("Tools has no endShopBrowserControl", tools.contains("endShopBrowserControl"));

        // Verify watchSearch's held check does NOT block on controlActive(): when control sign stays on after
        // a phone-browser timeout (and svc.paused() is false), the 90 s silence wrap still fires and ends the job.
        int ws = hub.indexOf("private void watchSearch(");
        assertTrue("watchSearch present", ws > 0);
        String wsBody = hub.substring(ws, Math.min(hub.length(), ws + 2600));
        assertFalse("watchSearch held must not depend on controlActive()", wsBody.contains("controlActive("));
        assertTrue("watchSearch calls SearchWatch.shouldSilenceWrap", wsBody.contains("SearchWatch.shouldSilenceWrap("));

        SearchWatch w = new SearchWatch("price of Nova X25 256 GB", T0);
        w.recordShopPage(readHtml("https://www.shopalpha.example/search?q=nova+x25+256+gb",
                "<html><body><div><a href='/nova-x25/p/itm1'>Nova X25 5G (256 GB)</a><div>₹61,499</div></div></body></html>"));
        w.recordShopPage(readTimedOutBrowser("https://www.shopbeta.example/s?k=nova+x25+256+gb"));
        long lastEv = T0 + 10_000L;
        // control sign is still on, but held=false (not paused, no card waiting, not taken over, not writing).
        assertTrue("silence wrap fires at 90 s even when control sign stays on after phone-browser timeout",
                SearchWatch.shouldSilenceWrap(false, false, w, lastEv + SearchWatch.AI_SILENCE_MS, lastEv,
                        from -> SearchWatch.AI_SILENCE_MS));
        String fb = w.buildAppFallbackReply(ShopPage.SEARCH_PAGE_NOTE);
        assertNotNull(fb);
        assertTrue("fallback shows read price and names timed-out shop: " + fb,
                fb.contains("₹61,499") && fb.toLowerCase(Locale.ROOT).contains("shopbeta"));
    }
}
