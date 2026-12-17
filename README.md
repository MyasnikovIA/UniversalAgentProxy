# UniversalAgentProxy

Монорепозиторий из трёх независимых приложений, объединённых общей идеей: **полный контроль над общением с LLM — от клиента до локальной модели, без привязки к одному вендору**.

| Каталог | Что это | Стек |
|---|---|---|
| **`ChatDemoNodeJS/`** | Полнофункциональный веб-клиент чата для Anthropic-совместимых API (DeepSeek, Ollama через прокси, любой эндпоинт). Работает **полностью в браузере**, без серверной части. | React 18 + TypeScript + rspack |
| **`DeepseekToOllamaApi/`** | HTTP-шлюз: Anthropic Messages API ↔ Ollama `/api/chat`, плюс оркестратор инструментов, долговременная память (RAG), Python-сессия, доступ к БД, анализ T-MIS форм, TTS/ASR. | Java 21 + org.json |
| **`AnthropicGui/`** | Простой десктопный клиент на Swing для того же Anthropic API. Минимум зависимостей, работает поверх того же `apiOrigin`. | Java 21 + Swing + FlatLaf + commonmark |

---

## 💡 Зачем этот репозиторий

Три проекта в одном репозитории — это не три разрозненные поделки, а **один стек для полного контроля над общением с LLM**: от клиента до локальной модели, без привязки к вендору.

Началось всё с простой потребности: **работать с LLM так, как нужно мне**, а не так, как предлагает вендор. Облачные чаты не дают контроля — данные уходят вендору, нельзя подключить локальную модель, нельзя настроить внешний вид и поведение. «Голые» API-клиенты дают контроль, но не дают UX. Мне нужно было **и то, и другое**.

Три проекта закрывают три разные потребности:

- **`ChatDemoNodeJS`** — основной клиент. Взят **готовый статический чат-демо от DeepSeek** (`deepseek-ai/chat-demo`) как основа и **дописан недостающий функционал**, который нужен для работы:
  - **автоозвучивание текста** — TTS/ASR (кнопка «прочитать вслух», голосовой ввод, живой спектр записи);
  - **возможность подключать произвольные LLM по адресу** — настраиваемый `apiOrigin` прямо в UI (облако DeepSeek, локальная Ollama через шлюз, корпоративный прокси, любой Anthropic-совместимый эндпоинт);
  - **внешний вид** — светлая/тёмная/системная темы, адаптивная вёрстка, кастомные стили.
  
  Это то, чем я пользуюсь каждый день.

- **`DeepseekToOllamaApi`** — шлюз. Чтобы клиент мог работать с **локальной моделью** (Ollama) и корпоративными эндпоинтами через тот же Anthropic-совместимый API, плюс агентные возможности (инструменты, память, Python, БД, TTS/ASR, анализ форм). Без него `ChatDemoNodeJS` умеет говорить только с облаком.

- **`AnthropicGui`** — минимальный десктоп-клиент. Чтобы проверить шлюз **без браузера** (если `ChatDemoNodeJS` не работает, а `AnthropicGui` работает — проблема в браузере/CORS; наоборот — в прокси) и иметь отправную точку для своих интеграций.

**Почему всё в одном репозитории.** Все три проекта разделяют один и тот же контракт: Anthropic-совместимый API и общий `apiOrigin`. Они развиваются вместе — клиент и шлюз должны оставаться совместимыми, а `AnthropicGui` служит «контрольным клиентом» для шлюза. Держать их рядом — значит менять протокол в одном месте и сразу проверять во всех трёх. Главная ценность монорепозитория: **вы контролируете и клиент, и шлюз, и данные — а модель может быть любой**.

---

# 🌟 Проект 1 — `ChatDemoNodeJS/` (главный продукт)

## Зачем это было сделано

**Отправная точка — готовое демо от DeepSeek.** У DeepSeek есть статический чат-демо (`deepseek-ai/chat-demo`), который уже умел базовый чат с их API. Я взял его как основу и **дописал то, чего мне не хватало для работы**:

- **автоозвучивание текста** — TTS (кнопка «прочитать вслух») и ASR (голосовой ввод), с живым спектром записи;
- **возможность подключать произвольные LLM по адресу** — настраиваемый `apiOrigin` в UI: облако DeepSeek, локальная Ollama через шлюз проекта 2, корпоративный прокси, любой Anthropic-совместимый эндпоинт;
- **внешний вид** — светлая/тёмная/системная темы, адаптивная вёрстка, кастомные стили.

А дальше — общая логика: на рынке есть два полюса.

1. **Облачные чаты** (chat.deepseek.com, ChatGPT и т.п.) — удобно, но:
   - ваши диалоги, вложения и промпты уходят вендору;
   - нет гибкости: нельзя подменить модель, нельзя подкрутить system prompt до байта, нельзя подключить локальную модель;
   - нельзя хранить историю у себя;
   - вложения и голос — по остаточному принципу;
   - API-ключ и настройки не всегда под вашим контролем.

2. **«Голые» API-клиенты** (curl, Playground, простые обёртки) — контроль есть, но:
   - нет стриминга с человеческим UX (дерево веток, regenerate, edit);
   - нет вложений, голоса, Markdown с Mermaid/KaTeX, подсветки кода;
   - нет истории и её импорта/экспорта;
   - нет мобильной вёрстки;
   - каждая мелочь пишется с нуля.

`ChatDemoNodeJS` закрывает **разрыв** между этими полюсами: это **UX уровня облачных чатов** поверх **API, который вы контролируете** — облачный DeepSeek, локальный Ollama через прокси, корпоративный прокси, что угодно. Один и тот же клиент, один и тот же UX — но данные и запросы идут туда, куда **вы** укажете.

## Почему стоит использовать

### 🎯 Ключевая возможность: изменяемый источник API

