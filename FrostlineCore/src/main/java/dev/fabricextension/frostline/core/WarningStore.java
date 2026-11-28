package dev.fabricextension.frostline.core;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.logging.Level;

final class WarningStore {
    private final FrostlineCorePlugin plugin;
    private final Path file;
    private final YamlConfiguration data = new YamlConfiguration();

    WarningStore(FrostlineCorePlugin plugin) {
        this.plugin = plugin;
        this.file = plugin.getDataFolder().toPath().resolve("warnings.yml");
    }

    void load() {
        if (Files.exists(file)) {
            try {
                data.load(file.toFile());
            } catch (Exception exception) {
                plugin.getLogger().log(Level.SEVERE, "Could not load warnings.yml", exception);
            }
        }
    }

    void add(UUID playerId, String playerName, String reason, String staffName) {
        List<String> entries = get(playerId);
        entries.add(Instant.now() + " | by=" + staffName + " | reason=" + reason);
        String root = "players." + playerId;
        data.set(root + ".name", playerName);
        data.set(root + ".warnings", entries);
        save();
    }

    List<String> get(UUID playerId) {
        return new ArrayList<>(data.getStringList("players." + playerId + ".warnings"));
    }

    String knownName(UUID playerId) {
        return data.getString("players." + playerId + ".name");
    }

    void save() {
        try {
            Files.createDirectories(file.getParent());
            data.save(file.toFile());
        } catch (IOException exception) {
            plugin.getLogger().log(Level.SEVERE, "Could not save warnings.yml", exception);
        }
    }
}
