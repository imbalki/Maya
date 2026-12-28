package app.maya;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Pure-Java rules for Maya's Advanced hub and Team screens (N11).
 * Decides which tiles show, which activity each tile opens, how the three "how they work" choices
 * map onto Buddy's team structures, and when Start the team is offered. No Android imports.
 */
final class MayaAdvancedLogic {
    private MayaAdvancedLogic() {
    }

    // ------------------------------------------------------------------ Advanced hub tiles

    enum Group { AI, PHONE, TOOLS }

    enum Tile {
        AGENTS(Group.AI, "route"),
        TEAMS(Group.AI, "team"),
        OFFLINE(Group.AI, "screen"),
        BACKGROUND(Group.PHONE, "eye"),
        BROWSER(Group.PHONE, "globe"),
        APP_RULES(Group.PHONE, "shield"),
        CONNECTED(Group.TOOLS, "plug"),
        SKILLS(Group.TOOLS, "book"),
        TERMINAL(Group.TOOLS, "term"),
        COMPUTERS(Group.TOOLS, "pc"),
        STORAGE(Group.TOOLS, "disk");

        final Group group;
        final String icon;

        Tile(Group group, String icon) {
            this.group = group;
            this.icon = icon;
        }
    }

    static final Group[] GROUPS = {Group.AI, Group.PHONE, Group.TOOLS};

    static final Tile[] TILES = Tile.values();

    /**
     * Which Maya screens exist on this branch. A missing Maya screen still shows if Buddy has a
     * matching old screen; a tile with nowhere to go is left out.
     */
    static final class Screens {
        final boolean agents, team, offline, background, browser, appRules,
                connected, skills, terminal, computers, storage;

        Screens(boolean agents, boolean team, boolean offline, boolean background, boolean browser,
                boolean appRules, boolean connected, boolean skills, boolean terminal,
                boolean computers, boolean storage) {
            this.agents = agents;
            this.team = team;
            this.offline = offline;
            this.background = background;
            this.browser = browser;
            this.appRules = appRules;
            this.connected = connected;
            this.skills = skills;
            this.terminal = terminal;
            this.computers = computers;
            this.storage = storage;
        }
    }

    /**
     * This build: Team (this piece), browser settings, connected apps, skills and storage are Maya
     * screens; the rest open Buddy's matching screens.
     */
    static final Screens BUILD = new Screens(
            false, true, false, false, true,
            false, true, true, false,
            false, true);

    /** Where a tile opens: a class name, and an optional SetupActivity page extra. */
    static final class Dest {
        final String activity;
        final String page;

        Dest(String activity, String page) {
            this.activity = activity == null ? "" : activity;
            this.page = page == null || page.isEmpty() ? null : page;
        }

        boolean canOpen() {
            return !activity.isEmpty();
        }
    }

    static Dest dest(Tile tile, Screens screens) {
        if (tile == null) return new Dest("", null);
        Screens s = screens == null ? BUILD : screens;
        switch (tile) {
            case AGENTS:
                return s.agents ? maya("app.maya.MayaAgentsActivity") : buddy("app.maya.SetupActivity", "agents");
            case TEAMS:
                return s.team ? maya("app.maya.MayaTeamActivity") : buddy("app.maya.ChatActivity", null);
            case OFFLINE:
                return s.offline ? maya("app.maya.MayaOfflineModelsActivity") : buddy("app.maya.OnPhoneActivity", null);
            case BACKGROUND:
                return s.background ? maya("app.maya.MayaBackgroundActivity") : buddy("app.maya.BackgroundActivity", null);
            case BROWSER:
                return s.browser ? maya("app.maya.MayaBrowserSettingsActivity") : buddy("app.maya.SetupActivity", "background");
            case APP_RULES:
                return s.appRules ? maya("app.maya.MayaAppRulesActivity") : buddy("app.maya.AppPermissionsActivity", null);
            case CONNECTED:
                return s.connected ? maya("app.maya.MayaConnectedActivity") : buddy("app.maya.McpServersActivity", null);
            case SKILLS:
                return s.skills ? maya("app.maya.MayaSkillsActivity") : buddy("app.maya.SkillsActivity", null);
            case TERMINAL:
                return s.terminal ? maya("app.maya.MayaTerminalActivity") : buddy("app.maya.TerminalActivity", null);
            case COMPUTERS:
                return s.computers ? maya("app.maya.MayaComputersActivity") : buddy("app.maya.OtherDevicesActivity", null);
            case STORAGE:
                return s.storage ? maya("app.maya.MayaStorageActivity") : buddy("app.maya.StorageActivity", null);
            default:
                return new Dest("", null);
        }
    }

