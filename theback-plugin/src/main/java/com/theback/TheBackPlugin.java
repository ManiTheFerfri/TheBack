package com.theback;

import org.bukkit.plugin.java.JavaPlugin;

public final class TheBackPlugin extends JavaPlugin {
    @Override
    public void onEnable() {
        String version = getPluginMeta().getVersion();
        getLogger().info("TheBack v" + version + " enabled — GPL-3.0 port of SP-Backrooms Revamped (credits: SpacePotato/SpacePotatoee, Herr Chaos, MetaOne).");
    }

    @Override
    public void onDisable() {
        String version = getPluginMeta().getVersion();
        getLogger().info("TheBack v" + version + " disabled.");
    }
}