В приложении **нет жёстко прописанного адреса**. Пользователь может указать любой Anthropic-совместимый эндпоинт прямо в UI:

**Настройки → Данные → API URL** (`SettingsDialog` → вкладка `data`):

- поле `ApiOriginField` (`components/settings/ApiKeyField.tsx`) — тот самый контрол рядом с API Key;
- показывает текущий адрес моноширинным шрифтом, по кнопке ✏️ открывается поле ввода;
- сохраняется в `localStorage` под ключом `ChatDemoNodeJS:api-origin`;
- валидация `normalizeApiOrigin()` (`services/settings.ts`):
  - принимает только `http://` и `https://` (если схема не указана — подставляет `https://`);
  - обрезает query-параметры, hash и завершающий `/`;
  - невалидный адрес не сохраняется, показывается ошибка.

Значение по умолчанию — build-time константа `__API_ORIGIN__` (`rspack.config.ts`, по умолчанию `https://api.deepseek.com`). То есть **облако работает из коробки**, а локальный прокси включается одной правкой в настройках — **без перезагрузки страницы**, со следующего же запроса.

Все HTTP-вызовы в `services/api/` читают адрес **в момент запроса** через `getApiOrigin()`:

```ts
// services/api/client.ts
export const getApiOrigin = (): string => useSettings.getState().apiOrigin

// Messages API
`${getApiOrigin()}/anthropic/v1/messages`

// Files API
`${getApiOrigin()}/anthropic/v1/files`

// Проверка ключа
`${getApiOrigin()}/models`

// TTS / ASR
`${getApiOrigin()}/v1/tools/tts`
`${getApiOrigin()}/v1/tools/asr`
```

### Типичные значения API URL

| Источник | API URL |
|---|---|
| Облако DeepSeek | `https://api.deepseek.com` |
| Локальный прокси (проект 2) | `http://127.0.0.1:8082` |
| Прокси из локальной сети (с телефона) | `http://192.168.x.x:8082` |
| Dev-сервер с проксированием | пусто (используется `__API_ORIGIN__`) |

> API Key обязателен для облака, но проект 2 его не проверяет — подойдёт любая непустая строка. В коде по умолчанию стоит `'local-dev'` (`services/settings.ts` → `apiKey: read(KEYS.apiKey) || 'local-dev'`).

### 🧩 Что внутри

#### 💬 Чат и сообщения
- Markdown-рендер (mdast + micromark) с поддержкой GFM, математики (`micromark-extension-llm-math`) и кастомного парсера.
- Блоки кода с подсветкой через Prism — языки загружаются **лениво** (`services/markdown/highlight.ts`), по умолчанию подключены ~40 популярных.
- Mermaid-диаграммы: стриминг рендерится по мере поступления, ошибки не показываются, пока ответ не закончен.
- KaTeX (включая `mhchem`) — подгружается по требованию через `ensureKatex()`.
- Стриминг ответа: SSE-парсер (`services/api/sse.ts`) → инкрементальное обновление блоков (`services/chat/reply.ts` → `applyEvent`) → throttle-рендер (`useThrottleMarkdownRender`, 2× от времени последнего рендера, максимум 2 с).
- **Ветвление ответов**: regenerate / edit-message создают новые ветки, не затирая старые. Переключение версий — стрелками `BranchSwitcher`, с сохранением позиции скролла (`MessageList`).
- Продолжение генерации (`continueReply`) для ответов, остановленных по `max_tokens` или вручную, — с сохранением thinking-блока.
- Копирование ответа и одиночных блоков, кнопка «прочитать вслух».

#### 🤔 Инструменты модели
- **Thinking** (`thinking: enabled`) — отображается отдельной панелью с таймером; блоки `thinking`/`signature` сохраняются в сообщении и (для исторических) не пересылаются обратно.
- **Web search** (`deepseek_web_search`) — режим «умного поиска». В UI показываются:
  - шаги поиска (`SearchRow`) с ротацией запросов, счётчиком результатов и миниатюрами сайтов;
  - шаги открытия страниц (`OpenRow`), поиск по странице (`FindRow`), чтение ссылки (`ReadLinkRow`);
  - правая панель «Search results» (`SearchPanel`) с `SourceCard` — открывается кликом по шагу, закрывается повторным кликом.
- **Read URL** (`deepseek_read_url`) — всегда включён, отдельно от поиска. Ссылки в тексте превращаются в `[citation:N]` с hover-превью (`CitationLink` + `HoverCard`).
- **Safety check**: `{level: 'high'}` в каждом запросе; при `stop_reason: refusal` текст и thinking **отбрасываются**, показывается шаблон отказа (`describeReply`).

#### 📎 Вложения
- Изображения, PDF, DOCX, XLSX, PPTX, тексты, код — белый список расширений в `services/uploadExts.ts` (~400 штук).
- Drag&drop (`useFileDrop` + `DragMask`), вставка из буфера, кнопка «скрепка».
- Максимум 50 файлов; 64 MiB для документов, 32 MiB для `user_data`; **3 параллельных загрузки** в очереди (`enqueueUpload`).
- Большие изображения автоматически ресайзятся по длинной стороне до 4096 px **перед** загрузкой (`resizeUploadImage.ts`).
- Загрузка идёт в `POST /anthropic/v1/files`, полученный `file_id` кешируется в IndexedDB; повторная отправка того же вложения не перезаливает его.
- При ошибке `invalid file_id` / `file data not found` от сервера клиент **сам** перезагружает файл и повторяет запрос (до 2 раз, с экспоненциальной задержкой).
- В превью вложений — прогресс, ошибки с причиной, кнопка «повторить» для сетевых/429/5xx.

