# AGENTS.md — Android-клиент для системы «multiagents»

Инструкция для агентов, дорабатывающих этот проект. Читать полностью перед любой задачей.

## Что это за проект

**AgentsClient** — нативное Android-приложение (Kotlin + Jetpack Compose), являющееся
мобильным клиентом мультимодальной агентной системы **multiagents**. Приложение
дублирует интерфейс и функциональность веб-версии (`../multiagents/web`) и работает
с тем же сервером (`../multiagents/server`).

- Пакет приложения: `soft.eac.agentsclient`
- Минимальная SDK: 28 (Android 9), target SDK: 37, compile SDK: **37.2** (требование Compose BOM 2026.02)
- Стек: Kotlin **2.5.0** (минимум Coil 3.7/markdown-renderer 0.46), Jetpack Compose (BOM 2026.02.01), Material 3, OkHttp 5, kotlinx-serialization, Gradle KTS + version catalog (`gradle/libs.versions.toml`)

## Связанный проект (источник истины)

Сервер и веб-референс лежат в соседней папке: **`../multiagents`** (npm workspaces: `server`, `web`, `components/plan-manager`).

Ключевые файлы референса:

| Файл | Что описывает |
|------|---------------|
| `../multiagents/README.md` | Архитектура системы целиком, протокол handoff/recovery/ask_user |
| `../multiagents/web/src/api.ts` | **Главный референс**: все типы сообщений WS/REST, auth-токен, реконнект с backoff, offline-outbox |
| `../multiagents/web/src/App.tsx` | Основной UI: sidebar, чат, стрим, lightbox, файлы, мобильный drawer |
| `../multiagents/web/src/components/*` | Компоненты UI: ChatCore, Sidebar, MessageRow, InputArea, PlanEditorModal, RecoveryBadge и др. |
| `../multiagents/server/src/ws-types.ts` | Серверные типы WS-сообщений (синхронизированы с `api.ts`) |
| `../multiagents/server/src/api/*.ts` | REST-эндпоинты |
| `../multiagents/docs/project-overview.md` | Обзор проекта |
| `flow-ai/results-web-ui.md` (здесь) | Исследование веб-UI: экраны, WS-события→обработчики, тема, REST-таблица — готовая карта для переноса на Compose |

⚠️ При расхождении между вебом и сервером — истина сервер (`server/src`). При добавлении
новой фичи в Android сначала проверить, есть ли она в вебе, и переносить семантику 1:1.

## Протокол взаимодействия с сервером

### WebSocket: `ws://<host>:<port>/ws` (pathname строго `/ws`)

