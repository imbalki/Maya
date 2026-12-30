package app.maya;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** OpenCode gets the user's added words between steps like Claude Code: same notes take/ack, own plugin, fallback. */
public class NotesPluginTest {
    @Test
    public void openCodePluginTakesThenAcksAndSkipsSubAgents() throws Exception {
        String js = TestFiles.read("linux/maya-opencode-notes.js");
        assertTrue(js.contains("export default"));
        assertTrue(js.contains("async setup(ctx)"));
        assertTrue(js.contains("ctx.tool.hook(\"execute.after\""));
        assertTrue(js.contains("process.env.MAYA_NOTES_URL"));
        assertTrue(js.contains("process.env.MAYA_NOTES_TOKEN"));
        assertTrue("bearer token as the hook sends it", js.contains("\"Bearer \" + ep.token"));
        assertTrue("taken first, then acknowledged before adding", js.contains("ack=") && js.contains("r.status === 204"));
        assertTrue("sub-agent sessions have a parent", js.contains("info.parentID"));
        assertTrue("a failed lookup is unknown and not cached", js.contains("return null;") && js.contains("if (sub !== false) return;"));
        assertTrue("adds to the result the model sees", js.contains("result.content"));
        assertTrue("search snippets are not a shop page", js.contains(SearchWatch.SEARCH_TEXT));
        assertTrue("first priced shop page is said at once", js.contains(SearchWatch.FIRST_LINE));
        assertTrue("first shop note instructs reading exact version and ignoring struck-out/add-on/similar",
                js.contains("exact asked version") && js.contains("struck-out (was)"));
        assertTrue("exchange is on the shop-page line", js.contains("Exchange: say only 'exchange available, up to X'"));
        assertTrue("shopping look-ups redirect shop webfetch to phone_read_shop_page",
                js.contains("function redirectShopWebfetch") && js.contains("Use phone_read_shop_page for shop pages."));
        assertTrue("page-read cap counts phone_read_shop_page", js.contains("isShopPageTool"));
        assertFalse("older OPEN_ONCE line removed", js.contains("OPEN_ONCE"));
        assertFalse("older shopFetchFailed line removed", js.contains("shopFetchFailed"));
        assertTrue("the page-read cap with one shop still stops cleanly", js.contains("shopPages < 2"));
        assertTrue("shop-page hints are only for shopping look-ups", js.contains("MAYA_SHOPPING")
                && js.contains("function shoppingLookUp()"));
        assertFalse("never writes the run's token to a file", js.contains("writeFile") || js.contains("appendFile"));
        assertFalse("silent in OpenCode's logs", js.contains("console."));
    }

    @Test
    public void pluginIsInstalledAsMayaOwnHelperAndPassedRunTokenOnly() throws Exception {
        String helper = TestFiles.read("src/main/java/app/maya/Helper.java");
        assertTrue(helper.contains("{\"linux/maya-opencode-notes.js\", \"/root/.maya/opencode-notes/index.js\""));
        String run = TestFiles.read("linux/maya-run");
        assertTrue("only configured for OpenCode 2", run.contains("[ \"$v2\" = 1 ] && [ -f \"$HOME/.maya/opencode-notes/index.js\" ]"));
        assertTrue("Maya's own directory, not the person's plugins", run.contains("noteplugin=\"$HOME/.maya/opencode-notes\""));
        assertFalse("does not touch the person's plugins folder", run.contains(".config/opencode/plugins"));
        assertTrue("same notes address and run token as Claude's hook",
                run.contains("MAYA_NOTES_URL=\"$URL/notes\" MAYA_NOTES_TOKEN=\"$TOKEN\""));
        assertTrue("shopping look-ups pass MAYA_SHOPPING", run.contains("MAYA_SHOPPING="));
        assertTrue(run.contains("{plugins:[$notes]}"));
        assertTrue(run.contains("[\"-opencode.tools\"] + (if $notes != \"\" then [$notes] else [] end)"));
        String tools = TestFiles.read("src/main/java/app/maya/Tools.java");
        assertTrue("fallback stays: Maya's phone tools still attach notes",
                tools.contains("String caller = McpServer.CALLER_CHAT.get();") && tools.contains("hub.takeNotes(caller)"));
        assertTrue("fallback stays: notes not handed over become the next message", TestFiles.read("src/main/java/app/maya/ChatHub.java")
                .contains("private void settleNotes(Sessions.Session ses, boolean handed)"));
    }
}