#### 🎤 Голос
- **Запись** (`services/speech/recorder.ts`): `getUserMedia` → `AudioContext` на 16 kHz → `ScriptProcessorNode` → WAV (PCM 16-bit mono). Максимум 120 с, при достижении — автостоп.
- **Распознавание**: `POST /v1/tools/asr` (`transcribe`), текст вставляется в позицию курсора.
- **Синтез**: `POST /v1/tools/tts` с `{text, voice_id, format:'pcm', filter_markdown:true}`, ответ — голый PCM 24 kHz. Плеер `readAloud.ts` создаёт `AudioBuffer`-ы по мере прихода чанков и планирует их встык — звук начинается с первого кадра.
- Живой **спектр** записи (`Spectrum.tsx`) — 60 столбиков, логарифмическая раскладка 100–4000 Гц, ресемплинг через `AnalyserNode`.
- Голос выбирается в настройках: `stella` (женский) / `tide` (мужской).

#### 🗂 История и хранилище
- **IndexedDB** (`services/chat/db.ts`, `idb`):
  - `sessions` — сессии целиком (`messages`, `rootMessageId`, ветки через `parentId`/`selectedChildId`);
  - `sessionSummaries` — список без тел сообщений, с индексом `fileIds`;
  - `files` — оригиналы вложений (Blob по локальному `id`);
  - `sessionsStaging`/`filesStaging` — временное хранилище для атомарного импорта.
- Кеш деталей в памяти на 5 сессий, LRU; текущая и генерирующиеся не вытесняются.
- Автосохранение — при `visibilitychange` и `pagehide`, плюс после завершения каждого стрима; несохранённое переживает перезапуск через `unsavedSessions`.
- **Экспорт/импорт ZIP** (`services/chat/history/`): формат `export_format_version: 3`, структура `manifest.json` + `chat_sessions/*.json` + `chat_session_index.json` + `chat_sessions/*_files/`. ZIP32 STORE/DEFLATE, без ZIP64/шифрования/не-ASCII имён. Импорт — через staging-таблицы: если что-то падает, старые данные не трогаются.

#### 🎨 UI / темы / локализация
- Светлая / тёмная / системная темы (`useTheme` + `applyTheme`), CSS-переменные из дизайн-системы (`--dsw-*`).
- `zh-CN` / `en-US` с полным набором строк (`i18n/`), `translate()` читает текущую локаль из zustand.
- Адаптивная вёрстка: на <768 px — мобильный layout с выдвижным drawer-сайдбаром, `visualViewport` для корректной работы с экранной клавиатурой (`useMobileViewport`).
- Toast-уведомления (`Toast`), tooltips (`Tooltip`), модалки (`Modal`), кастомный `Select`, `AnchoredPosition` для всплывающих слоёв.

#### ⚙️ Прочее
- Стек: React 18.3, TypeScript 7, `@rspack` (сборка + dev-server), Zustand, `idb`, `mdast`/`micromark`, `katex`, `mermaid`, `prismjs`, `fflate`.
- **Без серверной части**: всё хранится локально, никаких cookie, никакой телеметрии. API Key и URL лежат в `localStorage` открытым текстом (осознанное решение для demo).
- `initChat()` при старте загружает список сессий, `ensureApiKey()` открывает настройки, если ключа ещё нет.

### Запуск

```bash
cd ChatDemoNodeJS
npm install
npm run dev          # rspack dev-server → http://localhost:8090
npm run build        # статика в dist/
```

Адрес API по умолчанию задаётся на этапе сборки через `__API_ORIGIN__`
(см. `rspack.config.ts`), но его можно переопределить в UI:
**Настройки → Данные → API URL**.

### Настройки приложения (`services/settings.ts`)

| Ключ | Назначение |
|---|---|
| `ChatDemoNodeJS:api-key` | API Key (в проекте 2 не проверяется) |
| `ChatDemoNodeJS:api-origin` | Базовый URL API |
| `ChatDemoNodeJS:locale` | `zh-CN` \| `en-US` |
| `ChatDemoNodeJS:theme-preference` | `light` \| `dark` \| `system` |
| `ChatDemoNodeJS:tts-voice` | `stella` \| `tide` |
| `ChatDemoNodeJS:thinking` / `search` | тумблеры |

### Структура

```
src/
  app/                 Компоновка приложения, темы, глобальные стили
  components/          Чат, настройки, Markdown, прочий UI
  i18n/                Переводы (en / zh)
  services/
    api/               HTTP-клиент Anthropic (client.ts, speech.ts, parseEvent.ts, sse.ts)
    chat/              Стор чатов: sessions, drafts, reply, attachments, backup, db
    markdown/          KaTeX, Mermaid, Prism, парсер mdast
    speech/            Запись (WAV), чтение ответа (PCM-стрим)
    settings.ts        Persisted-настройки (zustand)
  utils/               Общие утилиты
```

### Итого по проекту 1

`ChatDemoNodeJS` — это **автономный клиент Anthropic API с упором на UX** (стриминг, ветвление, инструменты, вложения, голос) и **локальным хранением**. Благодаря настраиваемому `apiOrigin` он одинаково хорошо работает и с облачным DeepSeek, и с локальной Ollama через прокси проекта 2 — без изменения кода, только через UI.

**Когда стоит использовать:**
- нужен **приватный чат** — данные не уходят третьим лицам, всё в браузере;
- нужна **локальная модель** (Ollama / llama.cpp / vLLM через прокси) с UX уровня облака;
- нужен **свой прокси** с корпоративными правилами, аудитом, RAG — и красивый клиент к нему;
- нужен **офлайн-режим** — статическая сборка открывается как `file://` (при поддержке браузером storage на `file://` и CORS);
- нужно **кастомизировать** поведение: system prompt, temperature, tools, voice, язык, тема — всё в UI;
- нужна **история, которую можно экспортировать и перенести** (ZIP, `export_format_version: 3`).

---

# 🔌 Проект 2 — `DeepseekToOllamaApi/`

