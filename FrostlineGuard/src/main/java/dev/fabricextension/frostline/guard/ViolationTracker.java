package dev.fabricextension.frostline.guard;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

final class ViolationTracker {
    private final Map<UUID, Double> points = new HashMap<>();
    private final Map<UUID, Long> lastAlertMillis = new HashMap<>();

    double add(UUID playerId, double amount) {
        double updated = points.getOrDefault(playerId, 0.0) + amount;
        points.put(playerId, updated);
        return updated;
    }

    double get(UUID playerId) {
        return points.getOrDefault(playerId, 0.0);
    }

    boolean alertReady(UUID playerId, long nowMillis, long cooldownMillis) {
        long previous = lastAlertMillis.getOrDefault(playerId, 0L);
        if (nowMillis - previous < cooldownMillis) {
            return false;
        }
        lastAlertMillis.put(playerId, nowMillis);
        return true;
    }

    void decay(double amount) {
        points.replaceAll((ignored, current) -> Math.max(0.0, current - amount));
        points.values().removeIf(value -> value == 0.0);
    }

    void clear(UUID playerId) {
        points.remove(playerId);
        lastAlertMillis.remove(playerId);
    }
}
