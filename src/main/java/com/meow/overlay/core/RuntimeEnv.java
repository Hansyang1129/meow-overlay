package com.meow.overlay.core;

/** Which side the mod is running on. */
public enum RuntimeEnv {
    CLIENT, SERVER;

    public PluginMeta.Env asMetaEnv() {
        return this == CLIENT ? PluginMeta.Env.CLIENT : PluginMeta.Env.SERVER;
    }
}