**Что это:** HTTP-шлюз на Java 21, который принимает запросы в форматах **Anthropic Messages API** и **OpenAI Chat Completions**, а перекладывает их в **Ollama `/api/chat`**, транслируя ответ (NDJSON-стрим) обратно в **SSE-формат** клиента. `ChatDemoNodeJS` думает, что разговаривает с настоящим DeepSeek/Anthropic API, но фактически его запросы уходят в локальную Ollama.

Помимо трансляции протоколов, это ещё и **оркестратор инструментов LLM**: `[FETCH]`-директивы, native tool-calls, долговременная память (RAG на SQLite + embeddings), Python-сессия (Jupyter-like), доступ к БД (Oracle/PostgreSQL/SQLite), анализ T-MIS форм (`.frm`/`.dfrm`), TTS (Govorilka) и ASR (Vosk).

## Зачем это нужно

`ChatDemoNodeJS` рассчитан на облачный DeepSeek. Шлюз позволяет запустить тот же UI **полностью офлайн**, без API-ключа и без интернета:

- в настройках клиента меняется только **API URL** (`Настройки → Данные → API URL` → `http://127.0.0.1:8082`);
- вся логика UI (ветвление, вложения, экспорт/импорт, TTS/ASR, поиск по markdown) продолжает работать;
- ответы генерирует локальная модель через Ollama, а файлы-картинки реально уходят в модель как `images[]`.

По сути это **шифр-переходник между несовместимыми API**: Anthropic Messages (SSE, блоки, `file_id`) ↔ Ollama Chat (NDJSON, `images[]`, плоский текст) — плюс надстройка «агентных» возможностей, которых нет ни в одном из них.

## Что делает по шагам

### 1. Старт (`Main.main`)
1. Печатает список моделей, установленных на Ollama (`GET /api/tags`): имя, размер, семейство, параметры, квантование.
2. Выбирает модель для `/api/chat`:
   - `-Dollama.model=<name>`, если такая модель реально есть в `/api/tags`;
   - иначе `DEFAULT_MODEL = "deepseek-r1:8b"`, если есть;
   - иначе первую доступную из `/api/tags`;
   - если `/api/tags` недоступен — берёт имя как есть.
3. Поднимает `HttpServer` на порту `8082` с `CachedThreadPool` и регистрирует контексты:
   - `GET /models`, `GET /v1/models`, `GET /anthropic/v1/models`
   - `POST /anthropic/v1/files`, `DELETE /anthropic/v1/files/{id}`
   - `POST /anthropic/v1/messages` — Anthropic Messages
   - `POST /v1/chat/completions`, `POST /chat/completions` — OpenAI Chat Completions
   - `POST /v1/tools/tts`, `POST /v1/tools/asr` — TTS/ASR для `ChatDemoNodeJS`
   - `GET /api/config/public` — публичные настройки для клиента

Авторизация: если `api_keys` в `config.json` пуст — принимается любой запрос (удобно локально); иначе — проверяется `x-api-key` или `Authorization: Bearer`.

### 2. `GET /models` — проверка ключа
`ChatDemoNodeJS` при сохранении API Key вызывает этот эндпоинт. Шлюз возвращает JSON в формате OpenAI/Anthropic-списка моделей со всех зарегистрированных endpoint'ов. Клиент видит «успех» и сохраняет ключ.

### 3. `POST /anthropic/v1/files` — загрузка файла
- Принимает `multipart/form-data` (парсит бинарно, вручную — поддерживает любые MIME).
- Кладёт файл в **in-memory** реестр `FileRegistry` под `file-<uuid24>`, хранит `name`, `mimeType` и `dataBase64`.
- Лимит одного файла — `-Dfile.maxBytes` (по умолчанию 20 MiB); суммарный лимит — `config.json → "max_file_storage_mb"` (по умолчанию 256 MiB).
- Отвечает Anthropic-совместимым JSON:
  ```json
  {"id":"file-...","type":"file","size_bytes":12345,
   "created_at":"2026-12-04T12:00:00Z","filename":"doc.pdf","mime_type":"application/pdf"}
  ```

При старте шлюза реестр пуст, рестарт = потеря всех файлов. `ChatDemoNodeJS` это переживает: при 400 `invalid file_id` он перезальёт файл и повторит запрос.

### 4. `POST /anthropic/v1/messages` — основной стрим

Принимает Anthropic-запрос и **оркестрирует** ответ:

1. **Разбор (`AnthropicInputParser.parse`)**:
   - отделяет `latest_reminder` от истории;
   - вставляет system-промпт: `[FETCH-PROTOCOL]` (в text-режиме) или `[SYSTEM INSTRUCTION: TOOL MODE]` (в tool-режиме);
   - обрезает историю по бюджету символов (`MAX_PROMPT_CHARS = 6000`), оставляя минимум `MIN_KEEP_MESSAGES = 4` последних;
   - собирает user-сообщения: текст + inline-документы (для последнего user) + пометки о вложенных файлах для истории;
   - подтягивает картинки из `FileRegistry` и по URL (markdown `![..](..)`).

2. **Инъекция инструментов**:
   - `AnthropicTools.maybeInjectDbTool` — добавляет `query_database`, если `allow_llm_db=true` и `DbRegistry` не пуст;
   - `MemoryTools.maybeInject` — добавляет `recall_memory` / `remember_memory`, если `allow_llm_memory=true`.

3. **Оркестратор (`FetchOrchestrator.run`)**:
   - цикл до `max_fetch_iterations` (по умолчанию 3);
   - на каждой итерации шлёт запрос в Ollama `/api/chat` (`stream: true`), стримит `content`/`thinking` клиенту через SSE;
   - после завершения итерации **извлекает директивы** (`AnthropicDirectiveExtractor` для Anthropic, `HermesDirectiveExtractor` для OpenAI):
     - `[FETCH]`-директивы из текста и из thinking;
     - текстовые JSON tool-calls (Hermes/DeepSeek style);
     - native `tool_calls` из Ollama;
   - выполняет директивы (`CommandRouter.tryExpandContext`) и подмешивает результаты в историю как новое user-сообщение;
   - повторяет, пока директивы не кончатся или не кончится лимит итераций.

