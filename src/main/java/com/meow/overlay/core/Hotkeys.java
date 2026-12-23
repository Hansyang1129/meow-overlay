package com.meow.overlay.core;

import org.graalvm.polyglot.Value;

import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Global hotkey registry. ONLY combo keys allowed (project rule: no single-key bindings).
 * Tracks pressed keys; a binding fires when ALL its keys are down.
 * Supports JS plugin callbacks (Value) and core Java callbacks (Runnable).
 */
public final class Hotkeys {
    public record Binding(Set<Integer> keys, Value callback, Runnable action, String label) {
        public boolean isCore() { return action != null; }
    }

    private static final int PRESS = 1;
    private static final int REPEAT = 2;
    private static final int RELEASE = 0;

    private final Set<Integer> pressed = ConcurrentHashMap.newKeySet();
    private final List<Binding> bindings = new CopyOnWriteArrayList<>();

    /** Bind a JS plugin combo. */
    public void bind(int[] keyCodes, Value callback, String label) {
        if (callback == null || !callback.canExecute()) {
            throw new IllegalArgumentException("hotkey callback must be a function");
        }
        add(keyCodes, callback, null, label);
    }

    /** Bind a core Java combo (survives all plugin disabling). */
    public void bindCore(int[] keyCodes, Runnable action, String label) {
        if (action == null) throw new IllegalArgumentException("core action must not be null");
        add(keyCodes, null, action, label);
    }

    private void add(int[] keyCodes, Value callback, Runnable action, String label) {
        if (keyCodes == null || keyCodes.length < 2) {
            throw new IllegalArgumentException("Single-key hotkeys are forbidden. A combo needs at least 2 keys.");
        }
        Set<Integer> set = new HashSet<>();
        for (int k : keyCodes) set.add(k);
        if (set.size() < 2) throw new IllegalArgumentException("Combo keys must be distinct.");
        bindings.add(new Binding(Collections.unmodifiableSet(set), callback, action,
                label == null ? "combo:" + set : label));
    }

    public void unbindCore(String label) {
        bindings.removeIf(b -> b.isCore() && b.label().equals(label));
    }

    /** Called from mixin on every key event. Returns true if consumed. */
    public boolean fire(int keyCode, int scanCode, int action) {
        if (action == RELEASE) {
            pressed.remove(keyCode);
            return false;
        }
        // Only the initial key-down edge may fire a binding. Firing on REPEAT
        // makes toggle combos (e.g. C+M) flip open then immediately shut.
        if (action != PRESS) return false;

        pressed.add(keyCode);
        boolean consumed = false;
        for (Binding b : bindings) {
            if (!pressed.containsAll(b.keys())) continue;
            try {
                if (b.isCore()) b.action().run();
                else b.callback().execute(keyCode, scanCode);
            } catch (Exception e) {
                System.err.println("[meow] hotkey failed (" + b.label() + "): " + e.getMessage());
            }
            consumed = true;
            // One action per combo press: core binds first, so a plugin binding
            // the same keys cannot cancel it by firing a second toggle.
            break;
        }
        return consumed;
    }

    public void clearPressed() { pressed.clear(); }
    public List<Binding> all() { return bindings; }
}
