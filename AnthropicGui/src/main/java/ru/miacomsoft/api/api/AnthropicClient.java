package ru.miacomsoft.api.api;

import org.json.JSONArray;
import org.json.JSONObject;
import ru.miacomsoft.api.AppConfig;
import ru.miacomsoft.api.model.Attachment;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.function.Consumer;

public class AnthropicClient {

    private final HttpClient client;

    public AnthropicClient() {
        this.client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build();
    }

    // ============================================================
    //  Загрузка файла на сервер
    // ============================================================

    /**
     * Загружает файл на API-шлюз.
     * Ожидается, что шлюз принимает POST {apiOrigin}/anthropic/v1/files
     * с JSON {filename, mime_type, data(base64)} и возвращает {id} (или {file_id}).
     * При необходимости подстройте endpoint/формат под ваш сервер.
     */
    public void uploadFile(Attachment att,
                           Consumer<String> onSuccess,
                           Consumer<Throwable> onError) {
        AppConfig cfg = AppConfig.getInstance();
        try {
            byte[] fileBytes = Files.readAllBytes(att.getFile().toPath());
            String base64 = Base64.getEncoder().encodeToString(fileBytes);

            String mime = Files.probeContentType(att.getFile().toPath());
            if (mime == null) mime = "application/octet-stream";

            JSONObject body = new JSONObject();
            body.put("filename", att.getFile().getName());
            body.put("mime_type", mime);
            body.put("data", base64);

            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(cfg.getApiOrigin() + "/anthropic/v1/files"))
                    .header("Content-Type", "application/json")
                    .header("x-api-key", cfg.getApiKey())
                    .POST(HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8))
                    .build();

            client.sendAsync(request, HttpResponse.BodyHandlers.ofString())
                    .thenAccept(response -> {
                        if (response.statusCode() < 200 || response.statusCode() >= 300) {
                            onError.accept(new RuntimeException(
                                    "Upload failed: HTTP " + response.statusCode()
                                            + " " + response.body()));
                            return;
                        }
                        try {
                            JSONObject json = new JSONObject(response.body());
                            String id = json.optString("id", "");
                            if (id.isEmpty()) id = json.optString("file_id", "");
                            if (id.isEmpty()) {
                                onError.accept(new RuntimeException(
                                        "Upload response has no id: " + response.body()));
                                return;
                            }
                            onSuccess.accept(id);
                        } catch (Exception e) {
                            onError.accept(e);
                        }
                    })
                    .exceptionally(t -> { onError.accept(t); return null; });
        } catch (Exception e) {
            onError.accept(e);
        }
    }

    // ============================================================
    //  Отправка сообщения (с вложениями)
    // ============================================================

    public void sendMessageStream(String userMessage,
                                  List<Attachment> attachments,
                                  Consumer<String> onDelta,
                                  Runnable onComplete,
                                  Consumer<Throwable> onError) {

        AppConfig cfg = AppConfig.getInstance();

        JSONObject body = new JSONObject();
        body.put("model", cfg.getModel());
        body.put("system", cfg.getSystemPrompt());
        body.put("stream", true);
        body.put("max_tokens", 4096);
        body.put("temperature", cfg.getTemperature());

        Object content = buildContent(userMessage, attachments);

        JSONArray messages = new JSONArray();
        messages.put(new JSONObject()
                .put("role", "user")
                .put("content", content));
        body.put("messages", messages);

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(cfg.getApiOrigin() + "/anthropic/v1/messages"))
                .header("Content-Type", "application/json")
                .header("x-api-key", cfg.getApiKey())
                .POST(HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8))
                .build();

        client.sendAsync(request, HttpResponse.BodyHandlers.ofLines())
                .thenAccept(response -> {
                    if (response.statusCode() != 200) {
                        onError.accept(new RuntimeException("HTTP error: " + response.statusCode()));
                        return;
                    }

                    response.body().forEach(line -> {
                        if (line.startsWith("data: ")) {
                            String jsonStr = line.substring(6).trim();
                            if (jsonStr.isEmpty()) return;

                            try {
                                JSONObject event = new JSONObject(jsonStr);
                                String type = event.optString("type");

                                if ("content_block_delta".equals(type)) {
                                    JSONObject delta = event.optJSONObject("delta");
                                    if (delta != null && "text_delta".equals(delta.optString("type"))) {
                                        onDelta.accept(delta.optString("text"));
                                    }
                                } else if ("message_stop".equals(type)) {
                                    onComplete.run();
                                }
                            } catch (Exception ignored) {}
                        }
                    });
                })
                .exceptionally(throwable -> {
                    onError.accept(throwable);
                    return null;
                });
    }

    // Совместимость со старым вызовом (без вложений)
    public void sendMessageStream(String userMessage,
                                  Consumer<String> onDelta,
                                  Runnable onComplete,
                                  Consumer<Throwable> onError) {
        sendMessageStream(userMessage, List.of(), onDelta, onComplete, onError);
    }

    // ============================================================
    //  Сборка content для запроса
    // ============================================================

    private Object buildContent(String text, List<Attachment> attachments) {
        boolean hasAttachments = attachments != null && !attachments.isEmpty();
        if (!hasAttachments) {
            return text == null ? "" : text;
        }

        JSONArray blocks = new JSONArray();
        if (text != null && !text.isEmpty()) {
            blocks.put(new JSONObject().put("type", "text").put("text", text));
        }
        for (Attachment att : attachments) {
            if (att.getServerId() == null) continue;
            if (att.isImage()) {
                blocks.put(new JSONObject()
                        .put("type", "image")
                        .put("source", new JSONObject()
                                .put("type", "file")
                                .put("file_id", att.getServerId())));
            } else {
                blocks.put(new JSONObject()
                        .put("type", "text")
                        .put("text", "[Attached file: " + att.getFile().getName()
                                + " (file_id: " + att.getServerId() + ")]"));
            }
        }
        // Если остался ровно один текстовый блок — отправляем строкой (совместимо с простыми прокси)
        if (blocks.length() == 1
                && "text".equals(blocks.getJSONObject(0).optString("type"))) {
            return blocks.getJSONObject(0).getString("text");
        }
        return blocks;
    }
}