    private static Dest maya(String cls) {
        return new Dest(cls, null);
    }

    private static Dest buddy(String cls, String page) {
        return new Dest(cls, page);
    }

    static List<Tile> tilesIn(Group group, Screens screens) {
        List<Tile> out = new ArrayList<>();
        if (group == null) return out;
        for (Tile t : TILES) {
            if (t.group == group && dest(t, screens).canOpen()) out.add(t);
        }
        return out;
    }

    /**
     * Tile columns for the current text size: three at normal size, two at large and one at
     * 200%, so labels such as "Connected apps" never get cut off. Pure Java for the JVM test.
     */
    static int tileColumns(float effectiveScale) {
        if (effectiveScale > 1.4f) return 1;
        if (effectiveScale > 1.05f) return 2;
        return 3;
    }

    static int groupLabelRes(Group group) {
        if (group == Group.PHONE) return R.string.maya_adv_group_phone;
        if (group == Group.TOOLS) return R.string.maya_adv_group_tools;
        return R.string.maya_adv_group_ai;
    }

    static int tileLabelRes(Tile tile) {
        if (tile == null) return R.string.maya_adv_title;
        switch (tile) {
            case AGENTS: return R.string.maya_adv_tile_agents;
            case TEAMS: return R.string.maya_adv_tile_teams;
            case OFFLINE: return R.string.maya_adv_tile_offline;
            case BACKGROUND: return R.string.maya_adv_tile_background;
            case BROWSER: return R.string.maya_adv_tile_browser;
            case APP_RULES: return R.string.maya_adv_tile_app_rules;
            case CONNECTED: return R.string.maya_adv_tile_connected;
            case SKILLS: return R.string.maya_adv_tile_skills;
            case TERMINAL: return R.string.maya_adv_tile_terminal;
            case COMPUTERS: return R.string.maya_adv_tile_computers;
            case STORAGE: return R.string.maya_adv_tile_storage;
            default: return R.string.maya_adv_title;
        }
    }

    // ------------------------------------------------------------------ Team: how they work

    /**
     * The three choices on the approved Team screen. Buddy also has {@link Team#DOERS}; that shape
     * stays available in Buddy's own sheet and is not offered here.
     */
    enum Shape { SPLIT, PIPE, CHECK }

    static final Shape[] SHAPES = {Shape.SPLIT, Shape.PIPE, Shape.CHECK};

    static String structureOf(Shape shape) {
        if (shape == Shape.SPLIT) return Team.LEAD;
        if (shape == Shape.CHECK) return Team.CHECK;
        return Team.PIPE;
    }

    /** Null when the structure is not one of the three Team-screen choices (including {@link Team#DOERS}). */
    static Shape shapeOf(String structure) {
        if (Team.LEAD.equals(structure)) return Shape.SPLIT;
        if (Team.PIPE.equals(structure)) return Shape.PIPE;
        if (Team.CHECK.equals(structure)) return Shape.CHECK;
        return null;
    }

    static Shape parseShape(String name, Shape fallback) {
        if (name != null) {
            for (Shape s : SHAPES) if (s.name().equals(name)) return s;
        }
        return fallback == null ? Shape.SPLIT : fallback;
    }

    static int shapeTitleRes(Shape shape) {
        if (shape == Shape.PIPE) return R.string.maya_team_pipe;
        if (shape == Shape.CHECK) return R.string.maya_team_check;
        return R.string.maya_team_split;
    }

    static int shapeSubRes(Shape shape) {
        if (shape == Shape.PIPE) return R.string.maya_team_pipe_sub;
        if (shape == Shape.CHECK) return R.string.maya_team_check_sub;
        return R.string.maya_team_split_sub;
    }

    /**
     * Changing the shape replaces Buddy's preset members unless the person already edited them
     * (same rule as {@link TeamUi}'s keepMembers).
     */
    static boolean replacePresetMembers(boolean membersTouched) {
        return !membersTouched;
    }

