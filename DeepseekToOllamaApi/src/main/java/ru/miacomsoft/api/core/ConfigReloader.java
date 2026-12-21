package ru.miacomsoft.api.core;

import ru.miacomsoft.api.db.DbRegistry;
import ru.miacomsoft.api.memory.MemoryService;
import ru.miacomsoft.api.utils.AppConfig;
import ru.miacomsoft.api.utils.Log;
import ru.miacomsoft.api.utils.LogSubsystem;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.attribute.FileTime;
import java.util.List;

/**
 * Горячая перезагрузка config.json без перезапуска приложения.
 *
 * Что перезагружается НА ЛЕТУ:
 *   - все поля AppConfig (порт, url, model, api_keys, permissions,
 *     allow_*, system_prompt, temperature, max_file_storage_mb, ...);
 *   - реестры DbRegistry, DirectoryRegistry, ApiEndpointRegistry
 *     (с наложением поверх записей из долговременной памяти — как на старте);
 *   - MemoryService.embeddingModel, memoryTopK/MinScore (читаются
 *     динамически при каждом вызове — через AppConfig.current());
 *   - workspace_dir (ensureWorkspace);
 *   - активный endpoint: если он исчез из конфига — сброс на first/default + unpin.
 *
 * Что НЕ перезагружается (требует рестарта — выдаётся warning):
 *   - port (HTTP-listener уже связан с сокетом);
 *   - vosk_model_path / vosk_sample_rate (модель ASR загружена в RAM);
 *   - memory_db_path (SQLite connection открыт);
 *
 * Использование:
 *   1) Автоматически — фоновый watcher (startWatcher/stopWatcher).
 *   2) Вручную — команда `config: reload` (вызывает reload()).
 */
public final class ConfigReloader {

    /** Интервал опроса файла в фоновом watcher'е. */
    private static final long POLL_MS = 1500L;

    /** Пауза после последнего изменения файла (защита от частичной записи). */
    private static final long DEBOUNCE_MS = 600L;

    private static final Object LOCK = new Object();

    private static volatile Thread watcherThread;
    private static volatile boolean running = false;

    /** Отпечаток последнего УСПЕШНО применённого файла. */
    private static volatile String lastFingerprint = null;

    /** Момент последнего обнаруженного изменения (для дебаунса). */
    private static volatile long lastChangeSeenAt = 0L;

    private ConfigReloader() {}

    // ============================================================
    //  Результат
    // ============================================================

    public static final class Outcome {
        public final boolean ok;
        public final String error;
        public final List<String> changed;
        public final List<String> warnings;

        // состояние после reload (для отчёта)
        public final int endpointsCount;
        public final int dbCount;
        public final int dirsCount;
        public final String activeEndpoint;
        public final String activeModel;
        public final boolean pinned;
        public final String workspaceDir;
        public final String source;

        private Outcome(boolean ok, String error, List<String> changed, List<String> warnings,
                        int endpointsCount, int dbCount, int dirsCount,
                        String activeEndpoint, String activeModel, boolean pinned,
                        String workspaceDir, String source) {
            this.ok = ok;
            this.error = error;
            this.changed = changed == null ? List.of() : List.copyOf(changed);
            this.warnings = warnings == null ? List.of() : List.copyOf(warnings);
            this.endpointsCount = endpointsCount;
            this.dbCount = dbCount;
            this.dirsCount = dirsCount;
            this.activeEndpoint = activeEndpoint;
            this.activeModel = activeModel;
            this.pinned = pinned;
            this.workspaceDir = workspaceDir;
            this.source = source;
        }

        static Outcome fail(String error) {
            return new Outcome(false, error, null, null, 0, 0, 0, null, null, false, null, null);
        }
    }

    // ============================================================
    //  Ручной reload (используется ConfigCommand и watcher'ом)
    // ============================================================

    public static Outcome reload() {
        return reload(false);
    }

