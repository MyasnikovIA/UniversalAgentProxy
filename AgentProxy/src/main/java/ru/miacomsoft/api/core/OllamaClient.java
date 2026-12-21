package ru.miacomsoft.api.core;

import org.json.JSONArray;
import org.json.JSONObject;
import ru.miacomsoft.api.utils.AppConfig;
import ru.miacomsoft.api.utils.Http;
import ru.miacomsoft.api.utils.Log;
import ru.miacomsoft.api.utils.LogSubsystem;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;

public final class OllamaClient {

    private static final HttpClient CLIENT = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    private static final Duration TAGS_TIMEOUT = Duration.ofSeconds(10);
    private static final Duration CHAT_TIMEOUT = Duration.ofSeconds(
            Integer.getInteger("ollama.readTimeoutSec", 600));

    /** Кэш: "<endpointUrl>|<model>" → поддерживает ли модель "thinking". */
    private static final Map<String, Boolean> THINKING_CACHE = new ConcurrentHashMap<>();

    private OllamaClient() {}

    // ============================================================
    //  Endpoint
    // ============================================================

    public static ApiEndpointInfo resolveEndpoint(ApiEndpointInfo explicit) {
        if (explicit != null) return explicit;
        String name = RuntimeState.getActiveEndpointName();
        ApiEndpointInfo ep = ApiEndpointRegistry.get(name);
        if (ep != null) return ep;
        return new ApiEndpointInfo(
                name == null || name.isBlank() ? RuntimeState.DEFAULT_ENDPOINT_NAME : name,
                AppConfig.current().ollamaUrl, "", "runtime");
    }

    public static ApiEndpointInfo resolveActiveEndpoint() {
        return resolveEndpoint(null);
    }

    // ============================================================
    //  ModelInfo
    // ============================================================

    public static class ModelInfo {
        public String name;
        public long sizeBytes;
        public String family;
        public boolean isEmbedding;
        public String endpointName;
        public String endpointUrl;
    }

    // ============================================================
    //  /api/tags  (Ollama)  ||  /v1/models  (OpenAI-совместимый)
    // ============================================================

    /**
     * Обе реализации возвращают ОДИН и тот же формат:
     *   { "models": [ { "name": "...", "size": 123, "details": { "family": "..." } } ] }
     * так что вызывающий код (getModelsInfo, ModelCommand, AnthropicModelListHandler)
     * не замечает разницы.
     */
    public static JSONObject tags() throws IOException, InterruptedException {
        return tags(null);
    }

    public static JSONObject tags(ApiEndpointInfo ep) throws IOException, InterruptedException {
        ApiEndpointInfo resolved = resolveEndpoint(ep);
        if (resolved.isOpenAI()) return tagsOpenAI(resolved);
        return tagsOllama(resolved);
    }

    private static JSONObject tagsOllama(ApiEndpointInfo resolved)
            throws IOException, InterruptedException {
        HttpRequest.Builder b = HttpRequest.newBuilder()
                .uri(URI.create(resolved.url + "/api/tags"))
                .timeout(TAGS_TIMEOUT)
                .GET();
        applyAuth(b, resolved);

        HttpResponse<String> resp = CLIENT.send(b.build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));

