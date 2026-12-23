package com.meow.overlay.core;

import org.graalvm.polyglot.Value;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Properties;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static com.meow.overlay.MeowOverlay.CONFIG_DIR;

/**
 * The only host object exposed to JS plugins as global `meow`.
 * Narrow surface: no raw file/network access. Capabilities added explicitly.
 */
public final class PluginApi {
    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(4))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();
    // Single worker + global spacing: plugins must never burst a server with
    // parallel requests (anti-DDoS). Identical GETs are served from a short cache.
    private static final ExecutorService IO = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "meow-http");
        t.setDaemon(true);
        return t;
    });
    private static final long REQUEST_SPACING_MS = 400;
    private static final long CACHE_TTL_MS = 10_000;
    private static long lastRequestAt = 0;
    private static final java.util.Map<String, CachedResp> HTTP_CACHE = new java.util.HashMap<>();

    private record CachedResp(long at, String body) {}
    private final String pluginId;
    private final RuntimeEnv runtime;
    private final EventBus events;
    private final Hotkeys hotkeys;
    private final OverlayState overlay;
    private final PluginStateStore stateStore;
    private final PluginManager manager;

    public PluginApi(String pluginId, RuntimeEnv runtime, EventBus events, Hotkeys hotkeys,
                     OverlayState overlay, PluginStateStore stateStore, PluginManager manager) {
        this.pluginId = pluginId;
        this.runtime = runtime;
        this.events = events;
        this.hotkeys = hotkeys;
        this.overlay = overlay;
        this.stateStore = stateStore;
        this.manager = manager;
    }

    public void log(String msg) {
        System.out.println("[meow][" + pluginId + "] " + msg);
    }

    public void warn(String msg) {
        System.err.println("[meow][" + pluginId + "] WARN " + msg);
    }

    public String id() { return pluginId; }
    public String env() { return runtime.name().toLowerCase(); }
    public boolean isClient() { return runtime == RuntimeEnv.CLIENT; }
    public boolean isServer() { return runtime == RuntimeEnv.SERVER; }

    public void on(String event, Value callback) { events.on(event, callback); }
    public void emit(String event, Object... args) { events.emit(event, args); }

    /** Binds a combo (2+ keys). Single-key bindings are rejected by core. */
    public void bindCombo(int[] keys, Value callback, String label) {
        hotkeys.bind(keys, callback, label);
    }

    // ---- overlay (client-only; no-op on server) ----

    public void toggleOverlay() { if (runtime == RuntimeEnv.CLIENT) overlay.toggle(); }
    public void showOverlay() { if (runtime == RuntimeEnv.CLIENT) overlay.setVisible(true); }
    public void hideOverlay() { if (runtime == RuntimeEnv.CLIENT) overlay.setVisible(false); }
    public boolean isOverlayVisible() { return runtime == RuntimeEnv.CLIENT && overlay.isVisible(); }
    public void setTitle(String title) { if (runtime == RuntimeEnv.CLIENT) overlay.setTitle(title); }
    public void addLine(String text) { if (runtime == RuntimeEnv.CLIENT) overlay.addLine(text); }
    public void addLine(String text, int color) {
        if (runtime == RuntimeEnv.CLIENT) overlay.addLine(text, color);
    }

    /** JS numbers are doubles (0xFF... literals arrive as double); accept and coerce. */
    public void addLine(String text, double color) {
        // 0xFFRRGGBB arrives as a double > Integer.MAX_VALUE; (int) would saturate to white.
        if (runtime == RuntimeEnv.CLIENT) overlay.addLine(text, (int) (long) color);
    }
    public void clearOverlay() { if (runtime == RuntimeEnv.CLIENT) overlay.clear(); }

    // ---- plugin control ----

    public boolean isEnabled(String id) { return !stateStore.isDisabled(id); }
    public void disable(String id) { manager.disable(id); }
    public void enable(String id) { manager.enable(id); }

    // ---- narrow HTTP + config (explicit capabilities; no raw host IO in JS) ----

    /** Synchronous UTF-8 HTTP GET. Throws on non-2xx; keep payloads small on the render thread. */
    public String httpGet(String url) { return http("GET", url, null); }

    /** Synchronous UTF-8 HTTP POST with a text/JSON body. */
    public String httpPost(String url, String body) { return http("POST", url, body); }

    /** Runs HTTP off the render thread, then invokes cb(ok:boolean, body:String, error:String) on it. */
    public void httpGetAsync(String url, Value cb) { httpAsync("GET", url, null, cb); }

    /** Async POST variant of {@link #httpGetAsync}. */
    public void httpPostAsync(String url, String body, Value cb) { httpAsync("POST", url, body, cb); }

    /** Client installs MinecraftClient::execute so JS callbacks run on the render thread. */
    public interface TaskDispatcher { void dispatch(Runnable task); }
    private static volatile TaskDispatcher taskDispatcher;

    public static void setTaskDispatcher(TaskDispatcher dispatcher) { taskDispatcher = dispatcher; }

    private static void dispatchCallback(Value cb, boolean ok, String result, String err) {
        Runnable finish = () -> {
            try { cb.executeVoid(ok, result, err); }
            catch (Exception e) { System.err.println("[meow] http callback failed: " + e.getMessage()); }
        };
        TaskDispatcher d = taskDispatcher;
        if (d != null) d.dispatch(finish); else finish.run();
    }

    private static void httpAsync(String method, String url, String body, Value cb) {
        String cacheKey = "GET".equals(method) ? url : null;
        if (cacheKey != null) {
            synchronized (HTTP_CACHE) {
                CachedResp hit = HTTP_CACHE.get(cacheKey);
                if (hit != null && System.currentTimeMillis() - hit.at < CACHE_TTL_MS) {
                    dispatchCallback(cb, true, hit.body(), "");
                    return;
                }
            }
        }
        IO.execute(() -> {
            long wait = REQUEST_SPACING_MS - (System.currentTimeMillis() - lastRequestAt);
            if (wait > 0) {
                try { Thread.sleep(wait); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            }
            lastRequestAt = System.currentTimeMillis();
            String data = null, error = "";
            try {
                data = http(method, url, body);
                if (cacheKey != null) {
                    synchronized (HTTP_CACHE) {
                        HTTP_CACHE.put(cacheKey, new CachedResp(System.currentTimeMillis(), data));
                    }
                }
            } catch (Exception e) { error = e.getMessage() == null ? e.toString() : e.getMessage(); }
            final boolean ok = data != null;
            dispatchCallback(cb, ok, data == null ? "" : data, error);
        });
    }

    private static String http(String method, String url, String body) {
        try {
            HttpRequest.Builder req = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(12))
                    .header("Accept", "application/json, text/plain, */*");
            if ("POST".equals(method)) {
                req.header("Content-Type", "application/json; charset=utf-8")
                        .POST(HttpRequest.BodyPublishers.ofString(body == null ? "" : body,
                                StandardCharsets.UTF_8));
            } else {
                req.GET();
            }
            HttpResponse<String> resp = HTTP.send(req.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            int code = resp.statusCode();
            if (code < 200 || code >= 300)
                throw new IllegalStateException("HTTP " + code + " from " + url);
            return resp.body();
        } catch (IOException e) {
            throw new IllegalStateException("HTTP " + method + " failed: " + url + " (" + e.getMessage() + ")", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("HTTP " + method + " interrupted: " + url, e);
        }
    }

    /** Generic UI bridge installed by the client; null on server. */
    public interface FeatureRegistrar {
        void register(String id, String label, Value renderer, Value clickHandler, Value scrollHandler, Value keyHandler);
        void unregister(String id);
    }
    private static volatile FeatureRegistrar featureRegistrar;

    public static void setFeatureRegistrar(FeatureRegistrar registrar) { featureRegistrar = registrar; }

    /** Registers a JS-drawn feature in the client "功能" view (no-op on server). */
    public void registerFeature(String id, String label, Value renderer, Value clickHandler, Value scrollHandler) {
        registerFeature(id, label, renderer, clickHandler, scrollHandler, null);
    }

    /** Registers a JS-drawn feature with optional keyboard input (no-op on server). */
    public void registerFeature(String id, String label, Value renderer, Value clickHandler,
                                Value scrollHandler, Value keyHandler) {
        FeatureRegistrar reg = featureRegistrar;
        if (runtime == RuntimeEnv.CLIENT && reg != null)
            reg.register(id, label, renderer, clickHandler, scrollHandler, keyHandler);
    }

    /** Drops a JS feature when its plugin is unloaded or hot-reloaded. */
    public static void unregisterFeature(String id) {
        FeatureRegistrar reg = featureRegistrar;
        if (reg != null) reg.unregister(id);
    }

    /** Reads one key from {@code config/meow-overlay/plugin-config.properties}, or returns fallback. */
    public String config(String key, String fallback) {
        if (key == null || key.isBlank()) return fallback;
        Path file = CONFIG_DIR.resolve("plugin-config.properties");
        if (!Files.isRegularFile(file)) return fallback;
        try (var in = Files.newInputStream(file)) {
            Properties props = new Properties();
            props.load(in);
            String val = props.getProperty(key.trim());
            return val == null || val.isBlank() ? fallback : val.trim();
        } catch (IOException e) {
            return fallback;
        }
    }
}