    /**
     * @param fromWatcher true — логировать с префиксом "watcher:",
     *                    не дублировать сообщения при первом применении.
     */
    public static Outcome reload(boolean fromWatcher) {
        synchronized (LOCK) {
            AppConfig.ReloadResult rr;
            try {
                rr = AppConfig.reload();
            } catch (Exception e) {
                String msg = "config reload failed: " + e.getMessage();
                Log.warn(LogSubsystem.CONFIG, (fromWatcher ? "watcher: " : "") + msg);
                return Outcome.fail(msg);
            }

            if (!rr.ok) {
                // Ошибка парсинга (например, файл ещё пишется) — не критично,
                // попробуем на следующей итерации watcher'а.
                Log.warn(LogSubsystem.CONFIG,
                        (fromWatcher ? "watcher: " : "") + "reload skipped: " + rr.error);
                return Outcome.fail(rr.error);
            }

            AppConfig cfg = AppConfig.current();

            // 1) Реестры из config.json
            ApiEndpointRegistry.loadFromJson(cfg.apiEndpoints);
            DbRegistry.loadFromJson(cfg.dbConnections);
            DirectoryRegistry.loadFromJson(cfg.namedDirectories);

            // 2) Наложение памяти (как на старте: memory перекрывает config)
            if (MemoryService.enabled()) {
                try {
                    MemoryService.rehydrateDbConnections();
                    MemoryService.rehydrateNamedDirectories();
                    MemoryService.rehydrateApiEndpoints();
                } catch (Exception e) {
                    Log.warn(LogSubsystem.CONFIG,
                            "memory rehydrate failed during reload: " + e.getMessage());
                }
            }

            // 3) Гарантировать хотя бы один endpoint (local из cfg.ollamaUrl)
            if (ApiEndpointRegistry.isEmpty()) {
                ApiEndpointInfo local = new ApiEndpointInfo(
                        RuntimeState.DEFAULT_ENDPOINT_NAME,
                        cfg.ollamaUrl, "", "config");
                ApiEndpointRegistry.put(local);
                Log.info(LogSubsystem.CONFIG,
                        "reload: no api_endpoints in config → synthesized '"
                                + RuntimeState.DEFAULT_ENDPOINT_NAME + "' from ollama_url");
            }

            // 4) Валидация активного endpoint
            String activeEp = RuntimeState.getActiveEndpointName();
            if (ApiEndpointRegistry.get(activeEp) == null) {
                String first = ApiEndpointRegistry.firstEndpointName();
                if (first != null) {
                    RuntimeState.setActiveEndpointName(first);
                    Log.info(LogSubsystem.CONFIG,
                            "reload: active endpoint '" + activeEp
                                    + "' no longer exists → switched to '" + first + "'");
                } else {
                    RuntimeState.clearActiveEndpoint();
                }
                // Если модель была зафиксирована — снимаем pin (его endpoint исчез)
                RuntimeState.unpinModel();
            }

            // 5) Embedding-модель (используется MemoryService)
            try {
                MemoryService.setEmbeddingModel(cfg.embeddingModel);
            } catch (Exception ignored) { }

            // 6) Workspace (создать каталог, нормализовать путь)
            try {
                AppConfig.ensureWorkspace();
            } catch (Exception e) {
                Log.warn(LogSubsystem.CONFIG, "ensureWorkspace failed: " + e.getMessage());
            }

            String src = cfg.sourcePath == null ? "<defaults>" : cfg.sourcePath;
            Log.info(LogSubsystem.CONFIG,
                    (fromWatcher ? "watcher: " : "")
                            + "config applied: " + src
                            + ", changed=" + rr.changed.size()
                            + ", warnings=" + rr.warnings.size()
                            + ", endpoints=" + ApiEndpointRegistry.size()
                            + ", db=" + DbRegistry.size()
                            + ", dirs=" + DirectoryRegistry.size()
                            + ", active=" + RuntimeState.getActiveEndpointName()
                            + "/" + RuntimeState.getActiveModel());

            return new Outcome(true, null, rr.changed, rr.warnings,
                    ApiEndpointRegistry.size(),
                    DbRegistry.size(),
                    DirectoryRegistry.size(),
                    RuntimeState.getActiveEndpointName(),
                    RuntimeState.getActiveModel(),
                    RuntimeState.isModelPinned(),
                    cfg.workspaceDir,
                    src);
        }
    }

