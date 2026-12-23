package com.meow.overlay.client;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Ordered registry of features shown in the "功能" view. */
public final class FeatureRegistry {
    private static final Map<String, OverlayFeature> FEATURES = new LinkedHashMap<>();

    private FeatureRegistry() {}

    /** Register (or replace) a feature by id. Registration order = sidebar order. */
    public static synchronized void register(OverlayFeature feature) {
        FEATURES.put(feature.id(), feature);
    }

    public static synchronized void unregister(String id) {
        FEATURES.remove(id);
    }

    public static synchronized List<OverlayFeature> all() {
        return new ArrayList<>(FEATURES.values());
    }

    public static synchronized OverlayFeature get(String id) {
        return FEATURES.get(id);
    }
}
