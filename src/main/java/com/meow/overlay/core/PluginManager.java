package com.meow.overlay.core;

import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.HostAccess;
import org.graalvm.polyglot.EnvironmentAccess;
import org.graalvm.polyglot.Value;
import org.graalvm.polyglot.io.IOAccess;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.meow.overlay.MeowOverlay.PLUGIN_DIR;

/**
 * Loads and manages plugins from built-in (jar) and external (instance-root) sources.
 * Handles manifest parsing, dependency ordering, env filtering, enable/disable,
 * failure isolation and hot reload.
 */
public final class PluginManager {
    public record LoadedPlugin(
            PluginMeta meta,
            String sourceName,
            PluginSource source,
            Context context,
            long loadedAt,
            String status // OK / DISABLED / SKIPPED / FAILED
    ) {}

    private final RuntimeEnv runtime;
    private final EventBus events;
    private final Hotkeys hotkeys;
    private final OverlayState overlay;
    private final PluginStateStore stateStore;
    private final List<PluginSource> sources = new ArrayList<>();

    private final Map<String, LoadedPlugin> loaded = new LinkedHashMap<>();
    /** All discovered plugins incl. disabled ones - used by settings UI so disabled never "disappear". */
    private final Map<String, Candidate> known = new LinkedHashMap<>();
    private final Map<String, Long> seenStamp = new HashMap<>();
    private final Map<String, String> lastError = new HashMap<>();

    public PluginManager(RuntimeEnv runtime, EventBus events, Hotkeys hotkeys,
                         OverlayState overlay, PluginStateStore stateStore) {
        this(runtime, events, hotkeys, overlay, stateStore,
                new PluginSource.Directory(PLUGIN_DIR)); // default: legacy dir (server/fallback)
    }

    /** @param externalSource client passes ResourcePackSource, server passes Directory */
    public PluginManager(RuntimeEnv runtime, EventBus events, Hotkeys hotkeys,
                         OverlayState overlay, PluginStateStore stateStore,
                         PluginSource externalSource) {
        this.runtime = runtime;
        this.events = events;
        this.hotkeys = hotkeys;
        this.overlay = overlay;
        this.stateStore = stateStore;
        this.sources.add(new PluginSource.Classpath());
        this.sources.add(externalSource);
    }

    /** Full load: scan all sources, resolve deps, instantiate in order. */
    public synchronized void loadAll() {
        unloadAll();
        known.clear();
        System.out.println("[meow] loading plugins (" + runtime + ")");

        // id -> candidate (source, name, meta, stamp)
        Map<String, Candidate> candidates = new LinkedHashMap<>();
        for (PluginSource src : sources) {
            List<String> names;
            try { names = src.list(); }
            catch (IOException e) {
                System.err.println("[meow] cannot list " + src.label() + ": " + e.getMessage());
                continue;
            }
            for (String name : names) {
                Candidate c = readCandidate(src, name);
                if (c == null) continue;
                candidates.putIfAbsent(c.meta.id(), c); // builtin wins (first source)
            }
        }
        known.putAll(candidates); // keep ALL discovered plugins for the settings UI

        // filter by env + disabled
        Map<String, Candidate> active = new LinkedHashMap<>();
        for (var e : candidates.entrySet()) {
            Candidate c = e.getValue();
            String id = c.meta.id();
            if (!c.meta.env().matches(runtime.asMetaEnv())) {
                lastError.put(id, "env mismatch: " + c.meta.env());
                continue;
            }
            if (stateStore.isDisabled(id)) {
                lastError.put(id, "disabled");
                continue;
            }
            active.put(id, c);
        }

        // dependency topological order (DFS, missing dep -> skipped)
        List<Candidate> ordered = new ArrayList<>();
        Set<String> visiting = new HashSet<>();
        Set<String> done = new HashSet<>();
        List<String> skipped = new ArrayList<>();
        for (String id : active.keySet()) {
            dfs(id, active, visiting, done, ordered, skipped);
        }

        // instantiate
        for (Candidate c : ordered) {
            instantiate(c);
        }
        for (String id : skipped) {
            System.out.println("[meow] SKIP " + id + " (missing/blocked dependency)");
        }

        System.out.println("[meow] loaded " + loaded.size() + " plugin(s), "
                + countStatus("FAILED") + " failed, " + skipped.size() + " skipped");
    }

    private void dfs(String id, Map<String, Candidate> active, Set<String> visiting,
                     Set<String> done, List<Candidate> ordered, List<String> skipped) {
        if (done.contains(id) || skipped.contains(id)) return;
        if (visiting.contains(id)) {
            skipped.add(id);
            lastError.put(id, "circular dependency");
            return;
        }
        Candidate c = active.get(id);
        if (c == null) return;
        visiting.add(id);
        for (String dep : c.meta.depends()) {
            if (!active.containsKey(dep)) {
                skipped.add(id);
                lastError.put(id, "missing dependency: " + dep);
                visiting.remove(id);
                return;
            }
            dfs(dep, active, visiting, done, ordered, skipped);
            if (skipped.contains(dep)) {
                skipped.add(id);
                lastError.put(id, "dependency blocked: " + dep);
                visiting.remove(id);
                return;
            }
        }
        visiting.remove(id);
        done.add(id);
        ordered.add(c);
    }

    private Candidate readCandidate(PluginSource src, String name) {
        try {
            String source = src.read(name);
            String fallbackId = name.replaceAll("\\.meow$", "");
            PluginMeta meta = PluginMeta.parse(source, fallbackId);
            return new Candidate(meta, name, src, source, src.modified(name));
        } catch (IOException e) {
            System.err.println("[meow] cannot read " + src.label() + "/" + name + ": " + e.getMessage());
            return null;
        }
    }