    // ============================================================
    //  Watcher
    // ============================================================

    public static boolean isWatching() {
        return running;
    }

    /**
     * Запускает фоновый watcher config.json. Идемпотентно.
     * Если текущий конфиг не имеет sourcePath (запуск на defaults) —
     * watcher не стартует.
     */
    public static synchronized void startWatcher() {
        if (running) return;

        AppConfig cfg = AppConfig.current();
        if (cfg == null || cfg.sourcePath == null || cfg.sourcePath.isBlank()) {
            Log.warn(LogSubsystem.CONFIG,
                    "watcher: no source file (running on defaults) — hot-reload disabled");
            return;
        }

        final Path path = Paths.get(cfg.sourcePath);
        if (!Files.isRegularFile(path)) {
            Log.warn(LogSubsystem.CONFIG,
                    "watcher: config file not found: " + path + " — hot-reload disabled");
            return;
        }

        lastFingerprint = fingerprint(path);
        lastChangeSeenAt = 0L;
        running = true;

        Thread t = new Thread(() -> watchLoop(path), "config-watcher");
        t.setDaemon(true);
        watcherThread = t;
        t.start();

        Log.info(LogSubsystem.CONFIG,
                "watcher: started (file=" + path.toAbsolutePath()
                        + ", poll=" + POLL_MS + "ms, debounce=" + DEBOUNCE_MS + "ms)");
    }

    public static synchronized void stopWatcher() {
        if (!running) return;
        running = false;
        Thread t = watcherThread;
        if (t != null) t.interrupt();
        watcherThread = null;
        Log.info(LogSubsystem.CONFIG, "watcher: stopped");
    }

    private static void watchLoop(Path path) {
        while (running) {
            try {
                Thread.sleep(POLL_MS);
            } catch (InterruptedException e) {
                if (!running) return;
                Thread.currentThread().interrupt();
                return;
            }

            try {
                if (!Files.isRegularFile(path)) continue;

                String fp = fingerprint(path);
                if (fp == null) continue;
                if (fp.equals(lastFingerprint)) continue;

                // Файл изменился. Дебаунс — ждём паузу после последнего изменения.
                long now = System.currentTimeMillis();
                if (lastChangeSeenAt == 0L) {
                    // Первое обнаружение изменения — запомним момент и подождём DEBOUNCE_MS.
                    lastChangeSeenAt = now;
                    continue;
                }
                if (now - lastChangeSeenAt < DEBOUNCE_MS) {
                    continue;
                }

                // Дебаунс выдержан — пробуем применить.
                Outcome o = reload(true);
                if (o.ok) {
                    // Успех: фиксируем отпечаток и сбрасываем таймер.
                    lastFingerprint = fp;
                    lastChangeSeenAt = 0L;
                } else {
                    // Parse error (файл ещё пишется?) — оставляем lastFingerprint как есть,
                    // попробуем на следующей итерации. Сбрасываем lastChangeSeenAt,
                    // чтобы снова выдержать дебаунс.
                    lastChangeSeenAt = 0L;
                }

            } catch (Throwable t) {
                Log.warn(LogSubsystem.CONFIG, "watcher loop error: " + t.getMessage());
            }
        }
    }

    /** mtime + size — дешёвый детектор изменений. */
    private static String fingerprint(Path path) {
        try {
            FileTime mtime = Files.getLastModifiedTime(path);
            long size = Files.size(path);
            return mtime.toMillis() + ":" + size;
        } catch (IOException e) {
            return null;
        }
    }
}