# AgentsClient

Нативное Android-приложение — мобильный клиент мультимодальной агентной системы
**multiagents** (сервер и веб — приватные; контракт описан в `mobile-api-guide.md`) — чат с агентами,
планы, навыки, редактор агентов, обучение и разбор ошибок — в Material 3-дизайне под гайдлайны
Google (bottom NavigationBar, light/dark темы, edge-to-edge).

## Возможности

- **Чат** — контексты задач (drawer со списком), стриминг ответов в реальном времени
  (WebSocket), thinking-блоки, markdown + подсветка кода, файлы и изображения, цепочки
  handoff между агентами, вопросы `ask_user`, восстановление после прерываний, чипы дней
  в ленте, действия по long-press;
- **Планы** — шаги pending/in_progress/done/blocked с оптимистичным обновлением,
  редактирование в модальном окне;
- **Агенты** — список агентов сервера, редактор AGENT.md/config (raw-JSON), CRUD;
- **Навыки** — список навыков, применение к чату (bottom-sheet с счётчиком), создание/
  редактирование/удаление;
- **Обучение** — сессии по агентам: создание, переименование, детальный упрощённый чат;
- **Разбор ошибок (Mistakes)** — история задачи + анализ ошибок сессии, find-or-create
  dedup, живой стрим через общий WS;
- **Настройки системы** — порт, модель, провайдеры (masked API-ключи, grouped-list),
  токен доступа, ограничения, режим восстановления; dirty-diff отправки конфига;
- **Подключение к серверу** — экран ввода URL + токена, bootstrap-токен с ротацией,
  QR/deep-link — в планах.

## Протокол

Клиент работает с сервером multiagents по тому же контракту, что и веб-версия:

- **WebSocket** `ws(s)://<host>/ws?token=*** — данные, стриминг (`delta`, `thinking_delta`),
  жизненный цикл запуска, handoff/recovery-цепочки, планы; 37 типов событий;
- **REST** `/api/*` — конфиг, агенты, навыки, контексты, сессии, файлы (заголовок `X-Token`);
- реконнект с экспоненциальным backoff 1с→30с и ресинком через `load_context`;
- offline-outbox (≤50 сообщений, drop-oldest) с флаша при восстановлении связи;
- авторизация: токен в настройках + bootstrap-rotation (`/api/auth/bootstrap`).

Отправка сообщений — только через WS. Источники истины контрактов — `server/src/ws-types.ts`
и `web/src/api.ts` референсного проекта (публичное описание — `mobile-api-guide.md`).

## Стек

| Компонент | Версия |
|-----------|--------|
| Kotlin | 2.5.0 |
| Jetpack Compose (BOM) | 2026.02.01 · Material 3 · material-icons-extended |
| compileSdk / target / min | 37.2 / 37 / 28 (Android 9) |
| OkHttp | 5.5.1 (WebSocket + REST одним стеком) |
| kotlinx.serialization | 1.13.0 (sealed-модели протокола, discriminator `type`) |
| Markdown | mikepenz multiplatform-markdown-renderer 0.46.0 |
| Navigation / DataStore / Coil | 2.10.2 / 1.3.0 / 3.7.0 |
| Gradle | wrapper 9.6.0, KTS + version catalog (`gradle/libs.versions.toml`) |

Пакет приложения: `soft.eac.agentsclient`.

## Сборка и запуск

```bash
./gradlew assembleDebug          # debug APK
./gradlew test                   # JVM unit-тесты (268)
./gradlew lint                   # Android lint
./gradlew connectedAndroidTest   # instrumented-тесты (нужен эмулятор/устройство)
```

Установка на устройство: `adb install -r app/build/outputs/apk/debug/app-debug.apk`.

## Подключение

1. Запустите сервер multiagents (по умолчанию `http://<host>:3000`; для реального устройства —
   bind на LAN-интерфейс).
2. В приложении на экране «Подключение к серверу» укажите адрес и токен из `config.json`
   сервера (`auth.token`). Для эмулятора хост-машина доступна как `10.0.2.2`.
3. Токен сохраняется в DataStore; при смене серверных настроек с рестартом клиент
   переподключается автоматически.

## Архитектура

```
app/src/main/java/soft/eac/agentsclient/
├── MainActivity.kt
├── data/            # модели WS/REST, WsClient (backoff/outbox), RestClient (~30 эндпоинтов),
│                    # репозитории состояния (AppStateStore, MessageStreamer, PlansRepo…)
├── domain/          # AppViewModel-фасад, маршрутизатор 37 типов событий, use-cases
└── ui/              # Compose: theme (light+dark токены), connect, chat (+rows), plans,
                     # agents, skills, settings, learning, mistakes, AppRoot (nav-shell)
```

Слои разделены: сетевой слой не зависит от UI; состояние — единый стор под фасадом ViewModel;
UI — типизированные ChatRow и переиспользуемые компоненты. Unit-тесты покрывают модели
протокола, WS-клиент (MockWebServer), редьюсеры, dirty-diff формы настроек и вспомогательную
логику экранов.

## Статус

Релиз-кандидат для личного использования: все экраны веб-версии перенесены (фаза 6 закрыта),
UI приведён к Material 3 (см. историю коммитов R1–R3). Известные ограничения: файлы/превью
без байтового потока (строковый DTO), токен в DataStore открытым текстом (Keystore — TODO),
dynamic color — TODO, QR-подключение отложено.

## Лицензия

Личный пет-проект; лицензия не выбрана — добавьте по желанию.
