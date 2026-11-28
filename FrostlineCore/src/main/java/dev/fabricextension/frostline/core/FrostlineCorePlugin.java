package dev.fabricextension.frostline.core;

import org.bukkit.plugin.java.JavaPlugin;

public final class FrostlineCorePlugin extends JavaPlugin {
    private WarningStore warningStore;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        warningStore = new WarningStore(this);
        warningStore.load();
        ModerationCommand handler = new ModerationCommand(this, warningStore);
        for (String command : new String[]{"frules", "fwarn", "fwarnings", "fban", "funban"}) {
            getCommand(command).setExecutor(handler);
            getCommand(command).setTabCompleter(handler);
        }
        getLogger().info("Enabled. Commands: /frules, /fwarn, /fwarnings, /fban, /funban.");
    }

    @Override
    public void onDisable() {
        if (warningStore != null) {
            warningStore.save();
        }
    }
}