        if (resp.statusCode() / 100 != 2) {
            throw new IOException("/api/tags returned HTTP " + resp.statusCode()
                    + " from " + resolved.name + " (" + resolved.url + "): " + resp.body());
        }
        return new JSONObject(resp.body());
    }

    private static JSONObject tagsOpenAI(ApiEndpointInfo resolved)
            throws IOException, InterruptedException {
        HttpRequest.Builder b = HttpRequest.newBuilder()
                .uri(URI.create(buildOpenAIUrl(resolved, "/v1/models")))
                .timeout(TAGS_TIMEOUT)
                .GET();
        applyAuth(b, resolved);

        HttpResponse<String> resp = CLIENT.send(b.build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));

        if (resp.statusCode() / 100 != 2) {
            throw new IOException("/v1/models returned HTTP " + resp.statusCode()
                    + " from " + resolved.name + " (" + resolved.url + "): " + resp.body());
        }

        JSONObject oai = new JSONObject(resp.body());
        JSONArray data = oai.optJSONArray("data");

        JSONArray models = new JSONArray();
        if (data != null) {
            for (int i = 0; i < data.length(); i++) {
                JSONObject item = data.optJSONObject(i);
                if (item == null) continue;
                String id = item.optString("id", "");
                if (id.isEmpty()) continue;

                JSONObject m = new JSONObject();
                m.put("name", id);
                m.put("size", 0L);
                JSONObject details = new JSONObject();
                details.put("family", item.optString("owned_by", ""));
                m.put("details", details);
                models.put(m);
            }
        }

        JSONObject out = new JSONObject();
        out.put("models", models);
        return out;
    }

    // ============================================================
    //  Список моделей (единый для обоих протоколов)
    // ============================================================

    public static List<ModelInfo> getModelsInfo() {
        return getModelsInfo(null);
    }

    public static List<ModelInfo> getModelsInfo(ApiEndpointInfo ep) {
        ApiEndpointInfo resolved = resolveEndpoint(ep);
        List<ModelInfo> list = new ArrayList<>();
        try {
            JSONObject tags = tags(resolved);
            JSONArray models = tags.optJSONArray("models");
            if (models != null) {
                for (int i = 0; i < models.length(); i++) {
                    JSONObject m = models.optJSONObject(i);
                    if (m != null) {
                        ModelInfo info = new ModelInfo();
                        info.name = m.optString("name", "");
                        info.sizeBytes = m.optLong("size", 0);
                        info.endpointName = resolved.name;
                        info.endpointUrl = resolved.url;

                        JSONObject details = m.optJSONObject("details");
                        if (details != null) {
                            info.family = details.optString("family", "");
                        }

                        String lowerName = info.name.toLowerCase(Locale.ROOT);
                        String lowerFam = info.family != null ? info.family.toLowerCase(Locale.ROOT) : "";

                        info.isEmbedding = lowerName.contains("embed") || lowerName.contains("bert")
                                || lowerFam.contains("bert");

                        if (!info.name.isEmpty()) list.add(info);
                    }
                }
            }
        } catch (Exception e) {
            Log.warn(LogSubsystem.OLLAMA, "failed to fetch models from "
                    + resolved.name + " (" + resolved.url + "): " + e.getMessage());
        }
        return list;
    }

    // ============================================================
    //  Поддержка "thinking"
    // ============================================================

    /**
     * Для Ollama — пробуем /api/show (кэшируется).
     * Для OpenAI-совместимых — эвристика по имени модели
     * (deepseek-reasoner, deepseek-r1, o1, o3, qwq, ...).
     */
    public static boolean supportsThinking(ApiEndpointInfo ep, String model) {
        if (model == null || model.isBlank()) return false;
        ApiEndpointInfo resolved = resolveEndpoint(ep);
        String cacheKey = resolved.url + "|" + model;
        Boolean cached = THINKING_CACHE.get(cacheKey);
        if (cached != null) return cached;

        boolean supports;
        if (resolved.isOpenAI()) {
            supports = openAISupportsThinking(model);
            Log.info(LogSubsystem.OLLAMA, "supportsThinking (openai) "
                    + resolved.name + "/" + model + " → " + supports);
        } else {
            supports = probeOllamaThinking(resolved, model);
        }

        THINKING_CACHE.put(cacheKey, supports);
        return supports;
    }

    private static boolean probeOllamaThinking(ApiEndpointInfo resolved, String model) {
        boolean supports = true; // по умолчанию считаем, что да
        try {
            JSONObject body = new JSONObject();
            body.put("name", model);

            HttpRequest.Builder b = HttpRequest.newBuilder()
                    .uri(URI.create(resolved.url + "/api/show"))
                    .timeout(TAGS_TIMEOUT)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8));
            applyAuth(b, resolved);

            HttpResponse<String> resp = CLIENT.send(b.build(),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));

            if (resp.statusCode() / 100 == 2) {
                JSONObject obj = new JSONObject(resp.body());
                JSONArray caps = obj.optJSONArray("capabilities");
                boolean found = false;
                if (caps != null) {
                    for (int i = 0; i < caps.length(); i++) {
                        if ("thinking".equals(caps.optString(i))) {
                            found = true;
                            break;
                        }
                    }
                }
                supports = found;
                Log.info(LogSubsystem.OLLAMA, "supportsThinking "
                        + resolved.name + "/" + model + " → " + supports);
            } else {
                Log.warn(LogSubsystem.OLLAMA, "/api/show returned HTTP " + resp.statusCode()
                        + " for " + resolved.name + "/" + model + " — assuming thinking supported");
            }
        } catch (Exception e) {
            Log.warn(LogSubsystem.OLLAMA, "supportsThinking probe failed for "
                    + resolved.name + "/" + model + ": " + e.getMessage()
                    + " — assuming thinking supported");
        }
        return supports;
    }

    private static boolean openAISupportsThinking(String model) {
        String l = model.toLowerCase(Locale.ROOT);
        return l.contains("reasoner")
                || l.contains("reasoning")
                || l.contains("deepseek-r1")
                || l.startsWith("r1")
                || l.contains("qwq")
                || l.contains("thinking")
                || l.contains("o1")
                || l.contains("o3");
    }

    // ============================================================
    //  Embeddings
    // ============================================================

    public static JSONArray embed(String model, String text) throws IOException, InterruptedException {
        return embed(null, model, text);
    }

    public static JSONArray embed(ApiEndpointInfo ep, String model, String text)
            throws IOException, InterruptedException {
        ApiEndpointInfo resolved = resolveEndpoint(ep);

        // DeepSeek (и некоторые другие) не имеют /embeddings.
        // Если активный endpoint — OpenAI-тип и не умеет эмбеддинги, переключаемся
        // на локальный Ollama (иначе RAG-память сломается).
        if (resolved.isOpenAI() && !endpointLikelySupportsEmbeddings(resolved)) {
            ApiEndpointInfo fallback = findOllamaEndpoint();
            if (fallback != null) {
                Log.info(LogSubsystem.OLLAMA, "embed: endpoint '" + resolved.name
                        + "' is OpenAI-type without embeddings → using Ollama endpoint '"
                        + fallback.name + "' (" + fallback.url + ")");
                resolved = fallback;
            }
        }

        if (resolved.isOpenAI()) {
            return embedOpenAI(resolved, model, text);
        }
        return embedOllama(resolved, model, text);
    }

    private static JSONArray embedOllama(ApiEndpointInfo resolved, String model, String text)
            throws IOException, InterruptedException {
        JSONObject body = new JSONObject();
        body.put("model", model);
        body.put("input", text);

        HttpRequest.Builder b = HttpRequest.newBuilder()
                .uri(URI.create(resolved.url + "/api/embed"))
                .timeout(TAGS_TIMEOUT)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8));
        applyAuth(b, resolved);

        HttpResponse<String> resp = CLIENT.send(b.build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));

        if (resp.statusCode() / 100 != 2) {
            body.remove("input");
            body.put("prompt", text);

            HttpRequest.Builder b2 = HttpRequest.newBuilder()
                    .uri(URI.create(resolved.url + "/api/embeddings"))
                    .timeout(TAGS_TIMEOUT)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8));
            applyAuth(b2, resolved);

            resp = CLIENT.send(b2.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));

            if (resp.statusCode() / 100 != 2) {
                throw new IOException("/api/embed(s) returned HTTP " + resp.statusCode()
                        + " from " + resolved.name + ": " + resp.body());
            }
        }

        JSONObject resObj = new JSONObject(resp.body());

        if (resObj.has("embeddings")) {
            JSONArray embeddings = resObj.optJSONArray("embeddings");
            if (embeddings != null && embeddings.length() > 0) {
                return embeddings.optJSONArray(0);
            }
        } else if (resObj.has("embedding")) {
            return resObj.optJSONArray("embedding");
        }

        throw new IOException("Failed to parse embeddings response: " + resp.body());
    }

    private static JSONArray embedOpenAI(ApiEndpointInfo resolved, String model, String text)
            throws IOException, InterruptedException {
        JSONObject body = new JSONObject();
        body.put("model", model);
        body.put("input", text);

        HttpRequest.Builder b = HttpRequest.newBuilder()
                .uri(URI.create(buildOpenAIUrl(resolved, "/v1/embeddings")))
                .timeout(TAGS_TIMEOUT)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8));
        applyAuth(b, resolved);

        HttpResponse<String> resp = CLIENT.send(b.build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));

        if (resp.statusCode() / 100 != 2) {
            throw new IOException("/v1/embeddings returned HTTP " + resp.statusCode()
                    + " from " + resolved.name + ": " + resp.body());
        }

        JSONObject oai = new JSONObject(resp.body());
        JSONArray data = oai.optJSONArray("data");
        if (data != null && data.length() > 0) {
            JSONObject first = data.optJSONObject(0);
            if (first != null) {
                JSONArray emb = first.optJSONArray("embedding");
                if (emb != null && emb.length() > 0) return emb;
            }
        }
        throw new IOException("Failed to parse /v1/embeddings response: " + resp.body());
    }

    // ============================================================
    //  /api/chat  ||  /v1/chat/completions  (streaming)
    // ============================================================

    interface StreamHandler {
        void onLine(String line);
        void onEnd();
        void onError(Throwable t);
    }

    static void chatStream(JSONObject requestBody, StreamHandler handler, BooleanSupplier isCancelled) {
        chatStream(null, requestBody, handler, isCancelled);
    }

    static void chatStream(ApiEndpointInfo ep, JSONObject requestBody,
                           StreamHandler handler, BooleanSupplier isCancelled) {
        ApiEndpointInfo resolved = resolveEndpoint(ep);
        if (resolved.isOpenAI()) {
            chatStreamOpenAI(resolved, requestBody, handler, isCancelled);
        } else {
            chatStreamOllama(resolved, requestBody, handler, isCancelled);
        }
    }

    // ------------------------------------------------------------
    //  Ollama: нативный NDJSON
    // ------------------------------------------------------------

    private static void chatStreamOllama(ApiEndpointInfo resolved, JSONObject requestBody,
                                         StreamHandler handler, BooleanSupplier isCancelled) {
        try {
            HttpRequest.Builder b = HttpRequest.newBuilder()
                    .uri(URI.create(resolved.url + "/api/chat"))
                    .timeout(CHAT_TIMEOUT)
                    .header("Content-Type", "application/json")
                    .header("Accept", "application/x-ndjson")
                    .POST(HttpRequest.BodyPublishers.ofString(
                            requestBody.toString(), StandardCharsets.UTF_8));
            applyAuth(b, resolved);

            HttpResponse<InputStream> resp = CLIENT.send(b.build(),
                    HttpResponse.BodyHandlers.ofInputStream());

            if (resp.statusCode() / 100 != 2) {
                String text;
                try (InputStream is = resp.body()) {
                    text = Http.readBody(is, 64 * 1024);
                }
                handler.onError(new IOException("/api/chat returned HTTP " + resp.statusCode()
                        + " from " + resolved.name + ": " + text));
                return;
            }

            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(resp.body(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (isCancelled != null && isCancelled.getAsBoolean()) {
                        Log.info(LogSubsystem.OLLAMA, "Ollama stream cancelled by client");
                        break;
                    }
                    if (line.isEmpty()) continue;
                    handler.onLine(line);
                }
            }
            handler.onEnd();
        } catch (Throwable t) {
            handler.onError(t);
        }
    }

    // ------------------------------------------------------------
    //  OpenAI-совместимый: SSE → нормализация в NDJSON-строки Ollama
    // ------------------------------------------------------------

    private static final class ToolCallAcc {
        String name = "";
        StringBuilder args = new StringBuilder();
    }

    private static void chatStreamOpenAI(ApiEndpointInfo ep, JSONObject ollamaReq,
                                         StreamHandler handler, BooleanSupplier isCancelled) {
        try {
            String model = ollamaReq.optString("model", "");

            JSONObject oaiReq = new JSONObject();
            oaiReq.put("model", model);
            oaiReq.put("stream", true);
            if (ollamaReq.has("temperature")) {
                oaiReq.put("temperature", ollamaReq.optDouble("temperature", 0.7));
            }
            JSONArray tools = ollamaReq.optJSONArray("tools");
            if (tools != null && tools.length() > 0) {
                oaiReq.put("tools", tools);
            }

            // messages: Ollama-формат → OpenAI-формат
            JSONArray oaMsgs = new JSONArray();
            JSONArray inMsgs = ollamaReq.optJSONArray("messages");
            if (inMsgs != null) {
                for (int i = 0; i < inMsgs.length(); i++) {
                    JSONObject m = inMsgs.optJSONObject(i);
                    if (m == null) continue;
                    oaMsgs.put(translateMessageToOpenAI(m));
                }
            }
            oaiReq.put("messages", oaMsgs);

            // DeepSeek reasoning: если think=true, добавляем их флаги
            boolean think = ollamaReq.optBoolean("think", false);
            boolean isDeepSeek = ep.url.toLowerCase(Locale.ROOT).contains("deepseek")
                    || model.toLowerCase(Locale.ROOT).startsWith("deepseek");
            if (think && isDeepSeek) {
                oaiReq.put("thinking", new JSONObject().put("type", "enabled"));
                oaiReq.put("reasoning_effort", "high");
            }

            HttpRequest.Builder b = HttpRequest.newBuilder()
                    .uri(URI.create(buildOpenAIUrl(ep, "/v1/chat/completions")))
                    .timeout(CHAT_TIMEOUT)
                    .header("Content-Type", "application/json")
                    .header("Accept", "text/event-stream")
                    .POST(HttpRequest.BodyPublishers.ofString(
                            oaiReq.toString(), StandardCharsets.UTF_8));
            applyAuth(b, ep);

            HttpResponse<InputStream> resp = CLIENT.send(b.build(),
                    HttpResponse.BodyHandlers.ofInputStream());

            if (resp.statusCode() / 100 != 2) {
                String text;
                try (InputStream is = resp.body()) {
                    text = Http.readBody(is, 64 * 1024);
                }
                handler.onError(new IOException("/v1/chat/completions returned HTTP "
                        + resp.statusCode() + " from " + ep.name + ": " + text));
                return;
            }

            Map<Integer, ToolCallAcc> toolAcc = new LinkedHashMap<>();

            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(resp.body(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (isCancelled != null && isCancelled.getAsBoolean()) {
                        Log.info(LogSubsystem.OLLAMA, "OpenAI stream cancelled by client");
                        break;
                    }
                    String t = line.trim();
                    if (t.isEmpty() || t.startsWith(":")) continue;
                    if (!t.startsWith("data:")) continue;

                    String payload = t.substring(5).trim();
                    if (payload.equals("[DONE]")) break;

                    JSONObject chunk;
                    try {
                        chunk = new JSONObject(payload);
                    } catch (Exception e) {
                        Log.warn(LogSubsystem.OLLAMA, "bad SSE chunk: " + payload);
                        continue;
                    }

                    if (chunk.has("error")) {
                        JSONObject err = chunk.optJSONObject("error");
                        String msg = err != null
                                ? err.optString("message", err.toString())
                                : chunk.optString("error");
                        handler.onError(new IOException("OpenAI error: " + msg));
                        return;
                    }

                    JSONArray choices = chunk.optJSONArray("choices");
                    if (choices == null || choices.length() == 0) continue;

                    JSONObject choice = choices.optJSONObject(0);
                    if (choice == null) continue;

                    JSONObject delta = choice.optJSONObject("delta");
                    if (delta != null) {
                        String reasoning = delta.optString("reasoning_content", "");
                        if (!reasoning.isEmpty()) {
                            emitOllamaChunk(handler, "", reasoning, null);
                        }
                        String content = delta.optString("content", "");
                        if (!content.isEmpty()) {
                            emitOllamaChunk(handler, content, "", null);
                        }
                        JSONArray tcs = delta.optJSONArray("tool_calls");
                        if (tcs != null) {
                            for (int i = 0; i < tcs.length(); i++) {
                                JSONObject tc = tcs.optJSONObject(i);
                                if (tc == null) continue;
                                int idx = tc.optInt("index", i);
                                ToolCallAcc acc = toolAcc.get(idx);
                                if (acc == null) {
                                    acc = new ToolCallAcc();
                                    toolAcc.put(idx, acc);
                                }
                                JSONObject fn = tc.optJSONObject("function");
                                if (fn != null) {
                                    String nm = fn.optString("name", "");
                                    if (!nm.isEmpty()) acc.name = nm;
                                    String args = fn.optString("arguments", "");
                                    if (!args.isEmpty()) acc.args.append(args);
                                }
                            }
                        }
                    }

                    String finish = choice.optString("finish_reason", "");
                    if (!finish.isEmpty() && !"null".equals(finish)) {
                        flushToolCalls(handler, toolAcc);
                    }
                }

                // На случай, если finish_reason не пришёл, но tool_calls накоплены
                flushToolCalls(handler, toolAcc);
            }

            handler.onEnd();
        } catch (Throwable t) {
            handler.onError(t);
        }
    }

    private static void flushToolCalls(StreamHandler handler, Map<Integer, ToolCallAcc> toolAcc) {
        if (toolAcc.isEmpty()) return;

        JSONArray tcArr = new JSONArray();
        for (ToolCallAcc acc : toolAcc.values()) {
            if (acc.name == null || acc.name.isEmpty()) continue;

            JSONObject fn = new JSONObject();
            fn.put("name", acc.name);
            try {
                String raw = acc.args.toString().trim();
                fn.put("arguments", raw.isEmpty() ? new JSONObject() : new JSONObject(raw));
            } catch (Exception e) {
                fn.put("arguments", new JSONObject());
            }

            JSONObject tc = new JSONObject();
            tc.put("type", "function");
            tc.put("function", fn);
            tcArr.put(tc);
        }
        toolAcc.clear();
        if (tcArr.length() == 0) return;

        emitOllamaChunk(handler, "", "", tcArr);
    }

    private static void emitOllamaChunk(StreamHandler handler,
                                        String content, String thinking, JSONArray toolCalls) {
        JSONObject msg = new JSONObject();
        msg.put("role", "assistant");
        if (content != null && !content.isEmpty()) msg.put("content", content);
        if (thinking != null && !thinking.isEmpty()) msg.put("thinking", thinking);
        if (toolCalls != null && toolCalls.length() > 0) msg.put("tool_calls", toolCalls);

        JSONObject chunk = new JSONObject();
        chunk.put("message", msg);
        chunk.put("done", false);
        handler.onLine(chunk.toString());
    }

    // ------------------------------------------------------------
    //  Трансляция сообщений Ollama → OpenAI
    // ------------------------------------------------------------

    private static JSONObject translateMessageToOpenAI(JSONObject om) {
        JSONObject out = new JSONObject();

        String role = om.optString("role", "user");
        out.put("role", role);

        String content = om.optString("content", "");
        JSONArray images = om.optJSONArray("images");

        if (images != null && images.length() > 0) {
            JSONArray parts = new JSONArray();
            if (!content.isEmpty()) {
                parts.put(new JSONObject().put("type", "text").put("text", content));
            }
            for (int i = 0; i < images.length(); i++) {
                String b64 = images.optString(i, "");
                if (b64.isEmpty()) continue;
                String mime = guessImageMime(b64);
                JSONObject iu = new JSONObject();
                iu.put("type", "image_url");
                iu.put("image_url", new JSONObject()
                        .put("url", "data:" + mime + ";base64," + b64));
                parts.put(iu);
            }
            out.put("content", parts);
        } else {
            out.put("content", content);
        }

        // assistant с tool_calls (если оркестратор положит в историю)
        JSONArray tcs = om.optJSONArray("tool_calls");
        if (tcs != null && tcs.length() > 0) {
            JSONArray outTc = new JSONArray();
            for (int i = 0; i < tcs.length(); i++) {
                JSONObject tc = tcs.optJSONObject(i);
                if (tc == null) continue;

                JSONObject fn = tc.optJSONObject("function");
                if (fn == null) continue;

                JSONObject outT = new JSONObject();
                outT.put("id", "call_" + System.nanoTime() + "_" + i);
                outT.put("type", "function");

                JSONObject outFn = new JSONObject();
                outFn.put("name", fn.optString("name", ""));

                Object a = fn.opt("arguments");
                if (a instanceof JSONObject) {
                    outFn.put("arguments", ((JSONObject) a).toString());
                } else {
                    String s = fn.optString("arguments", "{}");
                    outFn.put("arguments", s.isEmpty() ? "{}" : s);
                }

                outT.put("function", outFn);
                outTc.put(outT);
            }
            if (outTc.length() > 0) out.put("tool_calls", outTc);
        }

        // tool-результат (на будущее)
        String tcid = om.optString("tool_call_id", "");
        if (!tcid.isEmpty()) out.put("tool_call_id", tcid);

        return out;
    }

    private static String guessImageMime(String base64) {
        try {
            byte[] head = Base64.getDecoder().decode(
                    base64.length() > 32 ? base64.substring(0, 32) : base64);
            if (head.length >= 8) {
                if ((head[0] & 0xFF) == 0x89 && head[1] == 'P' && head[2] == 'N' && head[3] == 'G')
                    return "image/png";
                if ((head[0] & 0xFF) == 0xFF && (head[1] & 0xFF) == 0xD8)
                    return "image/jpeg";
                if (head[0] == 'G' && head[1] == 'I' && head[2] == 'F')
                    return "image/gif";
                if (head[0] == 'R' && head[1] == 'I' && head[2] == 'F' && head[3] == 'F'
                        && head[8] == 'W' && head[9] == 'E' && head[10] == 'B' && head[11] == 'P')
                    return "image/webp";
            }
        } catch (Exception ignored) {}
        return "image/png";
    }

    // ============================================================
    //  Helpers
    // ============================================================

    private static void applyAuth(HttpRequest.Builder b, ApiEndpointInfo ep) {
        if (ep != null && ep.apiKey != null && !ep.apiKey.isEmpty()) {
            b.header("Authorization", "Bearer " + ep.apiKey);
        }
    }

    /** URL для OpenAI-совместимого API: base + /v1/...; если base уже кончается на /v1 — не дублируем. */
    private static String buildOpenAIUrl(ApiEndpointInfo ep, String path) {
        String base = ep.url;
        if (base.endsWith("/v1")) base = base.substring(0, base.length() - 3);
        return base + path;
    }

    private static boolean endpointLikelySupportsEmbeddings(ApiEndpointInfo ep) {
        if (ep == null) return false;
        String u = ep.url.toLowerCase(Locale.ROOT);
        // DeepSeek API не имеет /embeddings.
        if (u.contains("deepseek")) return false;
        return true;
    }

    private static ApiEndpointInfo findOllamaEndpoint() {
        ApiEndpointInfo preferred = null;
        for (ApiEndpointInfo ep : ApiEndpointRegistry.list()) {
            if (ep.isOllama()) {
                if ("local".equals(ep.name)) return ep;
                if (preferred == null) preferred = ep;
            }
        }
        if (preferred != null) return preferred;
        // fallback — синтетический local из cfg.ollama_url
        return new ApiEndpointInfo("local", AppConfig.current().ollamaUrl, "", "runtime");
    }
}