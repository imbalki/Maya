package app.maya;

/** Models offered per agent. "" means the agent's own default. */
final class Models {
    /**
     * Each agent's own models as the agent itself reported them (the helper's ping): rows {id, name, effort levels
     * ("low,high", "" when it has none or didn't say)}, "" (its default) first. Nothing is built in: a model that
     * comes out tomorrow shows up as soon as the agent knows it.
     */
    private static final java.util.Map<String, String[][]> live = new java.util.concurrent.ConcurrentHashMap<>();
    private static final String[][] NONE = {{"", "Default", ""}};
    /** The model Claude Code's own default is right now (an id), "" until it has said. */
    private static volatile String claudeDefault = "";

    private Models() {
    }

    /** OpenCode's own price list for its models ("opencode/<id>" → costs nothing), as far as its catalogue names them. */
    private static volatile java.util.Map<String, Boolean> zenFree = new java.util.HashMap<>();
    private static volatile long zenStamp = -1;
    private static final java.util.concurrent.atomic.AtomicBoolean zenReading = new java.util.concurrent.atomic.AtomicBoolean();

    /**
     * One of OpenCode's own models that costs nothing: by the price in OpenCode's catalogue where it names the model
     * (both prices 0), else by its name (Big Pickle, "…-free"). A model the catalogue prices is never free by name alone.
     */
    static boolean freeZen(String id) {
        if (id == null || !id.startsWith("opencode/")) return false;
        Boolean listed = zenFree.get(id);
        return listed != null ? listed : id.equals("opencode/big-pickle") || id.endsWith("-free");
    }

    /**
     * Reads the prices from OpenCode's catalogue in Maya's Linux (~/.cache/opencode/models.json, several MB) on a thread
     * of its own, again whenever the file changed. Clears the cached map if the file disappears or cannot be read.
     */
    static void zenPrices(android.content.Context c) {
        if (!zenReading.compareAndSet(false, true)) return;
        final android.content.Context app = c.getApplicationContext();
        new Thread(() -> {
            java.util.Map<String, Boolean> out = new java.util.HashMap<>();
            try {
                FreeModels.refreshCatalogue(app);
                java.io.File f = new java.io.File(Linux.root(app), "root/.cache/opencode/models.json");
                if (!f.isFile() || !f.canRead()) {
                    zenFree = new java.util.HashMap<>();
                    zenStamp = -1;
                    return;
                }
                long stamp = f.lastModified() ^ f.length();
                if (stamp == zenStamp && !zenFree.isEmpty()) return;
                try (android.util.JsonReader r = new android.util.JsonReader(new java.io.InputStreamReader(
                        new java.io.FileInputStream(f), java.nio.charset.StandardCharsets.UTF_8))) {
                    r.beginObject();
                    while (r.hasNext()) {
                        if (!"opencode".equals(r.nextName())) { r.skipValue(); continue; }
                        r.beginObject();
                        while (r.hasNext()) {
                            if (!"models".equals(r.nextName())) { r.skipValue(); continue; }
                            r.beginObject();
                            while (r.hasNext()) {
                                String id = r.nextName();
                                Double in = null, outP = null;
                                r.beginObject();
                                while (r.hasNext()) {
                                    if (!"cost".equals(r.nextName()) || r.peek() != android.util.JsonToken.BEGIN_OBJECT) { r.skipValue(); continue; }
                                    r.beginObject();
                                    while (r.hasNext()) {
                                        String k = r.nextName();
                                        if (r.peek() != android.util.JsonToken.NUMBER) r.skipValue();
                                        else if ("input".equals(k)) in = r.nextDouble();
                                        else if ("output".equals(k)) outP = r.nextDouble();
                                        else r.skipValue();
                                    }
                                    r.endObject();
                                }
                                r.endObject();
                                if (in != null && outP != null) out.put("opencode/" + id, in == 0 && outP == 0);
                            }
                            r.endObject();
                        }
                        r.endObject();
                    }
                    zenFree = out;
                    zenStamp = stamp;
                }
            } catch (Exception | OutOfMemoryError e) {
                zenFree = new java.util.HashMap<>();
                zenStamp = -1;
            } finally {
                zenReading.set(false);
            }
        }, "zen-prices").start();
    }

    private static long refreshedAt;

    /** An agent's own list as it came, unsorted: {id, name}, without the Default entry. Empty when none came. */
    static java.util.List<String[]> listed(String backend) {
        java.util.List<String[]> out = new java.util.ArrayList<>();
        String[][] m = live.get(key(backend));
        if (m != null) for (int i = 1; i < m.length; i++) if (m[i] != null && m[i][0] != null && !m[i][0].isEmpty()) out.add(m[i]);
        return out;
    }

    /** The agents' lists are asked for again at the next look (an agent was updated: its list may have changed). */
    static void lookAgain() {
        refreshedAt = 0;
    }

    /** Re-reads the agents' model lists (new free OpenCode models appear often) when the picker opens, at most every
     *  10 minutes; the helper's answer updates the lists. The services' lists too. */
    static void refresh(android.content.Context c) {
        refresh(c, null);
    }

