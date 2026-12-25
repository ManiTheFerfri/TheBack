package com.theback.compat.svc;

import com.theback.mechanics.VisibilityTracker;
import de.maxhenkel.voicechat.api.BukkitVoicechatService;
import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;

import java.util.Objects;

/**
 * Isolated bootstrapper that registers {@link SimpleVoiceChatPlugin} when Simple Voice Chat is present.
 * Kept separate from {@link SvcBridge} so the main plugin loads cleanly without voicechat-api.
 */
public final class SvcBootstrap {
    private SvcBootstrap() {
    }

    public static SvcBridge register(Plugin plugin, VisibilityTracker visibilityTracker) {
        Objects.requireNonNull(plugin, "plugin");
        BukkitVoicechatService service = Bukkit.getServicesManager().load(BukkitVoicechatService.class);
        if (service == null) {
            return SvcBridge.NOOP;
        }

        SimpleVoiceChatPlugin vcPlugin = new SimpleVoiceChatPlugin(plugin, visibilityTracker);
        service.registerPlugin(vcPlugin);
        vcPlugin.startFlagRefreshTask();
        return vcPlugin;
    }
}
