package com.swag617.spaper.dashboard.web;

import com.google.gson.Gson;
import com.swag617.spaper.api.PatchInfo;
import com.swag617.spaper.api.SPaperHealthService;
import com.swag617.spaper.api.SPaperHealthSnapshot;
import com.swag617.spaper.dashboard.SPaperDashboardPlugin;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * {@code GET /api/health} - read-only JSON snapshot of TPS/MSPT/memory/entity/chunk/player
 * counts plus the fixed list of active performance patches, for the dashboard page's polling
 * {@code fetch()} loop.
 *
 * <p>Deliberately does <b>not</b> hop to the main thread the way SwagStack's {@code
 * PerformanceAPIHandler} does for its {@code Bukkit.getServer().getTPS()}-equivalent read -
 * {@link SPaperHealthService#getSnapshot()} is explicitly documented as cheap and safe to call
 * from any thread (it returns a cached value last produced by SPaper's own main-thread poll
 * loop, never gathering data on the calling thread), so a {@code callSyncMethod} round trip here
 * would only add latency for no safety benefit. {@link SPaperHealthService#getActivePatches()}
 * returns a fixed, precomputed list with no Bukkit API calls at all.</p>
 */
public final class HealthAPIHandler implements HttpHandler {

    private final SPaperDashboardPlugin plugin;
    private final SPaperHealthService healthService;
    private final Gson gson = new Gson();

    public HealthAPIHandler(SPaperDashboardPlugin plugin, SPaperHealthService healthService) {
        this.plugin = plugin;
        this.healthService = healthService;
    }

    @Override
    public void handle(HttpExchange exchange) throws IOException {
        if (!"GET".equals(exchange.getRequestMethod())) {
            HttpUtil.sendJson(exchange, gson, 405, Map.of("success", false, "message", "Method not allowed"));
            return;
        }

        try {
            SPaperHealthSnapshot snapshot = healthService.getSnapshot();
            List<PatchInfo> patches = healthService.getActivePatches();

            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("tps", tps(snapshot));
            payload.put("msptMs", round(snapshot.averageTickTimeMs(), 3));
            payload.put("memory", memory(snapshot));
            payload.put("entities", snapshot.totalEntities());
            payload.put("loadedChunks", snapshot.totalLoadedChunks());
            payload.put("players", snapshot.totalPlayers());
            payload.put("worldCount", snapshot.worldCount());
            payload.put("patches", patches);

            HttpUtil.sendJson(exchange, gson, 200, Map.of("success", true, "health", payload));
        } catch (Exception e) {
            plugin.getLogger().warning("[SPaperDashboard] Failed to build health payload: " + e.getMessage());
            HttpUtil.sendJson(exchange, gson, 500, Map.of("success", false, "message", "Failed to read health data"));
        }
    }

    private Map<String, Object> tps(SPaperHealthSnapshot snapshot) {
        double[] raw = snapshot.tps();
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("oneMin", round(cap(raw.length > 0 ? raw[0] : 0), 2));
        map.put("fiveMin", round(cap(raw.length > 1 ? raw[1] : 0), 2));
        map.put("fifteenMin", round(cap(raw.length > 2 ? raw[2] : 0), 2));
        return map;
    }

    private Map<String, Object> memory(SPaperHealthSnapshot snapshot) {
        long usedMb = snapshot.usedMemoryBytes() / 1024L / 1024L;
        long maxMb = snapshot.maxMemoryBytes() / 1024L / 1024L;
        double usedPercent = snapshot.maxMemoryBytes() == 0 ? 0
                : (snapshot.usedMemoryBytes() * 100.0) / snapshot.maxMemoryBytes();

        Map<String, Object> map = new LinkedHashMap<>();
        map.put("usedMb", usedMb);
        map.put("maxMb", maxMb);
        map.put("usedPercent", round(usedPercent, 1));
        return map;
    }

    private static double cap(double tps) {
        return Math.min(tps, 20.0);
    }

    private static double round(double value, int places) {
        double factor = Math.pow(10, places);
        return Math.round(value * factor) / factor;
    }
}
