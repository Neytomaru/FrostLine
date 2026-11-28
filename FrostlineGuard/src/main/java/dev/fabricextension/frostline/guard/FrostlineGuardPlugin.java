package dev.fabricextension.frostline.guard;

import io.papermc.paper.event.player.PlayerArmSwingEvent;
import io.papermc.paper.event.player.PlayerFailMoveEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.BanList;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;

public final class FrostlineGuardPlugin extends JavaPlugin implements Listener {
    private final ViolationTracker violations = new ViolationTracker();
    private final Map<UUID, MoveSample> moveSamples = new HashMap<>();
    private final Map<UUID, HoverSample> hoverSamples = new HashMap<>();
    private final Map<UUID, Long> teleportGraceUntil = new HashMap<>();
    private final Map<UUID, Deque<Long>> swings = new HashMap<>();
    private final Map<String, Long> lastLoggedByCheck = new HashMap<>();
    private Path violationLog;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        violationLog = getDataFolder().toPath().resolve("logs/violations.log");
        Bukkit.getPluginManager().registerEvents(this, this);
        getCommand("frostlineguard").setExecutor((sender, command, label, args) -> {
            if (args.length == 1 && args[0].equalsIgnoreCase("reload")) {
                reloadConfig();
                sender.sendMessage(Component.text("FrostlineGuard configuration reloaded.", NamedTextColor.GREEN));
                return true;
            }
            sender.sendMessage(Component.text("Usage: /frostlineguard reload", NamedTextColor.YELLOW));
            return true;
        });
        Bukkit.getScheduler().runTaskTimer(this, this::sampleHover, 10L, 10L);
        long decayTicks = 20L * 60L;
        Bukkit.getScheduler().runTaskTimer(this, () -> violations.decay(getConfig().getDouble("alerts.decay-per-minute", 1.0)), decayTicks, decayTicks);
        getLogger().info("Enabled. Checks are conservative; violations are logged and reported, never auto-banned.");
    }

    @Override
    public void onDisable() {
        moveSamples.clear();
        hoverSamples.clear();
        teleportGraceUntil.clear();
        swings.clear();
        lastLoggedByCheck.clear();
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        moveSamples.put(player.getUniqueId(), MoveSample.from(player.getLocation(), System.nanoTime()));
        teleportGraceUntil.put(player.getUniqueId(), System.nanoTime() + TimeUnit.SECONDS.toNanos(3));
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        UUID playerId = event.getPlayer().getUniqueId();
        moveSamples.remove(playerId);
        hoverSamples.remove(playerId);
        swings.remove(playerId);
        teleportGraceUntil.remove(playerId);
        violations.clear(playerId);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent event) {
        teleportGraceUntil.put(event.getPlayer().getUniqueId(), System.nanoTime() + TimeUnit.SECONDS.toNanos(2));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        if (!getConfig().getBoolean("checks.movement.enabled", true)) {
            return;
        }
        Player player = event.getPlayer();
        UUID id = player.getUniqueId();
        Location from = event.getFrom();
        Location to = event.getTo();
        if (to == null || !from.getWorld().equals(to.getWorld())) {
            resetMoveSample(player, to);
            return;
        }

        long now = System.nanoTime();
        MoveSample previous = moveSamples.put(id, MoveSample.from(to, now));
        if (previous == null || exempt(player) || inGrace(id, now) || unsafeMovementSurface(player, from, to)
                || player.getVelocity().lengthSquared() > 0.25) {
            return;
        }

        double elapsedTicks = Math.max(1.0, (now - previous.nanoTime()) / 50_000_000.0);
        double horizontal = Math.hypot(to.getX() - previous.x(), to.getZ() - previous.z());
        double blocksPerTick = horizontal / elapsedTicks;
        double limit = getConfig().getDouble("checks.movement.max-blocks-per-tick", 0.62);
        if (blocksPerTick > limit) {
            flag(player, "movement", blocksPerTick, getConfig().getDouble("checks.movement.violation-points", 1.0));
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onAttack(EntityDamageByEntityEvent event) {
        if (!getConfig().getBoolean("checks.reach.enabled", true)
                || !(event.getDamager() instanceof Player player)
                || exempt(player)
                || !(event.getEntity() instanceof Entity target)
                || player.getWorld() != target.getWorld()) {
            return;
        }

        if (getConfig().getBoolean("checks.wall-hit.enabled", true) && !player.hasLineOfSight(target)) {
            event.setCancelled(true);
            flag(player, "blocked-hit", 1.0, getConfig().getDouble("checks.wall-hit.violation-points", 6.0));
            if (getConfig().getBoolean("checks.wall-hit.permanent-ban", true)) {
                String reason = "FrostlineGuard: attack through an opaque block";
                try {
                    Bukkit.getBanList(BanList.Type.NAME).addBan(player.getName(), reason, null, "FrostlineGuard");
                    player.kick(Component.text("Banned: " + reason, NamedTextColor.RED));
                } catch (RuntimeException exception) {
                    getLogger().log(Level.WARNING, "Could not apply the configured wall-hit ban.", exception);
                }
            }
            return;
        }

        double distance = distanceToBox(player.getEyeLocation().toVector(), target.getBoundingBox());
        double maximum = getConfig().getDouble("checks.reach.max-reach", 4.35);
        if (distance > maximum) {
            flag(player, "reach", distance, getConfig().getDouble("checks.reach.violation-points", 3.0));
        }

        double cancelOver = getConfig().getDouble("checks.reach.cancel-over-reach", 6.0);
        if (distance > cancelOver) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onServerRejectedMove(PlayerFailMoveEvent event) {
        if (exempt(event.getPlayer()) || event.getFailReason() == PlayerFailMoveEvent.FailReason.MOVED_INTO_UNLOADED_CHUNK) {
            return;
        }
        double points = switch (event.getFailReason()) {
            case MOVED_TOO_QUICKLY -> 2.0;
            case MOVED_WRONGLY, CLIPPED_INTO_BLOCK -> 1.0;
            case MOVED_INTO_UNLOADED_CHUNK -> 0.0;
        };
        if (points > 0.0) {
            flag(event.getPlayer(), "server-move-reject-" + event.getFailReason().name().toLowerCase(java.util.Locale.ROOT), 1.0, points);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onSwing(PlayerArmSwingEvent event) {
        if (event.getHand() != org.bukkit.inventory.EquipmentSlot.HAND || exempt(event.getPlayer())
                || !getConfig().getBoolean("checks.swing-rate.enabled", true)) {
            return;
        }
        long now = System.nanoTime();
        long windowNanos = TimeUnit.SECONDS.toNanos(getConfig().getLong("checks.swing-rate.window-seconds", 3));
        Deque<Long> samples = swings.computeIfAbsent(event.getPlayer().getUniqueId(), ignored -> new ArrayDeque<>());
        samples.addLast(now);
        while (!samples.isEmpty() && now - samples.peekFirst() > windowNanos) {
            samples.removeFirst();
        }
        long required = (long) getConfig().getDouble("checks.swing-rate.max-per-second", 24.0)
                * getConfig().getLong("checks.swing-rate.window-seconds", 3);
        if (samples.size() >= required) {
            flag(event.getPlayer(), "swing-rate", samples.size(), getConfig().getDouble("checks.swing-rate.violation-points", 2.0));
        }
    }

    private void sampleHover() {
        if (!getConfig().getBoolean("checks.hover.enabled", true)) {
            return;
        }
        for (Player player : Bukkit.getOnlinePlayers()) {
            UUID id = player.getUniqueId();
            long now = System.nanoTime();
            if (exempt(player) || inGrace(id, now) || !player.isGliding() && player.isFlying()) {
                hoverSamples.remove(id);
                continue;
            }

            Location location = player.getLocation();
            HoverSample old = hoverSamples.get(id);
            if (old == null || old.world() != location.getWorld() || player.isOnGround() || unsafeHover(player, location)) {
                hoverSamples.put(id, new HoverSample(location.getWorld(), location.getX(), location.getY(), location.getZ(), 0));
                continue;
            }

            double horizontal = Math.hypot(location.getX() - old.x(), location.getZ() - old.z());
            double vertical = Math.abs(location.getY() - old.y());
            int required = getConfig().getInt("checks.hover.samples-required", 4);
            double minimumHorizontal = getConfig().getDouble("checks.hover.min-horizontal-distance", 1.25);
            int count = horizontal >= minimumHorizontal && vertical < 0.06 ? old.count() + 1 : 0;
            hoverSamples.put(id, new HoverSample(location.getWorld(), location.getX(), location.getY(), location.getZ(), count));
            if (count >= required) {
                flag(player, "hover", horizontal, getConfig().getDouble("checks.hover.violation-points", 2.0));
                hoverSamples.put(id, new HoverSample(location.getWorld(), location.getX(), location.getY(), location.getZ(), 0));
            }
        }
    }

    private boolean unsafeMovementSurface(Player player, Location from, Location to) {
        if (Math.abs(to.getY() - from.getY()) > 0.55 || !player.isOnGround()
                || player.isInsideVehicle() || player.isSwimming() || player.isGliding()
                || player.isInWater() || player.isClimbing()
                || player.hasPotionEffect(PotionEffectType.SPEED)
                || player.hasPotionEffect(PotionEffectType.SLOWNESS)) {
            return true;
        }
        return hasSpecialSurface(to) || hasSpecialSurface(from);
    }

    private boolean unsafeHover(Player player, Location location) {
        return player.isInsideVehicle() || player.isSwimming() || player.isInWater() || player.isClimbing()
                || player.isGliding() || player.hasPotionEffect(PotionEffectType.LEVITATION)
                || player.hasPotionEffect(PotionEffectType.SLOW_FALLING)
                || hasSpecialSurface(location) || hasSpecialSurface(location.clone().subtract(0, 1, 0));
    }

    private boolean hasSpecialSurface(Location location) {
        Block block = location.getBlock();
        Block below = location.clone().subtract(0, 1, 0).getBlock();
        String blockName = block.getType().name();
        String belowName = below.getType().name();
        return block.isLiquid() || below.isLiquid()
                || blockName.contains("WEB") || belowName.contains("WEB")
                || blockName.contains("ICE") || belowName.contains("ICE")
                || blockName.contains("SLIME") || belowName.contains("SLIME")
                || belowName.contains("HONEY") || belowName.contains("PISTON")
                || blockName.contains("BUBBLE_COLUMN") || belowName.contains("BUBBLE_COLUMN");
    }

    private boolean exempt(Player player) {
        return player.hasPermission("frostlineguard.bypass")
                || player.getGameMode() == GameMode.CREATIVE
                || player.getGameMode() == GameMode.SPECTATOR
                || player.isInsideVehicle();
    }

    private boolean inGrace(UUID id, long now) {
        return now < teleportGraceUntil.getOrDefault(id, 0L);
    }

    private void resetMoveSample(Player player, Location location) {
        if (location == null) {
            moveSamples.remove(player.getUniqueId());
        } else {
            moveSamples.put(player.getUniqueId(), MoveSample.from(location, System.nanoTime()));
        }
    }

    private double distanceToBox(Vector point, BoundingBox box) {
        double x = clamp(point.getX(), box.getMinX(), box.getMaxX());
        double y = clamp(point.getY(), box.getMinY(), box.getMaxY());
        double z = clamp(point.getZ(), box.getMinZ(), box.getMaxZ());
        return point.distance(new Vector(x, y, z));
    }

    private double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }

    private void flag(Player player, String check, double measured, double points) {
        double total = violations.add(player.getUniqueId(), points);
        writeViolation(player, check, measured, total);
        double threshold = getConfig().getDouble("alerts.notify-at-points", 6.0);
        long cooldownMillis = getConfig().getLong("alerts.cooldown-seconds", 5) * 1_000L;
        if (total < threshold || !violations.alertReady(player.getUniqueId(), System.currentTimeMillis(), cooldownMillis)) {
            return;
        }

        String text = "[FrostlineGuard] " + player.getName() + " check=" + check
                + " value=" + String.format(java.util.Locale.ROOT, "%.2f", measured)
                + " points=" + String.format(java.util.Locale.ROOT, "%.1f", total);
        for (Player staff : Bukkit.getOnlinePlayers()) {
            if (staff.hasPermission("frostlineguard.alert")) {
                staff.sendMessage(Component.text(text, NamedTextColor.RED));
            }
        }
        if (getConfig().getBoolean("logging.console", false)) {
            getLogger().warning(text);
        }
    }

    private void writeViolation(Player player, String check, double measured, double total) {
        if (!getConfig().getBoolean("logging.file", true)) {
            return;
        }
        String key = player.getUniqueId() + ":" + check;
        long now = System.currentTimeMillis();
        long previous = lastLoggedByCheck.getOrDefault(key, 0L);
        if (now - previous < 2_000L) {
            return;
        }
        lastLoggedByCheck.put(key, now);
        String line = Instant.now() + " uuid=" + player.getUniqueId() + " name=" + player.getName()
                + " check=" + check + " value=" + String.format(java.util.Locale.ROOT, "%.3f", measured)
                + " points=" + String.format(java.util.Locale.ROOT, "%.1f", total) + System.lineSeparator();
        try {
            Files.createDirectories(violationLog.getParent());
            Files.writeString(violationLog, line, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.WRITE, StandardOpenOption.APPEND);
        } catch (IOException exception) {
            getLogger().log(Level.WARNING, "Could not write the private violation log.", exception);
        }
    }

    private record MoveSample(World world, double x, double y, double z, long nanoTime) {
        private static MoveSample from(Location location, long nanoTime) {
            return new MoveSample(location.getWorld(), location.getX(), location.getY(), location.getZ(), nanoTime);
        }
    }

    private record HoverSample(World world, double x, double y, double z, int count) {
    }
}
