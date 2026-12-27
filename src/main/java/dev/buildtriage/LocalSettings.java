package dev.buildtriage;

import java.net.URI;
import java.time.Duration;

public final class LocalSettings {
    private LocalSettings() { }

    public static URI ollamaUrl() {
        return URI.create(System.getenv().getOrDefault("TRIAGE_OLLAMA_URL", "http://127.0.0.1:11434"));
    }

    public static Duration ollamaTimeout() {
        return Duration.ofSeconds(Long.parseLong(System.getenv().getOrDefault("TRIAGE_OLLAMA_TIMEOUT_SECONDS", "120")));
    }
}
