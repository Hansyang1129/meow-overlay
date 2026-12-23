package com.meow.overlay.core;

import org.graalvm.polyglot.Value;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Minimal event bus. JS plugins subscribe via meow.on(event, fn);
 * callbacks are GraalJS Value objects invoked on the appropriate thread.
 */
public final class EventBus {
    private final Map<String, List<Value>> handlers = new ConcurrentHashMap<>();

    public void on(String event, Value callback) {
        if (callback == null || !callback.canExecute()) {
            throw new IllegalArgumentException("callback must be a function: " + event);
        }
        handlers.computeIfAbsent(event, k -> new ArrayList<>()).add(callback);
    }

    public void emit(String event, Object... args) {
        List<Value> list = handlers.get(event);
        if (list == null) return;
        for (Value v : list) {
            try {
                if (args.length == 0) v.execute();
                else v.execute(args);
            } catch (Exception e) {
                System.err.println("[meow] handler failed for " + event + ": " + e.getMessage());
            }
        }
    }

    public int handlerCount(String event) {
        List<Value> list = handlers.get(event);
        return list == null ? 0 : list.size();
    }
}