4. **Трансляция в SSE Anthropic**:
   - `message_start`, `content_block_start` (index=0, type=`text`), `content_block_delta` c `text_delta`;
   - при `done:true` — `content_block_stop` → `message_delta` (`stop_reason = "max_tokens"` если Ollama вернула `done_reason:"length"`, иначе `"end_turn"`) → `message_stop`;
   - `onEnd` идемпотентно вызывает тот же `finish`.

## Что умеет шлюз помимо трансляции

### 🧠 Долговременная память (RAG)
- SQLite-таблица `memory` (`key`, `value`, `category`, `metadata`, `embedding BLOB`, `embedding_model`, timestamps).
- Запись (`MemoryService.remember`) — вычисляет embedding через Ollama (`/api/embed`), сохраняет.
- Поиск (`MemoryService.search`) — top-K по косинусной близости с порогом `memory_min_score`.
- Авто-регистрация при записи в память:
  - `category="db_connection"` → `DbRegistry` (JDBC-подключение переживает рестарт);
  - `category="api_endpoint"` → `ApiEndpointRegistry` (LLM-endpoint переживает рестарт);
  - `category="named_directory"` → `DirectoryRegistry` (именованный каталог переживает рестарт).
- При старте `MemoryService.rehydrate*` восстанавливает всё из памяти.

### 🛠️ Инструменты LLM (директивы)

Поддерживаются как `[FETCH]`-директивы (Anthropic-совместимые), так и native tool-calls (Hermes/OpenAI). Полный набор:

| Директива | Что делает |
|---|---|
| `read:<path>` | Прочитать текстовый файл (≤512 KB) в контекст LLM |
| `readdir:<path>` | Прочитать все текстовые файлы в каталоге (рекурсивно) |
| `show:<path>` | Прочитать файл/листинг каталога **в диалог** (виден пользователю и LLM) |
| `grep:<text> [in <path>] [-i]` | Поиск подстроки в файлах с контекстом ±2 строки |
| `curl:<curl-args>` | HTTP-запрос через системный `curl`, ответ в контекст |
| `exec:<cmd>` | Shell-команда (неинтерактивно, stdin закрыт) |
| `sql:<conn> <query>` | SQL-запрос к именованному подключению |
| `write:<path>\n<content>` | Создать/перезаписать файл (родительские каталоги создаются) |
| `delete:<path>` | Удалить файл или пустой каталог |
| `python:<code>` / `python+:<code>` | Python в Jupyter-like сессии (состояние сохраняется) |
| `recall:key:<name>` / `recall:search:<query>` | Поиск в долговременной памяти |
| `remember:<key> [<cat>] = <value>` | Запись в долговременную память |
| `js:<code>` / `js:<script_name>` | JS в браузере пользователя |
| `ddl:<conn> <obj1> <obj2>` | Извлечь DDL объектов БД (Oracle) |
| `frm:<xml\|file\|dir>` | Проанализировать T-MIS форму (`.frm`/`.dfrm`/`.xml`) |

### 🐍 Python-сессия (Jupyter-like)
- Один subprocess на весь шлюз, живущий между вызовами.
- Протокол: stdin → JSON-строка на ячейку (`{"op":"exec","code":"..."}`), stderr → JSON-ответ, stdout → пользовательский вывод.
- State (переменные, imports) сохраняется между ячейками.
- Управление: `python:stop`, `python:reset`, `python:status`.
- Idle-таймаут: `python_session_idle_timeout_sec` (по умолчанию 600 с), `0` — не убивать.

### 🗄️ Доступ к БД (Oracle / PostgreSQL / SQLite)
- Именованные подключения (`DbRegistry`): из `config.json → "db_connections"`, из памяти (`category="db_connection"`), или runtime (`db: add ...`).
- Исполнитель (`DbQueryExecutor`):
  - только SELECT-подобные (`SELECT`, `WITH`, `SHOW`, `PRAGMA`, `EXPLAIN`, `DESCRIBE`, `VALUES`) при `readOnly=true` (LLM не может писать, если `allow_llm_db_write=false`);
  - лимиты: 500 строк, 200 символов/ячейка, 256 KB суммарно;
  - таймаут запроса 30 с.
- Форматирование результата — Markdown-таблица в `=== SQL START/END ===`.

### 📄 Анализ T-MIS форм
- Парсер `.frm`/`.dfrm`/`.xml` (`FormParser`): извлекает SQL-объекты (`D_V_*`, `D_*`, `D_PKG_*`, `D_PKG_CONSTANTS.*`, `D_PKG_OPTIONS.*`) и зависимости (SubForm, JS-формы, отчёты, модули).
- Команда `frm: <path>` выдаёт Markdown-отчёт и готовую команду `ddl:` для извлечения DDL найденных объектов.
- `DDLExtractor` для Oracle: вьюхи (`ALL_VIEWS`), пакеты/функции (`ALL_SOURCE`), таблицы (`ALL_TAB_COLUMNS` + PK + комментарии). Автоматически подтягивает `_BASE`-вьюхи и таблицы, на которые ссылаются вьюхи/пакеты.

### 🔊 TTS (Govorilka, Windows) и 🎤 ASR (Vosk)
- `POST /v1/tools/tts` — синтез речи через `Govorilka_cp.exe` (Windows-only), возвращает WAV/PCM. `ChatDemoNodeJS` использует его для кнопки «прочитать вслух».
- `POST /v1/tools/asr` — распознавание речи через Vosk (офлайн, модель `vosk-model-small-ru-0.22`), принимает WAV/PCM 16 kHz mono, возвращает `{"text": "..."}`. `ChatDemoNodeJS` использует его для голосового ввода.