    public record Candidate(PluginMeta meta, String name, PluginSource source,
                            String code, long stamp) {}

    private void instantiate(Candidate c) {
        PluginMeta meta = c.meta();
        Context ctx = null;
        try {
            ctx = Context.newBuilder("js")
                    .allowHostAccess(HostAccess.ALL)
                    .allowIO(IOAccess.NONE)
                    .allowCreateThread(false)
                    .allowCreateProcess(false)
                    .allowEnvironmentAccess(EnvironmentAccess.NONE)
                    .build();
            PluginApi api = new PluginApi(meta.id(), runtime, events, hotkeys, overlay, stateStore, this);
            ctx.getBindings("js").putMember("meow", api);
            Value result = ctx.eval("js", c.code());

            loaded.put(meta.id(), new LoadedPlugin(meta, c.name(), c.source(), ctx,
                    System.currentTimeMillis(), "OK"));
            seenStamp.put(meta.id(), c.stamp());
            lastError.remove(meta.id());
            System.out.println("[meow] OK " + meta.id() + " v" + meta.version()
                    + " [" + (c.source().builtin() ? "builtin" : "external") + "]"
                    + (result != null && result.isString() ? " -> " + result.asString() : ""));
        } catch (Exception e) {
            if (ctx != null) {
                try { ctx.close(); } catch (Exception ignored) {}
            }
            String msg = e.getMessage() == null ? e.toString() : e.getMessage();
            lastError.put(meta.id(), msg);
            loaded.put(meta.id(), new LoadedPlugin(meta, c.name(), c.source(), null,
                    System.currentTimeMillis(), "FAILED"));
            System.err.println("[meow] FAILED " + meta.id() + ": " + msg);
        }
    }

    /** Detect added/removed/modified external plugins and hot-swap them. */
    public synchronized int scanHotReload() {
        PluginSource external = externalSource();
        if (external == null) return 0;

        Map<String, Candidate> onDisk = new LinkedHashMap<>();
        try {
            for (String name : external.list()) {
                Candidate c = readCandidate(external, name);
                if (c != null) onDisk.put(c.meta.id(), c);
            }
        } catch (IOException e) {
            return 0;
        }

        // sync known: add new external, drop removed external (keep builtins)
        for (var e : onDisk.entrySet()) {
            known.putIfAbsent(e.getKey(), e.getValue());
        }
        for (String id : new ArrayList<>(known.keySet())) {
            Candidate c = known.get(id);
            if (!c.source().builtin() && !onDisk.containsKey(id)) known.remove(id);
        }

        int changes = 0;
        // removed
        for (String id : new ArrayList<>(loaded.keySet())) {
            LoadedPlugin lp = loaded.get(id);
            if (lp.source().builtin()) continue;
            Candidate disk = onDisk.get(id);
            if (disk == null || stateStore.isDisabled(id)) {
                unloadOne(id);
                changes++;
            }
        }
        // added or modified
        for (var e : onDisk.entrySet()) {
            String id = e.getKey();
            Candidate disk = e.getValue();
            if (stateStore.isDisabled(id)) continue;
            Long oldStamp = seenStamp.get(id);
            if (!loaded.containsKey(id)) {
                System.out.println("[meow] hot-add " + id);
                instantiate(disk);
                changes++;
            } else if (oldStamp != null && disk.stamp() != oldStamp) {
                System.out.println("[meow] hot-reload " + id);
                unloadOne(id);
                instantiate(disk);
                changes++;
            }
        }
        return changes;
    }

    private PluginSource externalSource() {
        // second source is the external one (first is always builtin Classpath)
        return sources.size() >= 2 ? sources.get(1) : null;
    }

    public synchronized void enable(String id) {
        stateStore.setDisabled(id, false);
        reloadSingle(id);
    }

    public synchronized void disable(String id) {
        stateStore.setDisabled(id, true);
        unloadOne(id);
    }

    private void reloadSingle(String id) {
        unloadOne(id);
        for (PluginSource src : sources) {
            try {
                for (String name : src.list()) {
                    Candidate c = readCandidate(src, name);
                    if (c != null && c.meta.id().equals(id)) {
                        instantiate(c);
                        return;
                    }
                }
            } catch (IOException ignored) {}
        }
    }

    private void unloadOne(String id) {
        LoadedPlugin lp = loaded.remove(id);
        PluginApi.unregisterFeature(id);
        if (lp != null && lp.context() != null) {
            try { lp.context().close(); } catch (Exception ignored) {}
        }
        seenStamp.remove(id);
    }

    public synchronized void unloadAll() {
        for (LoadedPlugin lp : loaded.values()) {
            if (lp.context() != null) {
                try { lp.context().close(); } catch (Exception ignored) {}
            }
        }
        loaded.clear();
        seenStamp.clear();
    }

    private int countStatus(String status) {
        int n = 0;
        for (LoadedPlugin lp : loaded.values()) if (lp.status().equals(status)) n++;
        return n;
    }

    public Map<String, LoadedPlugin> loaded() { return Map.copyOf(loaded); }
    public Map<String, Candidate> known() { return Map.copyOf(known); }
    public String errorOf(String id) { return lastError.get(id); }
    public PluginStateStore stateStore() { return stateStore; }
    public RuntimeEnv runtime() { return runtime; }
}
