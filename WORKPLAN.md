# WORKPLAN — AgentsClient (Android-клиент multiagents)

Разработка Android-приложения, дублирующего веб-версию `../multiagents/web`.
Референсы контрактов: `web/src/api.ts` (типы + WS-клиент), `server/src/ws-types.ts`
(протокол), `server/src/api/*` (REST). Статус каждого WP обновлять по мере выполнения.

Легенда статусов: `pending` / `in_progress` / `done` / `blocked`.

## Технический стек (решения приняты 2026-12, обсуждение с владельцем)

| Область | Решение |
|---------|---------|
| Язык/UI | Kotlin 2.2.10, Jetpack Compose, Material 3 (уже в скаффолде) |
| JSON | **kotlinx.serialization** (sealed + @Serializable дискриминатор «type») |
| Сеть | **OkHttp**: REST (OkHttpClient) + WebSocket (WebSocketListener) одним стеком |
| Изображения | Coil 3 |
| Markdown | **com.mikepenz:multiplatform-markdown-renderer 0.46.0** (`-android` + `-m3` + `-code` + `-coil3`) — решение WP-0.4; план Б: Markwon через AndroidView |
| Навигация | navigation-compose (роуты = зеркала hash-роутов веба) |
| Состояние | ViewModel + StateFlow |
| Хранение настроек | DataStore Preferences (URL сервера, токен) |

**Границы проекта** (см. AGENTS.md): multiagents (`../multiagents`) — read-only, сервер не
запускаем; серверные доработки — только спецификации в `docs/server-proposals/`.
MVP-объём подтверждён: фазы 0–2 первыми, далее волнами.
QR/deep-link подключение — отложено (серверная часть ещё не реализована).

**Версии, принятые по итогам WP-0.1**: Kotlin повышен до **2.5.0** (минимум Coil 3.7 /
markdown-renderer 0.46 — их stdlib-метаданные не читает компилятор 2.2.x), compileSdk →
**37.2** (Compose BOM 2026.02 / ui-tooling 1.13 требует ≥ 37.1), targetSdk/minSdk без
изменений (37/28).

---

## Фаза 0. Фундамент

### WP-0.1. Зависимости и инфра сборки — `done`
_Итог:_ libs.versions.toml пополнен (kotlinx-serialization 1.13.0, okhttp 5.5.1, coil 3.7.0,
navigation-compose 2.10.2, datastore-preferences 1.3.0, markdown-renderer 0.46.0 ×4 модуля);
плагин kotlin-serialization подключён; манифест: INTERNET + usesCleartextTraffic (LAN-сервер).
Kotlin → 2.5.0, compileSdk → 37.2 (см. выше). Проверка: assembleDebug + test — SUCCESS.
- Пополнить `gradle/libs.versions.toml` (решения приняты):
  kotlinx-serialization (плагин + runtime), OkHttp (+ okhttp-sse не нужен; WebSocket из состава),
  Coil 3, navigation-compose, androidx-datastore-preferences.
- Manifest: INTERNET permission + usesCleartextTraffic для HTTP к LAN-серверу
  (network-security-config с доменом сервера лучше, чем глобальный cleartext).
- Проверка: `./gradlew assembleDebug test` проходит.