### 🌐 Мульти-endpoint и переключение моделей
- `ApiEndpointRegistry` — именованные LLM-endpoint'ы (Ollama, OpenAI-совместимые, Anthropic-совместимые).
- `AnthropicModelResolver` — разрешает запрошенную клиентом модель в реально установленную на конкретном endpoint'е; поддерживает «pinning» (модель зафиксирована командой `model:...` — клиентское имя игнорируется).
- Команды `model:list`, `model:use <ep> <model>`, `model:add`, `model:remove`, `model:endpoints`, `model:unpin`, `model:reset`.

### 💬 Встроенные команды (перехватываются до LLM)
`help`, `config:`, `workspace:`, `dir:`, `sh:`/`cmd:`, `cd:`, `shutdown:`, `url:`, `model:`, `file:`, `sys:`, `macro:`, `log:`, `db:`, `ddl:`, `frm:`, `embed:`, `memory:`. Полный список — в `help`.

## Конфигурация (`config.json`)

Если `config.json` не найден ни по `-Dconfig=`, ни в аргументе, ни рядом с JAR, ни в рабочем каталоге — он **создаётся автоматически** со значениями по умолчанию и сразу применяется. При первом запуске в логе будет:

```
[Config] создан файл по умолчанию: /opt/proxy/config.json
[Config] loaded: /opt/proxy/config.json
```

Поддерживаются однострочные `//` и многострочные `/* … */` комментарии (вырезаются перед парсингом JSON; символы внутри строковых значений не считаются комментариями).

Ключевые поля:

```json
{
  "port": 8082,
  "ollama_url": "http://192.168.15.126:11434",
  "model": "deepseek-r1:8b",
  "think": true,
  "debug": false,
  "system_prompt": "You are a helpful, harmless, and honest AI assistant...",
  "temperature": 0.7,
  "api_keys": [],
  "allow_llm_fetch": true,
  "allow_llm_exec": true,
  "allow_llm_write": true,
  "max_fetch_iterations": 3,
  "allow_llm_db": true,
  "allow_llm_db_write": false,
  "allow_llm_python": true,
  "python_executable": "",
  "python_session_idle_timeout_sec": 600,
  "allow_llm_memory": true,
  "allow_llm_memory_write": true,
  "embedding_model": "all-minilm:33m",
  "memory_db_path": "memory.sqlite",
  "memory_top_k": 5,
  "memory_min_score": 0.35,
  "govorilka_dir": "Govorilka_cp",
  "govorilka_voice": "irina",
  "govorilka_speed": 90,
  "vosk_model_path": "vosk-model",
  "vosk_sample_rate": 16000,
  "workspace_dir": "workspace",
  "named_directories": [],
  "db_connections": [],
  "api_endpoints": [],
  "inline_extensions": ["java", "kt", "ts", "js", "py", "md", "txt", "json", "xml", "yaml", "sql", "html", "css", ...]
}
```

Полный файл с комментариями генерируется при первом запуске — там описано каждое поле.

## Требования

- JDK 21
- Ollama на `http://192.168.15.126:11434` (можно поменять в `config.json`)
- Минимум одна установленная модель (`ollama pull <name>`)
- Опционально: Python 3 (для `python:`), Vosk-модель (для ASR), Govorilka (для TTS на Windows), JDBC-драйверы (в `pom.xml` уже подключены PostgreSQL, SQLite, Oracle)

## Запуск

```bash
cd DeepseekToOllamaApi
mvn package                    # или javac по classpath с org.json-*.jar
java -jar target/DeepseekToOllamaApi-1.0-SNAPSHOT.jar
```

Шлюз слушает **`http://127.0.0.1:8082`**. При старте печатает список моделей Ollama и выбранную модель.

### JVM-параметры

| Параметр | По умолчанию | Смысл |
|---|---|---|
| `-Dconfig=` | — | Путь к `config.json` |
| `-Dollama.model=` | `deepseek-r1:8b` | Желаемая модель (если её нет — первая доступная) |
| `-Dollama.readTimeoutSec=` | `600` | Таймаут чтения ответа Ollama |
| `-Dfile.maxBytes=` | `20971520` (20 MiB) | Лимит размера загружаемого файла |
| `-Dexec.timeoutSec=` | `30` | Таймаут `exec:`-команды |
| `-Dpython.cell.timeoutSec=` | `300` | Таймаут одной Python-ячейки |

## Эндпоинты

| Метод | Путь | Назначение |
|---|---|---|
| `GET` | `/models`, `/v1/models`, `/anthropic/v1/models` | Список моделей со всех endpoint'ов |
| `GET` | `/api/config/public` | Публичные настройки (`system_prompt`, `temperature`) для клиента |
| `POST` | `/anthropic/v1/files` | multipart-загрузка, ответ `{id,...}` |
| `DELETE` | `/anthropic/v1/files/{id}` | Удаление из in-memory реестра |
| `POST` | `/anthropic/v1/messages` | Anthropic Messages API (SSE) |
| `POST` | `/v1/chat/completions`, `/chat/completions` | OpenAI Chat Completions (SSE) |
| `POST` | `/v1/tools/tts` | Синтез речи (Govorilka) → WAV/PCM |
| `POST` | `/v1/tools/asr` | Распознавание речи (Vosk) → `{"text":"..."}` |
| `GET` | `/api/asr/health` | Health-check ASR |

CORS открыт (`Access-Control-Allow-Origin: *`), авторизация — по `api_keys` в `config.json` (пустой список = любой запрос).

## Ограничения

