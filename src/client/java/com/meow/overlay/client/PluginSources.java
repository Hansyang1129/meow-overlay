package com.meow.overlay.client;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.List;

/**
 * Three-source downloader for plugin/workshop assets:
 * GitHub official -> gh-proxy.org -> gh-proxy.com.
 * Falls back on failure and verifies SHA-256 when a checksum is supplied.
 * Must be called off the render thread.
 */
public final class PluginSources {
    /** Empty prefix = official GitHub URL. */
    public static final List<String> PREFIXES = List.of(
            "",
            "https://gh-proxy.org/",
            "https://gh-proxy.com/"
    );

    private static final HttpClient CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    private PluginSources() {}

    public record Result(byte[] data, String source, String error) {
        public boolean ok() { return data != null; }
    }

    /** Try all three sources in order. expectedSha256 may be null/empty to skip verification. */
    public static Result download(String url, String expectedSha256) {
        String lastErr = "no sources";
        for (String prefix : PREFIXES) {
            String target = prefix.isEmpty() ? url : prefix + url;
            try {
                HttpRequest req = HttpRequest.newBuilder(URI.create(target))
                        .timeout(Duration.ofSeconds(30))
                        .GET()
                        .build();
                HttpResponse<byte[]> resp = CLIENT.send(req, HttpResponse.BodyHandlers.ofByteArray());
                if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
                    lastErr = "HTTP " + resp.statusCode() + " via " + label(prefix);
                    continue;
                }
                byte[] body = resp.body();
                if (body == null || body.length == 0) {
                    lastErr = "empty body via " + label(prefix);
                    continue;
                }
                if (expectedSha256 != null && !expectedSha256.isBlank()) {
                    String got = sha256(body);
                    if (!got.equalsIgnoreCase(expectedSha256.trim())) {
                        lastErr = "checksum mismatch via " + label(prefix);
                        continue;
                    }
                }
                return new Result(body, label(prefix), null);
            } catch (IOException | InterruptedException e) {
                lastErr = label(prefix) + ": " + e.getMessage();
                if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            } catch (IllegalArgumentException e) {
                lastErr = label(prefix) + ": invalid URL";
            }
        }
        return new Result(null, null, lastErr);
    }

    private static String label(String prefix) {
        return prefix.isEmpty() ? "github" : prefix.replace("https://", "").replace("/", "");
    }

    public static String sha256(byte[] data) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(data);
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }
}
