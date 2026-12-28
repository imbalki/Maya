package app.maya;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Pure-Java wiring shared by the Build 2 join (Buddy's screens + finished Maya screens).
 * Keeps the bottom bar order/targets and the old-to-Maya screen pair table in one place so the
 * app and its JVM tests check the exact same definitions. No Android imports.
 */
final class MayaJoin {
    private MayaJoin() {
    }

    /** Bottom bar index that leaves every item inactive (used by All settings and Live sessions). */
    static final int NAV_NONE = -1;
    static final int NAV_HOME = 0;
    static final int NAV_ACTIVITY = 1;
    static final int NAV_YOU = 2;

    /** The running count badge sits on Activity (index 1). */
    static final int BADGE_INDEX = NAV_ACTIVITY;

    enum BarTab { HOME, ACTIVITY, YOU }

    static final class BarItem {
        final BarTab tab;
        final int index;
        final String targetClass;
        final boolean showsRunningBadge;

        BarItem(BarTab tab, int index, String targetClass, boolean showsRunningBadge) {
            this.tab = tab;
            this.index = index;
            this.targetClass = targetClass;
            this.showsRunningBadge = showsRunningBadge;
        }
    }

    /** Home (MayaHomeActivity), Activity (MayaActivityActivity), You (MayaYouActivity). */
    static final List<BarItem> BAR_ITEMS = Collections.unmodifiableList(Arrays.asList(
            new BarItem(BarTab.HOME, NAV_HOME, "app.maya.MayaHomeActivity", false),
            new BarItem(BarTab.ACTIVITY, NAV_ACTIVITY, "app.maya.MayaActivityActivity", true),
            new BarItem(BarTab.YOU, NAV_YOU, "app.maya.MayaYouActivity", false)
    ));

    /** Active bar item for a screen class name; secondary Buddy screens show none active so every tap works. */
    static int activeForScreen(String className) {
        if ("app.maya.MayaHomeActivity".equals(className)) return NAV_HOME;
        if ("app.maya.MayaActivityActivity".equals(className)
                || "app.maya.MayaActivityEmptyActivity".equals(className)) {
            return NAV_ACTIVITY;
        }
        if ("app.maya.MayaYouActivity".equals(className)) return NAV_YOU;
        return NAV_NONE;
    }

    /** One comparison row for an old Buddy screen/section and its Maya replacement (Decision 3). */
    static final class ScreenPair {
        final String key;
        final String oldScreen;
        final String mayaScreen;
        final boolean routeToMaya;
        final String reason;

        ScreenPair(String key, String oldScreen, String mayaScreen, boolean routeToMaya, String reason) {
            this.key = key;
            this.oldScreen = oldScreen;
            this.mayaScreen = mayaScreen;
            this.routeToMaya = routeToMaya;
            this.reason = reason;
        }

        String targetScreen() {
            return routeToMaya && mayaScreen != null && !mayaScreen.isEmpty() ? mayaScreen : oldScreen;
        }
    }

    /**
     * Verified old-to-Maya pair table. Old links move to Maya only when the Maya screen covers
     * everything the old one does; otherwise the old link stays.
     */
    static final List<ScreenPair> PAIRS = Collections.unmodifiableList(Arrays.asList(
            new ScreenPair("storage", "app.maya.StorageActivity", "app.maya.MayaStorageActivity", false,
                    "Old Storage has per-chat breakdown, chatSheet/deleteChatSheet, and deleting individual backups/models/projects/agents."),
            new ScreenPair("browser_settings", "app.maya.SetupActivity#browser", "app.maya.MayaBrowserSettingsActivity", false,
                    "Embedded inside SetupActivity's background page alongside automation settings; kept in All settings while Open browser routes to MayaBrowserLiveActivity."),
            new ScreenPair("browser_live", "app.maya.BrowserActivity", "app.maya.MayaBrowserLiveActivity", true,
                    "MayaBrowserLiveActivity covers live frames, tap, scroll, back, address bar, typing, JS dialogs and marks, plus FLAG_SECURE, protected controls and download confirmation."),
            new ScreenPair("search", "app.maya.SearchActivity", "app.maya.MayaSearchActivity", false,
                    "Old Search highlights matches, shows snippet/match count/archived tag, and jumps directly to the matching message in ChatActivity."),
            new ScreenPair("transcript", "app.maya.TranscriptActivity", "app.maya.MayaTranscriptActivity", false,
                    "Different job: old Transcript reads a non-Maya CLI session file and can adopt it into Maya."),
            new ScreenPair("task_and_watch", "app.maya.StepsActivity", "app.maya.MayaTaskActivity", false,
                    "Old StepsActivity groups every past run with elapsed time, context tokens and full-screen screenshot zoom; MonitorActivity has terminal, outside sessions and process kill."),
            new ScreenPair("check", "app.maya.CheckActivity", "app.maya.MayaCheckActivity", true,
                    "Already routed via AndroidManifest.xml activity-alias to MayaCheckActivity (subclass of CheckActivity)."),
            new ScreenPair("look", "app.maya.SetupActivity#appearance", "app.maya.MayaLookActivity", false,
                    "Old Appearance sets Buddy Theme accent/surface and custom Birdie face picture/GIF; MayaLookActivity sets only MayaLook mode/text size/light colour."),
            new ScreenPair("backup", "app.maya.BackupActivity", "", false,
                    "No MayaBackupActivity exists; MayaAboutActivity and MayaStorageActivity already open BackupActivity."),
            new ScreenPair("onboarding", "app.maya.OnboardingActivity", "app.maya.MayaFirstRunActivity", true,
                    "AndroidManifest.xml aliases .OnboardingActivity to MayaFirstRunActivity, so every old link opens the Maya first-run guide."),
            new ScreenPair("brain", "app.maya.SetupActivity#agents", "app.maya.MayaBrainActivity", true,
                    "MayaBrainActivity shows what new chats use and routes to MayaModelsActivity, MayaAccountsActivity for own account and signed-in accounts, SetupActivity#agents under More AI settings and OnPhoneActivity; What only Buddy's page offers stays under More AI settings."),
            new ScreenPair("accounts", "app.maya.AddConnectionActivity", "app.maya.MayaAccountsActivity", true,
                    "The manifest alias .AddConnectionActivity opens MayaAccountsActivity (AI accounts): sign-in, keys and accounts first; Buddy's full Add a way to connect stays behind More providers and Paste a key instead. Links asking for an old tab still open it."),
            new ScreenPair("account", "app.maya.ConnectionActivity", "app.maya.MayaAccountActivity", true,
                    "The manifest alias .ConnectionActivity opens MayaAccountActivity (account detail): state, usage, use for new tasks and sign out; Buddy's full service screen stays behind Model and more settings."),
            new ScreenPair("models", "app.maya.SetupActivity#agents#models", "app.maya.MayaModelsActivity", true,
                    "MayaModelsActivity lists real models from Models, FreeModels and Providers, with filters, search, real prices/context/release and Buddy's exact default write only on a tap; a paid model asks first."),
            new ScreenPair("free_busy", "app.maya.ChatActivity#free_limit", "app.maya.MayaFreeBusyActivity", true,
                    "MayaFreeBusyActivity shows the same free-busy choices (try later, own account, another free model) and reuses FreeLimitCard/FreeModels logic; ChatActivity's inline card is unchanged.")
    ));

    static ScreenPair pair(String key) {
        for (ScreenPair p : PAIRS) {
            if (p.key.equals(key)) return p;
        }
        return null;
    }

    /** Setup's agents step, once the agents are signed in: only a person who picked OpenRouter still needs its key. */
    static boolean agentsStepDone(boolean openCode, boolean openRouterPicked, boolean openRouterSaved) {
        return !openCode || !openRouterPicked || openRouterSaved;
    }

    /**
     * Setup step 3 wording: only agents that require an account/sign-in show the "sign in once" sentence.
     * OpenCode's free AI and local model mode need no account; OpenCode with OpenRouter needs a key/sign-in.
     */
    static boolean agentNeedsSignIn(String agents, boolean localSetup, boolean openRouterPicked) {
        if ("opencode".equals(agents)) return openRouterPicked && !localSetup;
        return true;
    }

    /** Bottom bar geometry (dp), kept in sync with Ui.bottomNav's normal horizontal pill. */
    static final float NAV_OUTER_PAD_DP = 16f;
    static final float NAV_INNER_PAD_DP = 6f;
    static final float NAV_ITEM_GAP_DP = 4f;
    static final float NAV_ITEM_PAD_DP = 8f;
    static final float NAV_ICON_DP = 28f;
    static final float NAV_LABEL_GAP_DP = 6f;
    static final float NAV_BADGE_EXTRA_DP = 24f;

    /** The running badge's height (dp): 18 as designed, taller when large text needs it, so digits are never cut. */
    static float badgeHeightDp(float textHeightDp) {
        return Math.max(18f, (float) Math.ceil(textHeightDp));
    }

    /** Stacked tab's icon box: wide enough that a wider badge still covers only the icon's corner (44 as designed). */
    static float badgeBoxWidthDp(float badgeWidthDp) {
        return Math.max(44f, 2f * (badgeWidthDp + 4f));
    }

    /** Stacked tab's icon box: tall enough for the badge (26 as designed). */
    static float badgeBoxHeightDp(float badgeHeightDp) {
        return Math.max(26f, badgeHeightDp + 8f);
    }

    /** Available width (dp) inside Ui.bottomNav's horizontal pill for all tabs combined. */
    static float bottomNavInnerWidthDp(float screenWidthDp) {
        int n = BAR_ITEMS.size();
        float barWidth = screenWidthDp - 2f * NAV_OUTER_PAD_DP;
        return barWidth - 2f * NAV_INNER_PAD_DP - (n - 1) * NAV_ITEM_GAP_DP;
    }

    /** Measured horizontal width (dp) a single tab needs in the side-by-side layout. */
    static float bottomNavItemWidthDp(float labelWidthDp, float badgeExtraDp) {
        return 2f * NAV_ITEM_PAD_DP + NAV_ICON_DP + NAV_LABEL_GAP_DP + labelWidthDp + badgeExtraDp;
    }

    /**
     * True only when Ui.bottomNav's measured side-by-side labels (plus icon, padding, and any badge
     * on its tab) do not fit in the pill width and must stack icon over label to avoid truncation.
     */
    static boolean stackBottomNav(float screenWidthDp, float[] labelWidthsDp, float badgeExtraDp) {
        float inner = bottomNavInnerWidthDp(screenWidthDp);
        float total = 0f;
        int n = Math.min(BAR_ITEMS.size(), labelWidthsDp.length);
        for (int i = 0; i < n; i++) {
            float extra = BAR_ITEMS.get(i).showsRunningBadge ? badgeExtraDp : 0f;
            total += bottomNavItemWidthDp(labelWidthsDp[i], extra);
        }
        return total > inner;
    }

    /**
     * True when every tab fits within an equal third of the horizontal pill (keeping the exact
     * original 0dp + weight=1 layout). When false while {@link #stackBottomNav} is also false,
     * Ui.bottomNav uses wrap_content + weight=1 so the wider tab (e.g. Activity with badge) gets
     * the room it needs while staying side-by-side.
     */
    static boolean bottomNavEqualThirds(float screenWidthDp, float[] labelWidthsDp, float badgeExtraDp) {
        float third = bottomNavInnerWidthDp(screenWidthDp) / BAR_ITEMS.size();
        int n = Math.min(BAR_ITEMS.size(), labelWidthsDp.length);
        for (int i = 0; i < n; i++) {
            float extra = BAR_ITEMS.get(i).showsRunningBadge ? badgeExtraDp : 0f;
            if (bottomNavItemWidthDp(labelWidthsDp[i], extra) > third) return false;
        }
        return true;
    }

    static boolean routeToMaya(String key) {
        ScreenPair p = pair(key);
        return p != null && p.routeToMaya;
    }
}