- **Файлы живут в памяти**: рестарт шлюза = все `file_id` невалидны. `ChatDemoNodeJS` это переживает — при 400 `invalid file_id` перезаливает файл и повторяет запрос.
- **Только изображения** уходят в Ollama как `images[]`. PDF/DOCX загружаются и упоминаются как `[attached file: name]`, но их содержимое в модель не передаётся (ограничение Ollama).
- **Скользящее окно**: история обрезается до ~6000 символов, минимум 4 последних сообщения сохраняются. Отрезанное заменяется строкой `[earlier history omitted, N messages]` в system prompt.
- **Один текстовый блок**: SSE-ответ всегда содержит ровно один `content_block` (type=`text`).
- **Нет thinking / tool_use в ответе**: `thinking`-блоки запроса прокси игнорирует, в ответе их нет.
- **TTS только для Windows** (Govorilka_cp.exe). ASR — кроссплатформенный (Vosk).
- **Python-сессия одна на процесс** — параллельные запросы к `python:` сериализуются.

## Пример ручной проверки

```bash
curl -s http://127.0.0.1:8082/models
# {"object":"list","data":[{"id":"local/deepseek-r1:8b",...}]}

curl -N -X POST http://127.0.0.1:8082/anthropic/v1/messages \
  -H 'Content-Type: application/json' \
  -H 'x-api-key: local-dev' \
  -d '{"model":"ignored","system":"You are helpful.",
       "messages":[{"role":"user","content":"Hello"}],"stream":true}'
# data: {"type":"message_start",...}
# data: {"type":"content_block_start",...}
# ...
```

---

# 🖥️ Проект 3 — `AnthropicGui/`

**Что это:** минималистичный десктопный клиент на Java Swing для того же Anthropic-совместимого API. Три класса, две зависимости (`org.json`, `commonmark`, `flatlaf`), один `Main`.

## Зачем это нужно

`ChatDemoNodeJS` — это браузер: нужен Node.js для сборки, браузер для запуска, CORS для `file://`. `AnthropicGui` — это **нативный десктоп**:

- **Ноль зависимостей от браузера**: запустил `java -jar` — работает.
- **Работает с тем же `apiOrigin`**, что и `ChatDemoNodeJS`: облако, локальный прокси, корпоративный шлюз.
- **Минимальный код для расширения**: три класса (`Main`, `MainFrame`, `ChatPanel`) + модель + стор — легко добавить свои кнопки, свои команды, свои интеграции.
- **Полезен как «второй клиент»** для проверки шлюза: если `ChatDemoNodeJS` не работает, а `AnthropicGui` работает — проблема в браузере/CORS; наоборот — в прокси.

## Что умеет

- **Сессии**: список слева, создание/переключение, автосохранение в `sessions.json`. Заголовок сессии генерируется из первого сообщения.
- **Стриминг**: `AnthropicClient.sendMessageStream` шлёт `POST /anthropic/v1/messages` с `stream:true`, парсит SSE, инкрементально добавляет `text_delta` в текущее сообщение.
- **Markdown**: `MarkdownRenderer.toHtml` (commonmark) → HTML в `JTextPane`.
- **Вложения**: кнопка 📎, `JFileChooser` (изображения + pdf/txt/md/json/csv), загрузка через `POST /anthropic/v1/files`, отображение чипов с прогрессом/ошибкой.
- **Настройки**: `SettingsDialog` — `apiOrigin`, `apiKey`, `model`, `temperature`, `systemPrompt`. Сохраняется в `app_config.json`.
- **Тёмная тема** (по умолчанию), кастомные цвета для user/assistant-бабблов.

## Чего нет (по сравнению с `ChatDemoNodeJS`)

- Нет ветвления ответов, regenerate/edit, thinking-панели, web-search-панели.
- Нет голоса (TTS/ASR), Mermaid, KaTeX, подсветки кода.
- Нет мобильной вёрстки, i18n (только русский/английский в UI-строках).
- Нет экспорта/импорта истории в ZIP.
- Вложения шлются, но история с `file_id` не сохраняется — при перезапуске сессии старые вложения не «переигрываются».

Это **осознанный минимум**: GUI, который можно прочитать за вечер и расширить под свои задачи.

## Запуск

```bash
cd AnthropicGui
mvn package
java -jar target/AnthropicGui-1.0-SNAPSHOT.jar
```

При первом запуске создаётся `app_config.json` со значениями по умолчанию:
`apiOrigin = "http://127.0.0.1:8082"`, `apiKey = "local-dev"`, `model = "deepseek-flash"`.
Если шлюз из проекта 2 запущен — GUI сразу заработает.

---

# 🚀 Совместный запуск всех трёх проектов

## Сценарий 1: облачный DeepSeek + `ChatDemoNodeJS` (без шлюза)

1. `cd ChatDemoNodeJS && npm install && npm run dev` — UI на `http://localhost:8090`.
2. В UI: **Настройки → Данные**:
   - API URL: `https://api.deepseek.com` (или оставить пустым — возьмётся `__API_ORIGIN__`);
   - API Key: ваш ключ DeepSeek.
3. Начать чат. `AnthropicGui` в этом сценарии не нужен.

## Сценарий 2: локальная Ollama + `ChatDemoNodeJS` через шлюз

1. Поднять Ollama на `192.168.15.126:11434` (или поменять `ollama_url` в `config.json`).
2. `cd DeepseekToOllamaApi && java -jar target/DeepseekToOllamaApi-1.0-SNAPSHOT.jar` — шлюз на `:8082`.
3. `cd ChatDemoNodeJS && npm run dev` — UI на `http://localhost:8090`.
4. В UI: **Настройки → Данные**:
   - API URL: `http://127.0.0.1:8082`;
   - API Key: любой непустой (например `local-dev`, уже стоит по умолчанию).
5. Начать чат. Для локальной сети (с телефона) замените `127.0.0.1` на IP компьютера — шлюз слушает все интерфейсы.

