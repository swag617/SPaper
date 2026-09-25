package com.swag617.spaper.dashboard;

import com.swag617.spaper.api.SPaperAPI;
import com.swag617.spaper.api.SPaperHealthService;
import com.swag617.spaper.dashboard.web.DashboardHandler;
import com.swag617.spaper.dashboard.web.HealthAPIHandler;
import com.sun.net.httpserver.HttpHandler;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.ServicesManager;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Bridge plugin exposing SPaper's {@code /spaper health} data (and active performance patch
 * list) as a read-only web dashboard, mounted at {@code /swagapi/spaperdashboard/} via
 * SwagAPI's shared {@code IWebService} - if SwagAPI is installed. Standalone (no SwagAPI), this
 * plugin still publishes {@link SPaperHealthService} to Bukkit's ServicesManager for any other
 * plugin to consume, it just has no web page of its own to serve.
 *
 * <p>Repurposes SPaper's {@code test-plugin} module scaffold (see CONTRIBUTING.md's "Using the
 * SPaper Test Plugin" section and this module's own {@code build.gradle.kts}/{@code
 * paper-plugin.yml}) rather than adding a brand new Gradle module, per the build spec for this
 * feature. {@code test-plugin.settings.gradle.kts} must {@code include(":test-plugin")} for this
 * to be built - it is disabled (commented out) by default, exactly as before this change.</p>
 */
public final class SPaperDashboardPlugin extends JavaPlugin {

    private SPaperHealthService healthService;
    private Object webService; // com.SwagDev.SwagAPI.api.IWebService - kept as Object so this
    // field's declared type never references a SwagAPI class; see hookSwagAPI()'s javadoc for
    // why every actual reference to SwagAPI types must stay behind the presence check below.

    @Override
    public void onEnable() {
        if (!hookHealthService()) {
            getLogger().severe("com.swag617.spaper.api.SPaperAPI has no SPaperHealthService registered - "
                    + "is this actually running on SPaper? Disabling.");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        hookSwagAPI();
    }

    @Override
    public void onDisable() {
        // Same class-reference-free presence check as hookSwagAPI(), checked first and in the
        // SAME method as the cast below - see hookSwagAPI()'s javadoc. webService is only ever
        // non-null after hookSwagAPI() already loaded SwagAPI's classes successfully, so by the
        // time getPlugin("SwagAPI") == null is false and we reach the cast, those classes are
        // guaranteed already resolved.
        if (webService == null || getServer().getPluginManager().getPlugin("SwagAPI") == null) {
            return;
        }
        ((com.SwagDev.SwagAPI.api.IWebService) webService).unregisterModule(this);
    }

    /**
     * Pulls SPaper's {@link SPaperHealthService} off the {@link SPaperAPI} static holder (set
     * once by SPaper's own server-side startup code - see {@code DedicatedServer}'s minecraft-tree
     * patch) and re-registers it with Bukkit's {@code ServicesManager} under this plugin, so any
     * other plugin can discover it the normal Bukkit-service way without needing to know
     * SPaperAPI exists.
     *
     * @return {@code true} if a health service was found and registered
     */
    private boolean hookHealthService() {
        healthService = SPaperAPI.getHealthService();
        if (healthService == null) {
            return false;
        }
        ServicesManager sm = getServer().getServicesManager();
        sm.register(SPaperHealthService.class, healthService, this, ServicePriority.Normal);
        getLogger().info("Published SPaperHealthService to Bukkit's ServicesManager.");
        return true;
    }

    /**
     * Hooks SwagAPI's shared {@code IWebService}, if SwagAPI is installed. SwagAPI is a SOFT
     * dependency (see {@code paper-plugin.yml}'s {@code dependencies.server.SwagAPI} block, with
     * {@code required: false}) - this plugin's core purpose (publishing {@link
     * SPaperHealthService} to the ServicesManager) works fine standalone; only the web dashboard
     * itself needs SwagAPI.
     *
     * <p>The presence check below MUST run, and must be the only thing in this method that
     * executes, before any other line in this class references a {@code com.SwagDev.SwagAPI.*}
     * type - referencing such a type from a method that actually runs (even behind a
     * since-proven-false runtime branch) triggers classloading and throws {@code
     * NoClassDefFoundError} if SwagAPI's jar genuinely is not on the classpath, crashing this
     * plugin's {@code onEnable} entirely rather than just skipping the optional feature. Keeping
     * all SwagAPI-typed code in this one method, gated by a check that references no SwagAPI
     * class at all, keeps that crash impossible.</p>
     */
    private void hookSwagAPI() {
        if (getServer().getPluginManager().getPlugin("SwagAPI") == null) {
            getLogger().info("SwagAPI not found - running standalone. SPaperHealthService is still "
                    + "published to Bukkit's ServicesManager for other plugins, but the web dashboard "
                    + "itself will not be available.");
            return;
        }

        ServicesManager sm = getServer().getServicesManager();
        org.bukkit.plugin.RegisteredServiceProvider<com.SwagDev.SwagAPI.api.IWebService> webProv =
                sm.getRegistration(com.SwagDev.SwagAPI.api.IWebService.class);
        if (webProv == null) {
            getLogger().warning("SwagAPI is installed but IWebService is not registered yet - "
                    + "the web dashboard will be unavailable this session.");
            return;
        }

        com.SwagDev.SwagAPI.api.IWebService web = webProv.getProvider();
        webService = web;

        if (!web.isRunning()) {
            getLogger().warning("SwagAPI's web service is not running - the dashboard will be unavailable.");
            return;
        }

        HttpHandler routingHandler = buildRoutingHandler(web);
        web.registerModule(this, routingHandler);
        getLogger().info("SPaperDashboard web panel registered at " + web.getPluginUrl("spaperdashboard"));
    }

    private HttpHandler buildRoutingHandler(com.SwagDev.SwagAPI.api.IWebService web) {
        DashboardHandler dashboardHandler = new DashboardHandler(this);
        HealthAPIHandler healthApiHandler = new HealthAPIHandler(this, healthService);

        return exchange -> {
            String path = exchange.getRequestURI().getPath();
            if (path.startsWith("/api/")) {
                healthApiHandler.handle(exchange);
            } else {
                dashboardHandler.handle(exchange);
            }
        };
    }

    public SPaperHealthService getHealthService() {
        return healthService;
    }
}
