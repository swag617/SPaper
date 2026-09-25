package com.swag617.spaper.dashboard.web;

import com.swag617.spaper.dashboard.SPaperDashboardPlugin;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * Serves the single static page ({@code web/index.html} in this plugin's bundled resources).
 * Follows SwagStack's {@code web.handler.DashboardHandler} pattern exactly -
 * {@code plugin.getResource("web" + path)}, same {@code ..}/{@code //} traversal guard, same
 * 404 fallback.
 */
public final class DashboardHandler implements HttpHandler {

    private final SPaperDashboardPlugin plugin;

    public DashboardHandler(SPaperDashboardPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public void handle(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getPath();
        if (path.isEmpty() || path.equals("/")) {
            path = "/index.html";
        }

        if (path.contains("..") || path.contains("//")) {
            send404(exchange);
            return;
        }

        InputStream is = plugin.getResource("web" + path);
        if (is == null) {
            send404(exchange);
            return;
        }

        byte[] response = is.readAllBytes();
        exchange.getResponseHeaders().set("Content-Type", contentTypeFor(path));
        exchange.sendResponseHeaders(200, response.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(response);
        }
    }

    private String contentTypeFor(String path) {
        if (path.endsWith(".html")) return "text/html";
        if (path.endsWith(".css")) return "text/css";
        if (path.endsWith(".js")) return "application/javascript";
        if (path.endsWith(".json")) return "application/json";
        return "text/plain";
    }

    private void send404(HttpExchange exchange) throws IOException {
        byte[] response = "404 Not Found".getBytes();
        exchange.sendResponseHeaders(404, response.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(response);
        }
    }
}