## Сценарий 3: локальная Ollama + `AnthropicGui` (без браузера)

1. Шлюз запущен (см. сценарий 2, шаг 2).
2. `cd AnthropicGui && java -jar target/AnthropicGui-1.0-SNAPSHOT.jar`.
3. В GUI: **⚙ Settings** — проверить `apiOrigin = http://127.0.0.1:8082`, `apiKey = local-dev`.
4. Начать чат. По умолчанию используется модель, выбранная шлюзом на старте (`model` в `config.json`).

## Сценарий 4: корпоративный шлюз + любой клиент

Если у вас есть свой Anthropic-совместимый шлюз (с аудитом, RAG, DLP и т.п.), оба клиента (`ChatDemoNodeJS` и `AnthropicGui`) настраиваются на его URL — и работают. Никакой привязки к конкретному вендору.

## Схема взаимодействия

```
┌──────────────────┐      ┌──────────────────┐
│   ChatDemoNodeJS      │      │  AnthropicGui    │
│  (React/TS,      │      │  (Java Swing,    │
│   браузер)       │      │   десктоп)       │
└────────┬─────────┘      └────────┬─────────┘
         │ Anthropic / OpenAI        │ Anthropic
         │ HTTP + SSE                │ HTTP + SSE
         └──────────────┬────────────┘
                        │
                        ▼
         ┌──────────────────────────────┐
         │  DeepseekToOllamaApi (шлюз)  │
         │  ┌────────────────────────┐  │
         │  │ FetchOrchestrator      │  │
         │  │  ├─ AnthropicDirective │  │
         │  │  ├─ HermesDirective    │  │
         │  │  └─ CommandRouter      │  │
         │  ├─ MemoryService (RAG)  │  │
         │  ├─ DbRegistry           │  │
         │  ├─ PythonSession        │  │
         │  ├─ FormParser / DDL     │  │
         │  ├─ TtsHandler / Asr     │  │
         │  └─ FileRegistry         │  │
         └──────────────┬───────────┘  │
                        │ /api/chat     │
                        ▼               │
         ┌──────────────────────────────┐│
         │  Ollama (или OpenAI-          ││
         │  совместимый endpoint)        ││
         └──────────────────────────────┘│
```

---

# 📦 Структура монорепозитория

```
.
├── ChatDemoNodeJS/                  # Проект 1: веб-клиент (React + TS)
│   ├── src/
│   │   ├── app/                # Компоновка, темы
│   │   ├── components/         # UI (chat, settings, markdown, speech)
│   │   ├── i18n/               # en / zh
│   │   ├── services/
│   │   │   ├── api/            # HTTP-клиент Anthropic
│   │   │   ├── chat/           # стор, история, вложения
│   │   │   ├── markdown/       # KaTeX, Mermaid, Prism
│   │   │   ├── speech/         # запись/чтение
│   │   │   └── settings.ts
│   │   └── utils/
│   ├── rspack.config.ts
│   └── package.json
│
├── DeepseekToOllamaApi/        # Проект 2: шлюз (Java 21)
│   ├── src/main/java/ru/miacomsoft/api/
│   │   ├── Main.java
│   │   ├── core/               # FetchOrchestrator, OllamaClient, FileRegistry,
│   │   │                       # ApiEndpointRegistry, RuntimeState, ...
│   │   ├── anthropic/          # Anthropic Messages API
│   │   ├── hermes/             # OpenAI Chat Completions + Hermes-протокол
│   │   ├── commands/           # CommandRouter, все команды и экспандеры
│   │   ├── db/                 # DbRegistry, DbQueryExecutor, DDL
│   │   ├── form/               # Анализ T-MIS форм
│   │   ├── memory/             # RAG: MemoryService, MemoryStore
│   │   ├── python/             # PythonSession
│   │   ├── asr/                # Vosk
│   │   ├── tts/                # Govorilka
│   │   └── utils/              # AppConfig, Log, Http, SseWriter, ...
│   ├── config.json             # Создаётся при первом запуске
│   └── pom.xml
│
└── AnthropicGui/               # Проект 3: десктоп-клиент (Java Swing)
    ├── src/main/java/ru/miacomsoft/api/
    │   ├── Main.java
    │   ├── AppConfig.java
    │   ├── api/                # AnthropicClient (SSE)
    │   ├── model/              # Message, Session, Attachment
    │   ├── store/              # SessionStore
    │   ├── ui/                 # MainFrame, ChatPanel, SettingsDialog
    │   └── util/               # MarkdownRenderer
    ├── app_config.json         # Создаётся при первом запуске
    └── pom.xml
```

---

# 🎯 Итого

Три проекта решают одну задачу разными способами:

- **`ChatDemoNodeJS`** — «как надо»: полнофункциональный UX, локальное хранение, настраиваемый API-origin, стриминг, ветвление, инструменты, вложения, голос, темы, i18n. Это **основной продукт**, выросший из готового демо DeepSeek + дописанного под работу функционала (автоозвучивание, произвольные LLM-адреса, внешний вид).
- **`DeepseekToOllamaApi`** — «под капотом»: шлюз, который делает локальную Ollama совместимой с Anthropic/OpenAI API и добавляет агентные возможности (инструменты, память, Python, БД, TTS/ASR, анализ форм).
- **`AnthropicGui`** — «просто и нативно»: минимальный Swing-клиент для того же API. Полезен как второй клиент для проверки шлюза и как отправная точка для своих интеграций.

Все три работают с **одним и тем же `apiOrigin`** и **не привязаны к вендору**. Это и есть главная ценность монорепозитория: **вы контролируете и клиент, и шлюз, и данные** — а модель может быть любой.

## Лицензия

MIT (см. `ChatDemoNodeJS/package.json` и `LICENSE` в каждом проекте).