    static boolean startEnabled(int memberCount) {
        return memberCount > 0;
    }

    /** The line under a disabled Start button, or 0 when Start is enabled. */
    static int startHintRes(int memberCount) {
        return startEnabled(memberCount) ? 0 : R.string.maya_team_start_need_helper;
    }

    /**
     * A new chat is used when there is no current chat, the current chat is a member chat, or a
     * team is already on. An idle current chat is reused so Start turns the team on there.
     */
    static boolean needsNewChat(boolean hasCurrent, boolean isMemberChat, boolean teamAlreadyOn) {
        return !hasCurrent || isMemberChat || teamAlreadyOn;
    }

    /**
     * The agent that leads the team on the Team screen. A reused chat keeps its own agent; a new
     * chat uses the default agent. A copied existing team on the current chat is shown with that
     * chat's own agent.
     */
    static String teamAgent(boolean hasCurrent, boolean isMemberChat, boolean teamAlreadyOn,
                            boolean existingTeamOnChat, String chatBackend, String defaultBackend) {
        boolean reuseChat = hasCurrent && !isMemberChat
                && (existingTeamOnChat || !needsNewChat(true, isMemberChat, teamAlreadyOn));
        String pick = reuseChat ? chatBackend : defaultBackend;
        if (pick == null || pick.trim().isEmpty()) pick = defaultBackend;
        if (pick == null || pick.trim().isEmpty()) pick = chatBackend;
        return pick == null ? "" : pick.trim();
    }

    // ------------------------------------------------------------------ Team: helpers list

    static final class HelperRow {
        final boolean leader;
        final String id;
        final String name;
        final String goal;
        final int colorIndex;

        HelperRow(boolean leader, String id, String name, String goal, int colorIndex) {
            this.leader = leader;
            this.id = id == null ? "" : id;
            this.name = name == null ? "" : name;
            this.goal = goal == null ? "" : goal;
            this.colorIndex = colorIndex;
        }
    }

    static final class MemberView {
        final String id;
        final String name;
        final String goal;
        final int color;

        MemberView(String id, String name, String goal, int color) {
            this.id = id == null ? "" : id;
            this.name = name == null ? "" : name;
            this.goal = goal == null ? "" : goal;
            this.color = color;
        }
    }

    /** Leader first, then the members in team order. */
    static List<HelperRow> helperRows(String leaderName, String leaderGoal, List<MemberView> members) {
        List<HelperRow> out = new ArrayList<>();
        out.add(new HelperRow(true, Team.LEADER,
                leaderName == null || leaderName.trim().isEmpty() ? "Leader" : leaderName.trim(),
                leaderGoal == null ? "" : leaderGoal, -1));
        if (members != null) {
            for (MemberView m : members) {
                if (m == null) continue;
                out.add(new HelperRow(false, m.id, m.name, m.goal, m.color));
            }
        }
        return Collections.unmodifiableList(out);
    }

    static boolean nameTaken(String name, String selfId, List<MemberView> members) {
        String n = name == null ? "" : name.trim();
        if (n.isEmpty() || members == null) return false;
        String self = selfId == null ? "" : selfId;
        for (MemberView m : members) {
            if (m == null) continue;
            if (self.equals(m.id)) continue;
            if (n.equalsIgnoreCase(m.name == null ? "" : m.name.trim())) return true;
        }
        return false;
    }

    static String trimmedName(String name) {
        return name == null ? "" : name.trim();
    }

    static boolean canSaveHelper(String name, String selfId, List<MemberView> members) {
        String n = trimmedName(name);
        return !n.isEmpty() && !nameTaken(n, selfId, members);
    }

    static String initial(String name) {
        String n = trimmedName(name);
        if (n.isEmpty()) return "?";
        int cp = n.codePointAt(0);
        return new String(Character.toChars(cp)).toUpperCase(Locale.ROOT);
    }

    static List<MemberView> membersOf(Team team) {
        if (team == null) return Collections.emptyList();
        List<MemberView> out = new ArrayList<>();
        for (Team.Member m : team.members) {
            out.add(new MemberView(m.id, m.name, m.goal, m.color));
        }
        return out;
    }
}
