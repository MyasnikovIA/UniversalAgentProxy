package ru.miacomsoft.api.core;

/**
 * Описание одного именованного API-endpoint'а.
 *
 * Поля:
 *   name   — уникальное имя точки подключения (используется в командах `model:use <name> <model>`,
 *            а также в id моделей вида "<name>/<model>");
 *   url    — базовый URL endpoint'а (без завершающего слэша); например http://127.0.0.1:11434
 *            или https://api.deepseek.com;
 *   apiKey — API-ключ (пустая строка = локальный endpoint без авторизации);
 *   source — "config" | "memory" | "runtime";
 *   type   — "ollama" | "openai";
 *            ollama  — стандартный Ollama API (/api/chat, /api/tags, /api/embed, NDJSON);
 *            openai  — OpenAI-совместимый API (/v1/chat/completions SSE, /v1/models, /v1/embeddings).
 *            Если type не задан — определяется автоматически по URL:
 *            - URL содержит api.deepseek.com / api.openai.com / openrouter.ai / anthropic.com
 *              либо оканчивается на /v1 → "openai";
 *            - иначе → "ollama".
 *
 * URL нормализуется (срезаются завершающие слэши), чтобы сравнения и склейки были безопасны.
 */
public final class ApiEndpointInfo {

    public static final String TYPE_OLLAMA = "ollama";
    public static final String TYPE_OPENAI = "openai";

    public final String name;
    public final String url;
    public final String apiKey;
    public final String source;
    public final String type;

    /** Конструктор по умолчанию — type автоопределяется по URL. */
    public ApiEndpointInfo(String name, String url, String apiKey, String source) {
        this(name, url, apiKey, source, null);
    }

    public ApiEndpointInfo(String name, String url, String apiKey, String source, String type) {
        this.name = name == null ? "" : name.trim();

        String u = url == null ? "" : url.trim();
        while (u.endsWith("/")) u = u.substring(0, u.length() - 1);
        this.url = u;

        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.source = source == null ? "" : source.trim();
        this.type = normalizeType(type, u);
    }

    private static String normalizeType(String type, String url) {
        if (type != null && !type.isBlank()) {
            String t = type.trim().toLowerCase();
            // синонимы
            if (t.equals("deepseek") || t.equals("openai-compatible")
                    || t.equals("openai_compatible") || t.equals("openai")
                    || t.equals("oai")) {
                return TYPE_OPENAI;
            }
            if (t.equals("ollama") || t.equals("local")) {
                return TYPE_OLLAMA;
            }
            // Неизвестное значение — трактуем как ollama (безопасный дефолт)
            return TYPE_OLLAMA;
        }

        // Авто-детект по URL
        String u = url == null ? "" : url.toLowerCase();
        if (u.contains("api.deepseek.com")
                || u.contains("api.openai.com")
                || u.contains("openrouter.ai")
                || u.contains("anthropic.com")
                || u.contains("api.together.xyz")
                || u.contains("api.groq.com")
                || u.endsWith("/v1")) {
            return TYPE_OPENAI;
        }
        return TYPE_OLLAMA;
    }

    public boolean isOpenAI() {
        return TYPE_OPENAI.equals(type);
    }

    public boolean isOllama() {
        return TYPE_OLLAMA.equals(type);
    }

    public boolean isValid() {
        return !name.isBlank() && !url.isBlank();
    }

    /** Локальный/приватный endpoint (без API-ключа). */
    public boolean isLocal() {
        if (apiKey.isEmpty()) return true;
        String lower = url.toLowerCase();
        return lower.contains("127.0.0.1")
                || lower.contains("localhost")
                || lower.contains("192.168.")
                || lower.contains("10.")
                || lower.contains("172.16.")
                || lower.contains("172.17.")
                || lower.contains("172.18.")
                || lower.contains("172.19.")
                || lower.contains("172.2")
                || lower.contains("172.30.")
                || lower.contains("172.31.");
    }

    /** Маскированный API-ключ для логов/вывода. */
    public String maskedApiKey() {
        if (apiKey.isEmpty()) return "<none>";
        if (apiKey.length() <= 6) return "****";
        return apiKey.substring(0, 4) + "…" + apiKey.substring(apiKey.length() - 2);
    }

    @Override
    public String toString() {
        return "ApiEndpointInfo{name='" + name + "', url='" + url
                + "', type='" + type
                + "', source='" + source + "', apiKey=" + maskedApiKey() + "}";
    }
}