### WP-0.2. Модели данных протокола — `done` (субагент basalt)
_Итог:_ `data/model/JsonConfig.kt` (ServerJson, ignoreUnknownKeys), `WsMessages.kt`
(CliMsg — 11 типов, ServerMsg — 37 типов, discriminator "type"), `RestModels.kt`
(Plan/PlanStep/PlanProgress/ApiErrorBody + enum'ы). Тесты WsMessagesTest — 18 шт., все проходят.
Отклонения ws-types.ts vs api.ts зафиксированы в `flow-ai/results-wp-0.2.md`.
- 1:1 перенести типы из `web/src/api.ts` + `server/src/ws-types.ts`:
  - клиентские (CliMsg): list_contexts, create_context, delete_context, load_context,
    rename_context, truncate_history, message, prepare_archive, abort, cancel_handoff, apply_skills;
  - серверные (ServerMsg): agents, skills, skills_applied, contexts, context_created,
    context_loaded, context_deleted, context_renamed, history_truncated, message_received,
    message, delta, thinking_delta, message_start, assistant_end, run_start, run_end, queued,
    run_state, handoff, handoff_pending, handoff_cancelled, agent_wait_cancelled, chain_waiting,
    ask_user, agent_notification, archive_status, training_session_reopened, system_notice, image,
    recovery_started/decision/completed, plan_created/updated/deleted, error.
- Типизированный разбор: sealed interface + @Serializable с @JsonClassDiscriminator("type").
- Юнит-тесты парсинга на фикстурах из server/src/ws-types.ts.

### WP-0.3. Настройки подключения — `done`
_Итог:_ `data/settings/AppSettingsRepository.kt` (DataStore: serverUrl + token,
DEFAULT_SERVER_URL=http://10.0.2.2:3000), `data/net/ServerCheck.kt` (OkHttp GET /api/config
с X-Token, таймауты 5с), `ui/connect/ConnectScreen.kt` (URL + OutlinedSecureTextField +
«Проверить и сохранить» / «Сохранить без проверки»), MainActivity: RootApp (Connect →
MainPlaceholder-заглушка). Зависимости: lifecycle-runtime-compose 2.11.1, datastore-preferences.
QR/deep-link — отложены (серверная часть не реализована). Проверка: assembleDebug + test —
SUCCESS, предупреждений нет.

### WP-0.4. Исследование библиотек Markdown для Compose — `done` (субагент basalt)
_Решение:_ **mikepenz/multiplatform-markdown-renderer 0.46.0** — максимальное покрытие GFM
(таблицы, task lists, strike, автоссылки, alerts) + встроенный стриминг-рендер;
координаты проверены на Maven Central (200 OK). План Б: Markwon 4.6.2 через AndroidView.
Отчёт: `flow-ai/results-markdown-research.md`.
- Критерий выбора: **максимальный объём реализованных отображений** (GFM: таблицы, зачёркивание,
  task-list, автоссылки; блоки кода; изображения; списки вложенности; цитаты).
- Кандидаты: mikepenz/multiplatform-markdown-renderer, zhangke/compose-richtext,
  noties Markwon (+ обёртка), joplin compose-markdown, другие.
- Критерии отбора: покрытие синтаксиса GFM, стриминг-рендер (частичный markdown во время delta),
  кастомизация темы/палитры (slate/indigo из §7 результатов-web-ui.md), активность maintenance,
  совместимость с Kotlin 2.2 / Compose BOM 2026.02, размер.
- Артефакт: `flow-ai/results-markdown-research.md` + решение в этот WORKPLAN.

## Фаза 1. Сетевой слой

### WP-1.1. WebSocket-клиент — `done` (субагент Qwen4 + фиксер)
_Итог:_ `data/net/WsUrl.kt`, `Outbox.kt` (≤50, drop-oldest, flush с pushFront-откатом),
`WsClient.kt` (StateFlow status/incoming, backoff top-level `nextReconnectDelayMs`,
onReconnect, pingInterval 20s; OkHttp 5: isOpen отсутствует — семантика через send()==false).
Тесты: WsUrlTest 8, OutboxTest 9, ReconnectDelayTest 4. Отчёт: flow-ai/results-wp-1.1.md.

### WP-1.2. REST-клиент — `done` (субагент basalt + фиксер)
_Итог:_ `data/net/RestClient.kt` (X-Token, 401-onUnauthorized-retry×1, ApiError, describeError),
`Api.kt` MultiagentsApi ~30 эндпоинтов, `data/model/RestDtos.kt` (DTO по server/src/api/*.ts),
MockWebServer-тесты 7 шт. Зависимость mockwebserver добавлена.
⚠ Зафиксировано для UI-фаз: явный null в теле PUT (сброс model агента) требует ручного
JsonObject; fileContent/preview/archive пока String — бинарное чтение в фазе файлов/UI.
Отчёт: flow-ai/results-wp-1.2.md.
_Фиксы компиляции (OkHttp 5):_ Api.kt unclosed comment; RequestBody.EMPTY при null-теле;
MediaTypes.java — Java-мост (broken-API артефакт okhttp 5.5.1). Итог верификации оркестратора:
BUILD SUCCESSFUL, 49/49 тестов.

### WP-1.3. Репозитории состояния — `done` (субагент Qwen4 + фиксер basalt; коммит 0d989cf)
_Итог:_ `data/repo/`: AppStateStore (StateFlow-репозитории + маршрутизатор 37 типов ServerMsg:
31 обработчик + 6 явных no-op; SharedFlow errors/notifications/messageReceipts; onReconnect
resync), MessageSink/MessageStreamer (редьюсер 1:1 по useMessageStreamer.ts), PlansRepo +
PlanUtils (optimistic статус шага с откатом), RecoveryRepo. Тесты: streamer 11, planUtils 9,
store 19, plansRepo 9. Верификация оркестратора: BUILD SUCCESSFUL, **98/98 тестов**.
Отчёты: flow-ai/results-wp-1.3.md, results-wp-1.3-fix.md.
- Хранилища поверх WS+REST: AgentsRepo, SkillsRepo, ContextsRepo, PlansRepo, RunStateRepo
  (runnings/waitingAgents по аналогии с App.tsx).
- Обработчик входящих WS-событий — таблица-редьюсер (зеркало useServerMessages.ts):
  каждый тип события → явная функция-обработчик.

## Фаза 2. Чат (ядро)

### WP-2.1. Стример сообщений — `done` (редьюсер в WP-1.3, группировка — волна 2 фазы)
_Итог:_ MessageStreamer 1:1 по useMessageStreamer.ts (в составе data/repo, WP-1.3);
`ui/chat/rows/ChatRows.kt` buildChatRows (thinking-группы 1:1 web ChatRows.tsx, msgIndex для
truncate), SystemMessageParser (русские регулярки 1:1), AgentColors. Тесты: streamer 11,
ChatRows 12, parser 8, colors 5.
- Зеркало `useMessageStreamer.ts`: два слоя committed+streaming; события:
  message (flush+история), message_start (пустой пузырь), delta/thinking_delta (поиск пузыря
  по (agentId,msgId) С КОНЦА, fallback-пузырь), assistant_end (финальный текст приоритетнее
  накопленного + dedupe-guard на хвосте committed).
- buildChatRows: группировка подряд идущих thinking-only сегментов одного агента в одну группу;
  зомби-записи (пустые) пропускаются, не разрывая группу.
- Юнит-тесты редьюсера (все переходы стрима, fallback, dedupe-guard, группировка).

### WP-2.2. Список сообщений (MessageRow) — `done` (волна 2)
_Итог:_ `ui/chat/MessageRow.kt` (user indigo-пузырь, assistant slate + бейдж агента, чип #msgId
→ буфер, 💭-блок один на группу с разделителями/временем, раскрыт при стриме; system-пилюли
Handoff/Question/raw), `MarkdownText.kt` (mikepenz 0.46.0 m3, код-блоки #0D1117, darkTheme;
часть типографики — дефолты библиотеки), `FormatTime.kt` + тесты. Lightbox/изображения —
фаза файлов (image — no-op).
- **system**: центрированный pill; парсинг системных сообщений русскими регулярками
  (systemMessageParser.ts): «Передача: X → Y — reason», «❓ X задал вопрос пользователю».
- **user** справа: indigo-пузырь rounded-br-sm; markdown при не-стриме, plain pre-wrap во время стрима.
- **assistant** слева: slate-пузырь rounded-tl-sm + цветной бейдж агента (agentColor по id);
  чип #msgId (копирует ID); 💭 thinking-блок (раскрыт во время стрима, свёрнут после, violet).
- Markdown: GFM + подсветка кода (старт: заголовки/списки/код-блоки/ссылки/таблицы;
  палитра из index.css: code bg #0d1117, links #818cf8).
- Изображения: превью max 200×150 → тап = lightbox (fullscreen, ⬇ Скачать, закрытие по клику вне;
  allowlist протоколов http/https/data:image — отклонять javascript:/blob:/file:).
- Smart auto-scroll: порог 60px от низа; кнопка «к последнему» когда не у дна.
- Время сообщения: сегодня HH:MM, иначе DD.MM.YYYY HH:MM.

### WP-2.3. Ввод и отправка (InputArea) — `done` (волна 2 + склейка)
_Итог:_ `ui/chat/InputArea.kt` (auto-expand 56→192dp, Enter=отправка, вложения base64/чипы/
paste, ➤ indigo), VM sentState SENT_PENDING + watchdog 15с (инъектируемый гейт, отмена на
receipt) + truncateHistory, ⋮-меню (Копировать/Удалить с этой строки → confirm → truncate по
row.msgIndex), Snackbar-тосты. SendStateMachineTest 11. Ограничения задокументированы:
watchdog не гейтится по connected; Shift+Enter — только физклавы. Итого верификации оркестратора:
BUILD SUCCESSFUL, **149/149 тестов**.
- Textarea auto-expand (min 56dp / max 192dp); Enter = отправка, Shift+Enter = новая строка.
- Прикрепление файлов: превью-чипы (image 64dp thumbnail / файл 📄 имя+размер); paste-изображений;
  WS-контракт `{filename, content: base64}` (сервер сам детектит mime magic-bytes'ами).
- Отправка через send с outbox; состояния композера: «Отправлено…» до `message_received`; watchdog 15с
  («Сервер не подтвердил доставку» + разблокировка); offline-тост; evictedOlder-тост.
- **ask_user** — ОТДЕЛЬНОЙ ФОРМЫ НЕТ (как в вебе): вопрос приходит system-сообщением
  «❓ <agent> задал вопрос пользователю: «…»», парсится parseSystemMessage; ответ обычным текстом.
- Меню «⋮» на сообщениях: Копировать / Удалить историю с этой строки (WS truncate_history {ctxId, fromIndex}).

### WP-2.4. Цепочка и управление запуском — `done` (волна 3)
_Итог:_ amber handoff_pending-баннер + «✕ Отменить» (CliMsg.CancelHandoff + тост), sky
chain_waiting-баннер, emerald-пульс «<агент> работает…» + «■ Остановить» (abort) в топбаре;
🔄 recoveryCount-бейдж → модалка истории восстановлений (recoveryHistories из RecoveryRepo);
agent_notification → sticky/non-sticky тосты. Тесты VM +5.

### WP-2.5. Sidebar / Drawer контекстов — `done` (волна 3)
_Итог:_ `ui/chat/SidebarContent.kt` — зеркало Sidebar.tsx: шапка «Multiagents» + ссылки
агенты/навыки/настройки, «+ Новый чат», группы по дням (fmtDay Сегодня/Вчера/DD.MM.YYYY +
groupContextsByDay/formatBytes — чистые функции), строка: имя + пульс-точка agentColor +
«N передач» + размер + время + статус архива (spinner/⬇/⚠️), kebab (архив/анализ-заглушка/
удалить confirm), inline-rename по двойному тапу, footer агентов. AppRoot:
ModalNavigationDrawer (swipe/scrim), ☰ открывает drawer. VM: createChat/renameContext/
deleteContext/prepareArchive. Скачивание файла архива — фаза файлов. Тесты FormatDay 9.

## Фаза 3. Планы

### WP-3.1. Состояние планов — `done`
_Итог:_ PlansRepo + PlanUtils — в составе data/repo (WP-1.3): загрузка active-plan,
plan_created/updated/deleted, optimistic setStepStatus с откатом. VM-прокидка:
activePlan()/setStepStatus → PlansRepo.setStepStatusOptimistic (AppViewModel). Тесты
PlansWiringTest 4.

### WP-3.2. Редактор плана (PlanEditorModal) — `done` (субагент Qwen4 high)
_Итог:_ `ui/plans/PlanStatusBadge.kt` («📋 done/total (p%)», цвет по статусу плана,
только при наличии шагов) + `ui/plans/PlanEditorModal.kt` (full-screen Dialog: заголовок/
описание/статус, прогресс-бар planProgressOf, сворачиваемое дерево шагов, чекбокс
done⇄in_progress, ⋯→DropdownMenu 4 статусов, пустое состояние + заготовка создания;
статусы через vm.setStepStatus optimistic+откат). Бейдж в топбаре ChatScreen между именем
контекста и 🔄. Верификация оркестратора: BUILD SUCCESSFUL, **167/167 тестов**.
Отчёт: flow-ai/results-wp-3-plans.md.

## Фаза 4. Агенты и навыки

### WP-4.1. Агент-редактор — `done` (шаг 1 фазы 4)
_Итог:_ `ui/agents/AgentsScreen.kt` — список+detail-форма (name/description/model±сброс,
thinkingLevel-dropdown, forgetSession, systemPrompt, rules[], skills md-редактор,
disabledTools-чеклист по группам /api/tools), dirty-guard; Api.kt `updateAgentRaw(JsonObject)`
+ `domain/AgentPatchBuilder` (dirty-diff → только изменённые поля, JsonNull = сброс) — закрыт
known-issue #1; фикс контракта ToolGroup {id,title}. Тесты +26.
Отчёт: flow-ai/results-wp-4.1-agents.md.

### WP-4.2. Навыки — `done` (шаг 2 фазы 4)
_Итог:_ `ui/skills/SkillsScreen.kt` (CRUD зеркало SkillsPage.tsx: автоApply-бейдж, create/edit/
delete confirm, «↻ Обновить», dirty-guard) + `SkillPicker.kt` (🧩 → ModalBottomSheet,
preselection appliedSkills) + InputArea-интеграция + VM.applySkills. Файлы навыка не
редактируются (ограничение, web SectionFiles — бэклог). ⚠ Семантика apply: у нас перед
отправкой сообщения, в вебе — по кнопке «Применить» в пикере → правкаFollowing (мелкий фиксер).
Тесты +10. Итого фазы: **203/203 зелёных**.

## Фаза 5. Система

### WP-5.1. Настройки системы — `done`
_Итог:_ `ui/settings/SettingsScreen.kt` (#/settings, зеркало SettingsPage.tsx): секции
Сессии (busy, активные пары по именам, reset disabled пока busy>0 + confirm), Модель
(провайдер+модели с stale/error-метками и guard'ом гонки), Порт, Провайдеры (url + masked
ключ 👁), authToken, Ограничения (числа NumberKeyboard + recoveryMode enum сервера);
dirty-diff buildUpdateConfigBody («***» не уходит без изменения). VM: 5 портов.
Тесты SettingsFormTest 18. Отчёт: flow-ai/results-wp-5-system.md.

### WP-5.2. Тема и глобальный UX — `done` (тема/тосты — фазы 2–4; overlay — WP-5)
_Итог:_ тёмная тема slate/indigo + LocalSemanticColors (волна 1 фазы 2); sticky/non-sticky
тосты; dirty-guard форм (агенты/навыки/настройки — BackHandler+confirm); error-overlay
bottom-right на уровне AppRoot: стек карточек rose-рамка, автоскрытие 5с per-item, виден на
всех экранах (error-тост чата удалён как дубль — решение задокументировано).

## Фаза 6. Обучение и ошибки (позже, по готовности)

### WP-6.1. Learning (LearningPage) — `done` (шаг A фазы 6)
_Итог:_ `ui/learning/{LearningScreen,LearningDetailScreen,LearningSessionUtils}.kt` —
маршруты training/training/{agentId}/{sessionId?}; CRUD сессий (create/rename/complete/delete,
меню), выбор агента, группы по дням; детальный экран — упрощённый чат сессии (buildChatRows+
MessageRow+InputArea поверх общего стора, load_context по WS; prev-контекст восстанавливается
при выходе). `training_session_reopened` подънят из no-op → SharedFlow sessionId (перечитывание
списка = веб-loadSessions). Контракт: сервер WsMsgTrainingSessionReopened {sessionId} (сверено
с ws-types.ts:180); web api.ts без поля — расхождение на стороне веба (задокументировано).
Тесты +14. Отчёт: flow-ai/results-wp-6.1-learning.md.

### WP-6.2. Mistakes (MistakesPage) — `done` (шаг B фазы 6)
_Итог:_ `ui/mistakes/MistakesScreen.kt` — роут mistakes/{ctxId}; TabRow «История задачи /
Анализ ошибок» (мобильная раскладка); панель A read-only история анализируемого контекста
(REST, фильтр flow-manager); панель B чат сессии: find-or-create POST /api/mistakes/sessions
(in-flight дедуп Deferred-картой по analyzedCtxId), REST-история при found=true, общий WS
фильтр по ctxId сессии (vm.wsIncoming), sentPending-guard; ошибка → тост + retry.
Kebab «Общий анализ» в drawer активирован. VM: ensureMistakesSession/sendMistakesMessage/
abortMistakesRun/contextInfo/contextHistory. Тесты MistakesSessionUtilsTest 14 (включая
параллельный дедуп). Итого проекта: **248/248 тестов + lint зелёные**.
Отчёт: flow-ai/results-wp-6.2-mistakes.md.

## Сквозные правила

- Юнит-тесты на всё чистое: парсинг WS/REST, стример-редьюсер (+buildChatRows), backoff,
  outbox, plan-utils (setStepStatusInTree, stepStatusAt, planProgressOf), systemMessageParser.
- **Один WS-сокет на приложение**; все экраны (включая Learning/Mistakes) — подписка на общий
  поток с фильтрацией по ctxId, не свои сокеты.
- Каждое WS-событие из контракта должно иметь обработчик или явный no-op с комментарием.
- Навигация: navigation-compose; роуты = зеркала hash-роутов веба (`#/agents`, `#/settings`,
  `#/skills`, `#/training/{agentId}/{sessionId?}`, `#/mistakes/{ctxId}`).
- Коммиты — только с разрешения пользователя. Статус WP обновлять в этом файле.