- Опционально токен в query: `?token=***
- Основные события сервера (полный список — `ServerMsg` в `web/src/api.ts`):
  - Данные: `agents`, `skills`, `contexts`, `context_created`, `context_loaded`, `message`
  - Стриминг: `message_start`, `delta`, `thinking_delta`, `assistant_end`
  - Жизненный цикл запуска: `run_start`, `run_end`, `queued`, `run_state`
  - Цепочка/рутина: `handoff`, `handoff_pending`, `handoff_cancelled`, `chain_waiting`, `ask_user`
  - Восстановление: `recovery_started`, `recovery_decision`, `recovery_completed`
  - Планы: `plan_created`, `plan_updated`, `plan_deleted`
  - Прочее: `agent_notification`, `history_truncated`, `context_renamed`, `context_deleted`, `error`
- Реконнект: экспоненциальный backoff 1s → 30s, сброс при успешном connect.
- Offline-outbox: неотправленные сообщения кешируются (лимит ~50, drop-oldest), flush при реконнекте.

### REST: `/api/*` (OpenAPI-карта — `server/src/api/`)

- `GET /api/agents`, `GET /api/agents/:id/detail`
- `GET /api/contexts/:id`, `GET /api/contexts/:id/messages`, `GET /api/context-sizes`
- `GET /api/skills`, `GET /api/skills/:id/detail`, `GET /api/tools`
- `GET /api/config`, `GET /api/providers/:id/models`, `GET /api/sessions`
- `GET /api/files`, `GET /api/previews/:name`, `GET /api/archive`, `GET /api/training/sessions`
- POST/PUT/DELETE для мутаций — см. соответствующий файл в `server/src/api/`.

### Авторизация

- Сервер опционально включает auth (`../multiagents/server/src/auth.ts`): заголовок `X-Token`
  для REST и `?token=*** для WS.
- Web-клиент берёт токен через `GET /api/auth/bootstrap` (только для loopback; для Android
  актуальнее ручной ввод токена в настройках — решить при разработке).
- При 401: инвалидировать токен, показать приглашение ввести новый (аналог `invalidateAuthToken`).

## Функциональные экраны (зеркало веб-версии)

1. **Чат** — список контекстов (sidebar/drawer), сообщения с ролями user/assistant/system,
   thinking-блоки, стриминг delta в реальном времени, цепочка handoff, ask_user-вопросы,
   индикаторы recovery, файлы и изображения (lightbox), markdown + подсветка кода.
2. **Планы** — PlanEditorModal: шаги со статусами pending/in_progress/done/blocked, вложенные подпланы.
3. **Агенты** — AgentEditor: CRUD агентов (редактор AGENT.md/config).
4. **Навыки (Skills)** — SkillsPage: список навыков, применение к чату (SkillPicker).
5. **Настройки** — SettingsPage: адрес сервера, токен, конфиг системы.
6. Позже: Learning/Mistakes (обучение/ошибки) — по мере готовности веба и решения владельца.

## Сборка и запуск

```bash
./gradlew assembleDebug          # сборка APK
./gradlew test                   # unit-тесты (JVM)
./gradlew connectedAndroidTest   # instrumented-тесты (нужен эмулятор/устройство)
./gradlew lint                   # Android lint
```

Сервер multiagents запускается так (`../multiagents/run.sh`): `chmod +x run.sh && ./run.sh`,
по умолчанию `http://localhost:3000`. Для тестирования с реального устройства — bind на
LAN-интерфейс и URL вида `http://192.168.x.x:3000` (см. `server/src/bind-host.ts`).

## Правила работы агентов

- **Не делайте git-коммиты самостоятельно.** Разрешение на коммит запрашивайте у пользователя явно.
- **Язык комментариев и UI-текстов** — русский (как в веб-версии), код — английский.
- **Протокол — контракт.** Любое изменение сообщений WS/REST сначала сверять с
  `web/src/api.ts` и `server/src/ws-types.ts`; расхождения чинить в сервере, а не «подгонять» клиент.
- **Слои:** сетевой слой (WS/REST, модели сообщений) отделять от UI (Compose); типы сообщений —
  data-классами, парсинг — Jackson/kotlinx.serialization (выбрать один и зафиксировать).
- Версии зависимостей добавлять в `gradle/libs.versions.toml`, не хардкодить в build.gradle.kts.
- После изменений прогонять минимум `./gradlew assembleDebug test`.
- Задачи по разработке ведутся планом (WORKPLAN.md / TODO в корне) — статус своей части WP
  обновлять в нём, если задача взята из плана.

## Проект multiagents — READ-ONLY (важно!)

- **Сервер и веб multiagents (`../multiagents`) не дорабатываются.** Зона этого проекта —
  только AgentsClient. Сервер читается как источник истины контрактов (типы, протокол, REST),
  но файлы там **не изменяются**.
- **Сервер не запускать/перезапускать.** Тестовый сервер уже запущен владельцем, который сам
  следит за его состоянием. Не запускать `run.sh`, не трогать порты/процессы.
- Если для задачи нужна серверная доработка (новый эндпоинт, поле, поведение) — **только
  предложение**: файл-спецификация функциональности в `docs/server-proposals/<имя>.md`
  (что нужно, зачем, контракт запроса/ответа, влияние на протокол). Реализацию делает владелец
  в отдельной сессии поверх multiagents.

## Подключение к серверу (auth/QR)

- Текущий путь: ручной ввод URL + токена на экране подключения (DataStore).
- QR-подключение (deep-link `agentsclient://connect?host=…&token=*** — **отложено**: серверная
  часть ещё не реализована (будет делаться владельцем отдельно). Android-сторону (QR-сканер +
  deep-link) не реализовывать раньше времени; заложить только место в архитектуре навигации.

## Субагенты: разработка и тестирование

**Весь код пишут изолированные субагенты** (`subagent_isolated`) — родительская сессия
(оркестратор) НЕ пишет код сама: она декомпозирует задачи, выдаёт ТЗ-файлы, координирует,
ревьюит результаты и прогоняет верификацию (gradle-сборка/тесты — после освобождения
блокировки, поочерёдно). Родитель также обновляет статусы WP в WORKPLAN.md.
Модели и отчёты — через `flow-ai/` (task-*.md / results-*.md).

### Уровень размышления (обязательно)

**Всех субагентов запускать с `thinkingLevel: "high"`** (параметр `subagent_isolated`).
Это правило по умолчанию владельца проекта: приоритет у глубокого размышления; экономить на
механических задачах можно только уровень _ниже_ high по явной просьбе владельца, никогда —
без явного указания.

### Доступные модели (ТОЛЬКО локальные)

| Приоритет | Модель | Сервер |
|-----------|--------|--------|
| 1 (основная) | `eac-home-ai/Qwen4` | eac-home-ai |
| 2 (вторая параллельная) | `eac-basalt/Inkling-2-Mini-Basalt` | eac-basalt |

Другие серверы/модели (openai/*, eac-mac-ai, eac-work-ai) для этого проекта **не использовать**.

**Приоритет Qwen4 — почти всегда.** Каждую задачу по возможности делегировать
`eac-home-ai/Qwen4`. `eac-basalt/Inkling-2-Mini-Basalt` подключается только когда Qwen4
занят — а именно:
- на Qwen4 уже работает субагент (или сам родитель) и нужен **параллелизм**: второй воркер
  ставим на basalt, зоны файлов разводим заранее;
- задача механическая (фиксы компиляции, правки импортов, мелкие склейки), где важнее скорость.
Для ответственнной работы (архитектура, редьюсеры протокола, ViewModel, интеграции) — Qwen4,
даже ценой последовательности. Перед делегированием на basalt проверять сервер
(`check-llm-server.sh eac-basalt`) и сверяться с правилами параллельности ниже.

### Порядок параллельного запуска (skill `subagent-usage`)

Обязательно следовать навыку использования субагентов:
`~/.pi/agent/skills/subagent-usage/SKILL.md`. Ключевые правила:

1. **Один LLM-сервер = один субагент.** Нельзя запускать параллельно несколько субагентов,
   подключающихся к одному серверу — они конкурируют за ресурсы и деградируют все.
2. **Тот же сервер, что у родителя (по умолчанию Qwen4)** → НЕ работать параллельно: дождаться
   завершения субагента, прежде чем продолжаться самому.
3. **Другой сервер (eac-basalt)** → можно работать параллельно: родитель продолжает свою работу
   на Qwen4, пока субагент на Inkling-2-Mini выполняет задачу на basalt.
4. Максимальный параллелизм в норме: родитель (Qwen4) + 1 субагент (basalt), либо 1 субагент
   (Qwen4, последовательно, если родителя нет в работе).
5. Проверка доступности сервера перед делегированием: `~/.pi/agent/bin/check-llm-server.sh eac-basalt`.

### Workflow делегирования (из навыка)

- Задачи и результаты субагентов — в папке `flow-ai/` в корне проекта (добавить в `.gitignore`).
- Полное ТЗ писать в файл (`flow-ai/task-*.md`), субагенту давать короткий промпт:
  «Прочитай и выполни задачу из [файл]».
- Субагент сохраняет подробный отчёт в `flow-ai/results-*.md`, а возвращает только краткое
  резюме + ссылку на файл.
- Каждый субагент работает в своей зоне файлов (без пересечений).

## Структура целевой архитектуры (черновик, уточняется планом)

```
app/src/main/java/soft/eac/agentsclient/
├── MainActivity.kt
├── data/          # модели WS/REST, WS-клиент, REST-клиент, репозитории
├── domain/        # use-cases, состояние (ViewModel/UI-state)
├── ui/
│   ├── theme/     # тема Material 3 (Color/Theme/Type)
│   ├── chat/      # чат: список сообщений, стриминг, input
│   ├── plans/     # планы
│   ├── agents/    # редактор агентов
│   ├── skills/    # навыки
│   └── settings/  # настройки, подключение к серверу
```