    /** Re-reads the agents' model lists (new free OpenCode models appear often) when the picker opens, at most every
     *  10 minutes; the helper's answer updates the lists. Runs outside PingBook's 35 s deadline so it never holds up
     *  a free-AI check. The services' lists too. */
    static void refresh(android.content.Context c, Runnable changed) {
        Providers.refresh(c, changed);
        long now = System.currentTimeMillis();
        if (now - refreshedAt < 600_000 || !Linux.installed(c)) return;
        refreshedAt = now;
        if (!FULL_PING_RUNNING.compareAndSet(false, true)) return;
        final android.content.Context app = c.getApplicationContext();
        try {
            Helper.run(app, code -> FULL_PING_RUNNING.set(false), "ping");
        } catch (Exception ignored) {
            FULL_PING_RUNNING.set(false);
        }
    }

    private static final java.util.concurrent.atomic.AtomicBoolean FULL_PING_RUNNING =
            new java.util.concurrent.atomic.AtomicBoolean();
    private static final FreeModels.OpencodeListGuard OPENCODE_GUARD = new FreeModels.OpencodeListGuard();
    private static volatile long opencodeListOkAt;
    private static volatile boolean opencodeUpdating;
    private static volatile android.content.Context pingApp;
    private static final java.util.concurrent.ScheduledExecutorService PING_TIMER =
            java.util.concurrent.Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "maya-ping-deadline");
                t.setDaemon(true);
                return t;
            });
    private static final java.util.Map<String, Linux.ProcessHolder> PING_HOLDERS =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.Map<String, Long> PING_EPOCHS =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static final FreeModels.SendGate.Scheduler PING_SCHEDULER = new FreeModels.SendGate.Scheduler() {
        @Override
        public Object schedule(long delayMs, Runnable task) {
            return PING_TIMER.schedule(task, delayMs, java.util.concurrent.TimeUnit.MILLISECONDS);
        }

        @Override
        public void cancel(Object handle) {
            if (handle instanceof java.util.concurrent.ScheduledFuture) {
                ((java.util.concurrent.ScheduledFuture<?>) handle).cancel(false);
            }
        }
    };
    /** The pings asked for and the one in flight: bounded deadline, single lock, callbacks outside lock. */
    private static final FreeModels.PingBook PINGS = new FreeModels.PingBook(
            FreeModels.PING_DEADLINE_MS, PING_SCHEDULER, Models::startPing, Models::onPingTimeout);

    /** Resets OpenCode's sequence guard after Linux is installed again with a fresh home directory. */
    static void resetOpencodeGuard() {
        OPENCODE_GUARD.reset();
        opencodeUpdating = false;
        opencodeListOkAt = 0L;
        FreeModels.onLiveListResult(false);
    }

    /**
     * Called by MayaService on {@code maya_opencode_pong}: updates only OpenCode's model list (when not older than
     * an already-observed query and not from before a Linux reinstall), records whether OpenCode is updating, and
     * completes the matching PingBook request.
     */
    static boolean handleOpencodePong(android.content.Context c, String omJson, boolean ocOk,
                                      boolean hasNonEmptyList, boolean ocUpdating, long ocSeq, String requestId) {
        // (a full ping that started later and answered first makes this list the older one of two just fetched: it is
        //  not written over the newer one, but this check was asked and answered now, so it counts. A query started
        //  before a Linux reinstall reset is rejected so it cannot raise lastSeq or trust the old list.)
        final Long qEpoch = requestId == null ? null : PING_EPOCHS.get(requestId);
        final boolean staleEpoch = qEpoch != null && qEpoch != OPENCODE_GUARD.epoch();
        final boolean trustedOk = !staleEpoch && hasNonEmptyList && !ocUpdating;
        return PINGS.pong(requestId, trustedOk, () -> {
            final Long removedEpoch = requestId == null ? null : PING_EPOCHS.remove(requestId);
            if (staleEpoch || (removedEpoch != null && removedEpoch != OPENCODE_GUARD.epoch())) {
                opencodeUpdating = false;
                opencodeListOkAt = 0L;
                FreeModels.onLiveListResult(false);
                return;
            }
            final long epochToCheck = removedEpoch != null ? removedEpoch : OPENCODE_GUARD.epoch();
            if (OPENCODE_GUARD.acceptQuick(epochToCheck, ocSeq, ocOk) && omJson != null && c != null) {
                Prefs.setOpencodeModels(c, omJson);
                set("opencode", omJson);
            }
            opencodeUpdating = ocUpdating;
            opencodeListOkAt = trustedOk ? System.currentTimeMillis() : 0L;
            FreeModels.onLiveListResult(trustedOk);
        });
    }

    /**
     * Called by MayaService on a full {@code maya_pong}: updates the picker's cached OpenCode list only when newer
     * than any already-observed query. Never touches PingBook and never makes an untrusted list trusted.
     */
    static boolean handleFullPingOpencode(android.content.Context c, String omJson, boolean ocOk, long ocSeq) {
        if (!OPENCODE_GUARD.acceptFullPing(ocSeq, ocOk)) return false;
        if (omJson != null && c != null) {
            Prefs.setOpencodeModels(c, omJson);
            set("opencode", omJson);
        }
        return true;
    }

    /** True when the last quick OpenCode check saw OpenCode being updated (npm_settled returned false). */
    static boolean opencodeUpdating() {
        return opencodeUpdating;
    }

    /**
     * Legacy helper entry point kept for compatibility: routes through {@link #PINGS} without overwriting lists.
     */
    static void notifyOpencodePong(boolean hasNonEmptyList, String requestId) {
        if (!PINGS.pong(requestId, hasNonEmptyList)) return;
        opencodeUpdating = false;
        opencodeListOkAt = hasNonEmptyList ? System.currentTimeMillis() : 0L;
        FreeModels.onLiveListResult(hasNonEmptyList);
    }

    /** Timestamp when OpenCode last reported a non-empty live model list (0 if empty/failed/never). */
    static long opencodeListOkAt() {
        return opencodeListOkAt;
    }

    /**
     * Unthrottled quick OpenCode-only refresh for free-AI checks (bypasses the 10-minute picker throttle).
     * Waits for {@code maya_opencode_pong} within {@link FreeModels#PING_DEADLINE_MS} (35 s).
     */
    static void refreshNow(android.content.Context c, Runnable onDone) {
        refreshNow(c, onDone == null ? null : ok -> onDone.run());
    }

    /** Unthrottled quick OpenCode-only refresh reporting whether a fresh non-empty list arrived. */
    static void refreshNow(android.content.Context c, java.util.function.Consumer<Boolean> onDone) {
        if (c == null || !Linux.installed(c)) {
            opencodeUpdating = false;
            opencodeListOkAt = 0L;
            FreeModels.onLiveListResult(false); // (no list came: nothing free may be decided on the old one)
            if (onDone != null) onDone.accept(false);
            return;
        }
        ping(c, onDone);
    }

    /** One quick OpenCode ping at a time, each with an id the helper echoes back. */
    private static void ping(android.content.Context c, java.util.function.Consumer<Boolean> onDone) {
        pingApp = c.getApplicationContext();
        PINGS.add(onDone);
    }

    private static void startPing(final FreeModels.PingBook.Request r) {
        final android.content.Context app = pingApp;
        if (r == null || app == null) {
            PINGS.ended(r);
            return;
        }
        final Linux.ProcessHolder holder = new Linux.ProcessHolder();
        PING_HOLDERS.put(r.id, holder);
        PING_EPOCHS.put(r.id, OPENCODE_GUARD.epoch());
        try {
            Helper.run(app, holder, code -> new Thread(() -> {
                PING_HOLDERS.remove(r.id);
                // Brief grace so an already-in-flight maya_opencode_pong event on MayaService finishes first.
                try {
                    Thread.sleep(500L);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
                if (!PINGS.ended(r)) return; // (it was answered by its own pong or timed out)
                PING_EPOCHS.remove(r.id);
                opencodeUpdating = false;
                opencodeListOkAt = 0L;
                FreeModels.onLiveListResult(false); // (the helper ended without answering: the list check failed)
            }, "maya-pong-grace").start(), "ping-opencode", r.id);
        } catch (Exception ignored) {
            PING_HOLDERS.remove(r.id);
            PING_EPOCHS.remove(r.id);
            if (PINGS.ended(r)) {
                opencodeUpdating = false;
                opencodeListOkAt = 0L;
                FreeModels.onLiveListResult(false);
            }
        }
    }

    /** Deadline reached: stop the hung helper process off the timer thread and mark the list untrusted. */
    private static void onPingTimeout(final FreeModels.PingBook.Request r) {
        if (r != null) PING_EPOCHS.remove(r.id);
        opencodeUpdating = false;
        opencodeListOkAt = 0L;
        FreeModels.onLiveListResult(false);
        final Linux.ProcessHolder holder = r == null ? null : PING_HOLDERS.remove(r.id);
        if (holder != null) {
            new Thread(holder::cancelAndKill, "maya-ping-kill").start();
        }
    }

    private static String key(String backend) {
        return "codex".equals(backend) || "opencode".equals(backend) || "agy".equals(backend) || "grok".equals(backend)
                || "copilot".equals(backend) || "pi".equals(backend) || "vibe".equals(backend) || "muse".equals(backend)
                || "hermes".equals(backend)
                ? backend : "claude";
    }

    /** The agent's own models (its plan's, or OpenCode's), "" (its default) first; only that until it has reported. */
    static String[][] forBackend(String backend) {
        String[][] l = live.get(key(backend));
        return withDefault(l != null ? l : NONE);
    }

    /** Does the agent's own list have this model? */
    static boolean has(String backend, String id) {
        return row(backend, id) != null;
    }

    /** A real model id of this agent, as an example for the "other" field ("…" until it has reported). */
    static String example(String backend) {
        String[][] l = live.get(key(backend));
        return l != null && l.length > 1 ? l[1][0] : "…";
    }

    /** The row of a model in the agent's list; a dated id ("claude-opus-5-5-20261001") finds its undated row. */
    private static String[] row(String backend, String id) {
        String[][] l = live.get(key(backend));
        if (l == null || id == null || id.isEmpty()) return null;
        for (String[] m : l) if (m[0].equals(id)) return m;
        String[] best = null; // the longest match: "claude-opus-5-5-2026…" is Opus 5.5's, not Opus 5's
        for (String[] m : l)
            if (!m[0].isEmpty() && id.startsWith(m[0] + "-") && (best == null || m[0].length() > best[0].length())) best = m;
        return best;
    }

    /**
     * Everything a model picker offers for this agent: Default, its plan's models (when it's signed in to a plan, or
     * OpenCode's own), then each service saved in Maya that it can use, under the service's name: rows {id, name}, a heading
     * {null, service name}. Service models are "@service/model".
     */
    static java.util.List<String[]> options(String backend, boolean services) {
        java.util.List<String[]> out = new java.util.ArrayList<>();
        String[][] own = forBackend(backend);
        // (Claude Code, Codex and Pi can be there for the services alone: then they have no models of their own)
        boolean plan = !("claude".equals(backend) || "codex".equals(backend) || "pi".equals(backend)
                || "hermes".equals(backend))
                || SetupState.ownModels(MayaApp.context(), backend);
        boolean byProvider = "pi".equals(backend) || "hermes".equals(backend) || "opencode".equals(backend);
        java.util.List<Providers.P> svcs = services ? Providers.forAgent(backend) : new java.util.ArrayList<>();
        // the agent's own models under the sign-in they come from, where services' models follow (Pi's and OpenCode's
        // under each of theirs, below)
        String own1 = byProvider || svcs.isEmpty() ? null : signIn(backend);
        java.util.Set<String> ids = new java.util.HashSet<>();
        for (String[] m : own) ids.add(m[0]);
        // Pi's and OpenCode's models are "provider/model": in a group per provider, under its sign-in (Claude, GitHub
        // Copilot…) or OpenCode's free models
        java.util.Map<String, java.util.List<String[]>> groups = new java.util.LinkedHashMap<>();
        for (String[] m : own) {
            if (!m[0].isEmpty() && !plan) continue;
            // a dated copy of a model that's there undated ("…-4-5-20251001" next to "…-4-5") says nothing new
            if (m[0].matches(".*-\\d{8}") && ids.contains(m[0].replaceAll("-\\d{8}$", ""))) continue;
            int slash = byProvider ? m[0].indexOf('/') : -1;
            if (slash > 0) {
                String provider = m[0].substring(0, slash), id = m[0].substring(slash + 1);
                String name = m[1] == null || m[1].isEmpty() || m[1].equals(m[0]) || m[1].equals(id) ? readable(id)
                        : m[1].startsWith(provider + "/") ? m[1].substring(slash + 1) : m[1];
                groups.computeIfAbsent(provider, k -> new java.util.ArrayList<>()).add(new String[]{m[0], name, m.length > 2 ? m[2] : ""});
                continue;
            }
            if (!m[0].isEmpty() && own1 != null) {
                out.add(new String[]{null, MayaApp.str(R.string.models_pi_group, own1)});
                own1 = null;
            }
            // (an agent that names its models by their ids: a name people read)
            out.add(!m[0].isEmpty() && m[0].equals(m[1]) && m[0].matches("[a-z][a-z0-9.-]+")
                    ? new String[]{m[0], readable(m[0]), m.length > 2 ? m[2] : ""} : m);
        }
        for (java.util.Map.Entry<String, java.util.List<String[]>> g : groups.entrySet()) {
            String provider = g.getKey();
            java.util.List<String[]> l = g.getValue();
            l.sort(Models::newestFirst);
            // (OpenCode's own models: its free ones; once an OpenCode account is signed in, Zen's billed to it are
            // there too, under their own heading, so a free one never reads as billed. OpenCode Go's: through the
            // account or a key, so its name alone)
            if ("opencode".equals(provider) && Prefs.opencodeAccount(MayaApp.context())) {
                zenPrices(MayaApp.context());
                java.util.List<String[]> free = new java.util.ArrayList<>(), billed = new java.util.ArrayList<>();
                for (String[] m : l) (freeZen(m[0]) ? free : billed).add(m);
                if (!free.isEmpty()) out.add(new String[]{null, MayaApp.str(R.string.models_opencode_free)});
                out.addAll(free);
                if (!billed.isEmpty()) out.add(new String[]{null, MayaApp.str(R.string.models_opencode_zen)});
                out.addAll(billed);
                continue;
            }
            out.add(new String[]{null, "opencode".equals(provider) ? MayaApp.str(R.string.models_opencode_free)
                    : "opencode-go".equals(provider) ? Account.piName(provider)
                    : MayaApp.str(R.string.models_pi_group, Account.piName(provider))});
            out.addAll(l);
        }
        if (!services) return out;
        for (Providers.P p : svcs) {
            org.json.JSONArray models = p.offered();
            if (models.length() == 0) continue;
            out.add(new String[]{null, p.name});
            for (int i = 0; i < models.length(); i++) {
                org.json.JSONObject m = models.optJSONObject(i);
                out.add(new String[]{Providers.ref(p, m.optString("id")), m.optString("name")});
            }
        }
        return out;
    }

    /**
     * Every chat model the agent's services list, for Maya's Models screen. Same shape as {@link #options}: the
     * agent's own models, then each service and all its chat models ("@service/model"), including models hidden by a
     * saved short list. Buddy's own pickers keep calling {@link #options}.
     */
    static java.util.List<String[]> optionsForMaya(String backend) {
        java.util.List<String[]> out = new java.util.ArrayList<>(options(backend, false));
        for (Providers.P p : Providers.forAgent(backend)) {
            if (p.models.length() == 0) continue;
            java.util.List<String> chat = Providers.chatModels(p.models);
            if (chat.isEmpty()) continue;
            java.util.Set<String> ids = new java.util.HashSet<>(chat);
            out.add(new String[]{null, p.name});
            for (int i = 0; i < p.models.length(); i++) {
                org.json.JSONObject m = p.models.optJSONObject(i);
                if (m == null) continue;
                String id = m.optString("id");
                if (id == null || !ids.contains(id)) continue;
                String name = m.optString("name");
                out.add(new String[]{Providers.ref(p, id), name == null || name.trim().isEmpty() ? id : name});
            }
        }
        return out;
    }

    /**
     * A model id as people write it: Claude's as the app names them ("Opus 4.5", see pretty), others word by word
     * ("gpt-5.6-luna" → "GPT-5.6 Luna", "claude-haiku-4.5" → "Haiku 4.5").
     */
    static String readable(String id) {
        String p = pretty(id.replaceAll("^(claude-[a-z]+-\\d{1,2})\\.(\\d{1,2})", "$1-$2"));
        if (!p.equals(id.replaceAll("^(claude-[a-z]+-\\d{1,2})\\.(\\d{1,2})", "$1-$2"))) return p;
        String[] t = id.split("-");
        StringBuilder b = new StringBuilder();
        String prev = "";
        for (String w : t) {
            if (w.isEmpty() || w.matches("\\d{8}")) continue; // (a date)
            boolean num = w.matches("\\d+(\\.\\d+)*");
            if (num && prev.matches("\\d+")) b.append('.').append(w);
            else {
                if (b.length() > 0) b.append(num && prev.equalsIgnoreCase("gpt") ? "-" : " ");
                b.append(w.equalsIgnoreCase("gpt") ? "GPT" : w.matches("[a-z]\\d.*") ? w // (o3, o4-mini…)
                        : Character.toUpperCase(w.charAt(0)) + w.substring(1));
            }
            prev = w;
        }
        return b.length() == 0 ? id : b.toString();
    }

    /** Within a family the newest first ("Opus 5.5" before "Opus 4.8"), families by name. */
    private static int newestFirst(String[] a, String[] b) {
        String fa = a[1].replaceAll("[\\s-]*\\d.*$", ""), fb = b[1].replaceAll("[\\s-]*\\d.*$", "");
        int c = fa.compareToIgnoreCase(fb);
        if (c != 0) return c;
        double va = version(a[1]), vb = version(b[1]);
        return va != vb ? Double.compare(vb, va) : a[1].compareToIgnoreCase(b[1]);
    }

    private static double version(String name) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d+)(?:\\.(\\d+))?").matcher(name);
        if (!m.find()) return -1;
        // (as numbers that can't overflow: a provider's model may be named "foo-3000000000")
        return Double.parseDouble(m.group(1)) * 1000 + (m.group(2) == null ? 0 : Double.parseDouble(m.group(2)));
    }

    /** The account an agent's own models come with, as people know it. */
    private static String signIn(String backend) {
        switch (backend) {
            case "codex": return "ChatGPT";
            case "copilot": return "GitHub Copilot";
            case "grok": return "Grok";
            case "agy": return "Google";
            case "vibe": return "Mistral";
            case "muse": return "Meta";
            default: return "Claude";
        }
    }

    /**
     * What a chat on Default uses with this agent, as the user set it (Settings → Chats on Default): "" (the agent's
     * own default), one of the agent's own models, or "@service/model".
     */
    static String agentDefault(String backend) {
        String d = Prefs.agentDefault(MayaApp.context(), backend);
        if (d.isEmpty()) return serviceOnly(backend);
        if (!d.startsWith("@")) return d; // one of the agent's own models (issue #20)
        Providers.P p = Providers.of(d);
        if (p == null || p.off || !p.fits(backend)) return serviceOnly(backend); // gone, or switched off for now
        String m = Providers.model(d);
        if (m.isEmpty()) return Providers.ref(p, p.defaultModel());
        if (p.openRouter()) {
            java.util.List<String> chat = Providers.chatModels(p.offered());
            String fixed = OpenRouterModels.repairSavedDefault(m, p.modelInfo(m), p.picked, p.model,
                    p.modelInfo(p.model), p.offered(), chat);
            if (!fixed.equals(m)) {
                Prefs.setAgentDefault(MayaApp.context(), backend, Providers.ref(p, fixed));
                m = fixed;
            }
        }
        return Providers.ref(p, m);
    }

    /**
     * Pi (and Hermes) with no provider of its own is there for the services alone and has no default to fall back on: its chats on
     * Default use the first service it can, rather than start with no model at all. "" for Pi with a provider, and
     * for the other agents: Claude Code and Codex without a plan can still have a key of their own, which their own
     * default runs on.
     */
    private static String serviceOnly(String backend) {
        if (!"pi".equals(backend) && !"hermes".equals(backend)) return "";
        android.content.Context c = MayaApp.context();
        if (!SetupState.signedIn(c, backend) || SetupState.ownModels(c, backend)) return "";
        java.util.List<Providers.P> can = Providers.forAgent(backend);
        return can.isEmpty() ? "" : Providers.ref(can.get(0), can.get(0).defaultModel());
    }

    /** The chat's model as it will run: the one picked, or the agent's default. */
    static String effective(Sessions.Session s) {
        return s.model.isEmpty() ? agentDefault(s.backend) : s.model;
    }

    /** A service model's context size in tokens as its service said, or 0 when not known. */
    static long window(String ref) {
        Providers.P p = Providers.of(ref);
        org.json.JSONObject m = p == null ? null : p.modelInfo(Providers.model(ref));
        return m == null ? 0 : m.optLong("window");
    }

    /** The line under a model in the pickers: its id (or what Default means), with its context size when known. */
    static String detail(String backend, String id, String defaultHint) {
        String line = detailLine(backend, id, defaultHint);
        String tags = marks(id);
        String price = priceLineFor(backend, id);
        if (!tags.isEmpty()) line += " · " + tags;
        if (!price.isEmpty()) line += " · " + price;
        return line;
    }

    /** The first line under a model: its id (or Default's meaning) and context size, without the capability marks. */
    static String detailLine(String backend, String id, String defaultHint) {
        if (id.isEmpty()) return defaultHint;
        long w = window(id);
        Providers.P p = Providers.of(id);
        String shown = p != null ? Providers.model(id) : id;
        return w > 0 ? shown + " · " + MayaApp.str(R.string.models_context, tokens(w)) : shown;
    }

    /** The capability marks under a service model, shown on their own line so they aren't cut off. */
    static String marks(String id) {
        if (id == null || id.isEmpty()) return "";
        Providers.P p = Providers.of(id);
        return p == null ? "" : tags(p.modelInfo(Providers.model(id)));
    }

    /** Plain marks for a service model: seeing pictures, using tools and data retention when the service says. */
    static String tags(org.json.JSONObject m) {
        if (!OpenRouterModels.hasCapabilityInfo(m)) return "";
        StringBuilder b = new StringBuilder();
        b.append(MayaApp.str(OpenRouterModels.seesPictures(m) ? R.string.maya_model_sees_pictures
                : R.string.maya_model_no_pictures));
        b.append(" · ").append(MayaApp.str(OpenRouterModels.usesTools(m) ? R.string.maya_model_uses_tools
                : R.string.maya_model_no_tools));
        if (m.optBoolean("keepsData")) b.append(" · ").append(MayaApp.str(R.string.maya_model_keeps_data));
        return b.toString();
    }

    /** Price line for a picker row; the Default row ("") shows the price of the agent's saved OpenRouter default. */
    static String priceLineFor(String backend, String id) {
        if (id != null && !id.isEmpty()) return priceLine(id);
        if (backend == null || backend.isEmpty()) return "";
        return priceLine(agentDefault(backend));
    }

    /** The price line under a service model: Free, its listed price in plain words, or just Paid when unknown. */
    static String priceLine(String id) {
        if (id == null || id.isEmpty()) return "";
        Providers.P p = Providers.of(id);
        if (p == null) return "";
        org.json.JSONObject m = p.modelInfo(Providers.model(id));
        if (m == null || !m.has("free")) return "";
        if (m.optBoolean("free")) return MayaApp.str(R.string.maya_model_free);
        String[] amounts = OpenRouterModels.priceAmounts(m);
        if (amounts == null) return MayaApp.str(R.string.maya_model_paid);
        return MayaApp.str(R.string.maya_model_price, amounts[0], amounts[1]);
    }

    /** 1048576 → "1M", 200000 → "200K", 8104 → "8.1K". */
    static String tokens(long n) {
        if (n >= 1_000_000) return trim(String.format(java.util.Locale.ROOT, "%.1f", n / 1_000_000.0)) + "M";
        if (n >= 10_000) return Math.round(n / 1000.0) + "K";
        if (n >= 1000) return trim(String.format(java.util.Locale.ROOT, "%.1f", n / 1000.0)) + "K";
        return String.valueOf(n);
    }

    private static String trim(String s) {
        return s.endsWith(".0") ? s.substring(0, s.length() - 2) : s;
    }

    /** How full the chat's context is (percent), or -1 when its agent hasn't said. */
    static int contextPercent(Sessions.Session s) {
        if (s.ctxWindow <= 0 || s.ctxUsed <= 0) return -1;
        return (int) Math.min(100, Math.round(s.ctxUsed * 100.0 / s.ctxWindow));
    }

    /** A copy of a list with its "" row (the agent's default) labeled in the user's language; the lists keep "Default". */
    private static String[][] withDefault(String[][] list) {
        String[][] m = list.clone();
        for (int i = 0; i < m.length; i++) if (m[i][0].isEmpty()) m[i] = new String[]{"", MayaApp.str(R.string.models_default)};
        return m;
    }

    /** The agent is signed out: the models it listed go. */
    static void clear(String backend) {
        live.remove(key(backend));
    }

    /** An agent's model list as it reported it: JSON [[id, name, efforts?], …]. For OpenCode, an empty or broken list clears the cached list so stale models are never trusted. */
    static void set(String backend, String json) {
        String k = key(backend);
        try {
            org.json.JSONArray a = new org.json.JSONArray(json);
            if (a.length() == 0) {
                if ("opencode".equals(k)) live.remove(k);
                return;
            }
            String[][] m = new String[a.length() + 1][];
            m[0] = NONE[0];
            for (int i = 0; i < a.length(); i++) {
                org.json.JSONArray e = a.getJSONArray(i);
                m[i + 1] = new String[]{e.getString(0), e.getString(1), e.optString(2, "")};
            }
            String[][] was = live.put(k, m);
            if ("opencode".equals(k) && MayaApp.context() != null) {
                FreeModels.refreshCatalogueAsync(MayaApp.context(), null);
            }
            // (a list that changed is told: a chat's picker and the line after an update show it at once)
            if (was == null || !java.util.Arrays.deepEquals(was, m)) Account.changedNow();
        } catch (Exception ignored) {
            if ("opencode".equals(k)) live.remove(k);
        }
    }

    /** What Claude Code's default model is right now (an id from its own list). */
    static void setClaudeDefault(String id) {
        if (id != null && !id.isEmpty()) claudeDefault = id;
    }

    /**
     * Effort levels the chat's agent accepts ([value, label]; "" is the agent's default), or null if Maya can't set it.
     * A service model that lists its levels (DeepSeek: low, high, max) keeps only those, besides Auto.
     */
    static String[][] efforts(Sessions.Session s) {
        String ref = effective(s);
        Providers.P p = Providers.of(ref);
        java.util.List<String> levels;
        if (p != null) {
            // a service's model: what the agent accepts at all, less what the service says the model lacks
            levels = agentEfforts(s.backend);
            org.json.JSONObject m = p.modelInfo(Providers.model(ref));
            org.json.JSONArray e = m == null ? null : m.optJSONArray("efforts");
            if (e != null && e.length() > 0) {
                java.util.Set<String> has = new java.util.HashSet<>();
                for (int j = 0; j < e.length(); j++) has.add(e.optString(j));
                levels.retainAll(has);
            }
        } else {
            // the agent's own: the chat's model, or the one its default is (as far as it has said)
            String id = !ref.isEmpty() ? ref : !s.actualModel.isEmpty() ? s.actualModel : defaultId(s.backend);
            String[] row = row(s.backend, id);
            levels = row != null ? split(row[2]) : agentEfforts(s.backend);
        }
        if (levels.isEmpty()) return null;
        String[][] out = new String[levels.size() + 1][];
        out[0] = new String[]{"", MayaApp.str(R.string.models_effort_auto)};
        for (int i = 0; i < levels.size(); i++) out[i + 1] = new String[]{levels.get(i), effortLabel(levels.get(i))};
        return out;
    }

    /** The agent's default model, where known: Claude Code says which; the others list theirs first. */
    private static String defaultId(String backend) {
        if ("claude".equals(key(backend)) && !claudeDefault.isEmpty()) return claudeDefault;
        String[][] l = live.get(key(backend));
        return l != null && l.length > 1 ? l[1][0] : "";
    }

    /** Every effort level any of the agent's models reported, in the agent's order (none: Maya can't set it). */
    private static java.util.List<String> agentEfforts(String backend) {
        java.util.List<String> out = new java.util.ArrayList<>();
        String[][] l = live.get(key(backend));
        if (l != null) for (String[] m : l) for (String e : split(m[2])) if (!out.contains(e)) out.add(e);
        return out;
    }

    private static java.util.List<String> split(String levels) {
        java.util.List<String> out = new java.util.ArrayList<>();
        for (String e : levels.split(",")) if (!e.isEmpty()) out.add(e);
        return out;
    }

    /** A level's name: translated for the ones Maya knows, the agent's own word for a new one ("ultra" → "Ultra"). */
    private static String effortLabel(String e) {
        switch (e) {
            case "low": return MayaApp.str(R.string.models_effort_low);
            case "medium": return MayaApp.str(R.string.models_effort_medium);
            case "high": return MayaApp.str(R.string.models_effort_high);
            case "xhigh": return MayaApp.str(R.string.models_effort_xhigh);
            case "max": return MayaApp.str(R.string.models_effort_max);
            default: return Character.toUpperCase(e.charAt(0)) + e.substring(1);
        }
    }

    /** "agent · model · effort" for a chat's chip. */
    static String summary(Sessions.Session s) {
        int ctx = contextPercent(s); // only once it matters: past half full
        return s.brainName() + " · " + shownModel(s)
                + (s.effort.isEmpty() ? "" : " · " + MayaApp.str(R.string.models_chip_effort, s.effort))
                + (ctx >= 50 ? " · " + MayaApp.str(R.string.models_chip_context, ctx) : "");
    }

    /** "model · effort" for the chip in a chat's message box: the agent's name is in the title and the box's hint. */
    static String chip(Sessions.Session s) {
        // a chat on Auto (issue #32): "Auto · OpenCode · Big Pickle", or that it waits for a free agent
        if (Auto.applies(MayaApp.context(), s)) return Auto.chip(MayaApp.context(), s);
        int ctx = contextPercent(s);
        return shownModel(s) + (s.effort.isEmpty() ? "" : " · " + MayaApp.str(R.string.models_chip_effort, s.effort))
                + (ctx >= 50 ? " · " + MayaApp.str(R.string.models_chip_context, ctx) : "");
    }

    /** The service the chat's model comes from (its name), or null for the agent's own. */
    static String via(Sessions.Session s) {
        Providers.P p = Providers.of(effective(s));
        return p == null ? null : p.name;
    }

    /** The chat's model for display: the one picked, or what "Default" really is when the agent told us. */
    static String shownModel(Sessions.Session s) {
        String eff = effective(s);
        Providers.P p = Providers.of(eff);
        if (p != null) return MayaApp.str(R.string.models_via, serviceModelName(p, Providers.model(eff)), p.name);
        if (!eff.isEmpty()) return label(s.backend, eff); // the chat's pick, or the user's default for the agent
        if (!s.actualModel.isEmpty()) return MayaApp.str(R.string.models_name_default, nameOf(s.backend, s.actualModel));
        return MayaApp.str(R.string.models_default_model);
    }

    private static String serviceModelName(Providers.P p, String model) {
        org.json.JSONObject m = p.modelInfo(model);
        return m == null || m.optString("name").isEmpty() ? model : m.optString("name");
    }

    /** What "Default" means for this chat, for the pickers. */
    static String defaultHint(Sessions.Session s) {
        String d = agentDefault(s.backend);
        Providers.P p = Providers.of(d);
        if (p != null) return MayaApp.str(R.string.models_via, Providers.model(d), p.name);
        if (!d.isEmpty()) return label(s.backend, d);
        if (!s.actualModel.isEmpty()) return MayaApp.str(R.string.models_default_now, nameOf(s.backend, s.actualModel));
        return defaultHint(s.backend);
    }

    /** Maya's default for Muse Code: not Muse's own ("-contributor"), as long as Muse lists it (see run_muse). */
    static final String MUSE_DEFAULT = "muse-spark-1.3";

    /** What the agent's own default is, before it has said. */
    static String defaultHint(String backend) {
        if ("claude".equals(backend) && !claudeDefault.isEmpty())
            return MayaApp.str(R.string.models_default_now, nameOf(backend, claudeDefault));
        if ("claude".equals(backend)) return MayaApp.str(R.string.models_default_claude);
        if ("codex".equals(backend)) return MayaApp.str(R.string.models_default_codex);
        if ("agy".equals(backend)) return MayaApp.str(R.string.models_default_agy);
        if ("grok".equals(backend)) return MayaApp.str(R.string.models_default_grok);
        if ("copilot".equals(backend)) return MayaApp.str(R.string.models_default_copilot);
        if ("pi".equals(backend)) return MayaApp.str(R.string.models_default_pi);
        if ("vibe".equals(backend)) return MayaApp.str(R.string.models_default_vibe);
        if ("hermes".equals(backend)) return MayaApp.str(R.string.models_default_hermes);
        // (a Muse Code chat on Default runs on muse-spark-1.3 while Muse lists it: see run_muse in maya-run)
        if ("muse".equals(backend)) return has(backend, MUSE_DEFAULT)
                ? MayaApp.str(R.string.models_default_now, readable(MUSE_DEFAULT))
                : MayaApp.str(R.string.models_default_muse);
        return MayaApp.str(R.string.models_default_opencode);
    }

    /** A model id the agent reported, by its name in the model list if it's there. */
    static String nameOf(String backend, String id) {
        String l = label(backend, id);
        return l.equals(id) ? pretty(id) : l;
    }

    /** "claude-opus-5-5-20261001" → "Opus 5.5", "claude-fable-6" → "Fable 6" (any family); other ids as they are. */
    static String pretty(String id) {
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("^claude-([a-z]+)-(\\d{1,2})(?:-(\\d{1,2}))?(?:-\\d{6,})?$").matcher(id);
        if (!m.find()) return id;
        return Character.toUpperCase(m.group(1).charAt(0)) + m.group(1).substring(1) + " " + m.group(2)
                + (m.group(3) == null ? "" : "." + m.group(3));
    }

    static String label(String backend, String model) {
        if (model == null || model.isEmpty()) return MayaApp.str(R.string.models_default);
        Providers.P p = Providers.of(model);
        if (p != null) return MayaApp.str(R.string.models_via, serviceModelName(p, Providers.model(model)), p.name);
        String[] row = row(backend, model);
        return row != null ? row[1] : pretty(model);
    }
}
