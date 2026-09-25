package com.swag617.spaper.dashboard.web;

import com.google.gson.Gson;
import com.sun.net.httpserver.HttpExchange;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/**
 * Small shared JSON-response helper, following SwagStack's {@code web.handler.HttpUtil} shape
 * (same package-private, single-purpose helper pattern used across the ecosystem's web
 * handlers).
 */
final class HttpUtil {

    private HttpUtil() {
    }

    static void sendJson(HttpExchange exchange, Gson gson, int status, Object body) throws IOException {
        byte[] response = gson.toJson(body).getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.getResponseHeaders().set("Access-Control-Allow-Origin", "*");
        exchange.sendResponseHeaders(status, response.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(response);
        }
    }
}
