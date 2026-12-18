# TODO — AgentsClient

## Бэклог (решения владельца от 2026-07)

### 1. Переход хранения токена на Keystore
Сейчас URL+токен лежат в DataStore (`agents_client_settings`) открытым текстом — допустимо
на время разработки. При переходе на релиз: перенести secret в **Android Keystore**
(androidx.security-crypto / EncryptedFile или KeyStore+SharedPreferences), как рекомендует
`../multiagents/docs/mobile-api-guide.md` §2.3. Токен сервера — secret (48+ hex).

### 2. Файлы/превью/архивы — байтовое чтение
`MultiagentsApi.fileContent/preview/archive` возвращают String, хотя сервер отдаёт бинарные
данные (known-issue #2 в SESSION-CHECKPOINT). Нужен байтовый путь: скачивание архива
(WORKPLAN WP-2 «скачивание архивов»), превью изображений в чате (WS `image {filename,url}` —
сейчас no-op), файлы навыка (web SectionFiles).

### 3. Shift+Enter на софтверной клавиатуре
Отправка по Shift+Enter работает только на физической клавиатуре (IME action) — доработать
监听 EditorInfo/imeOptions или кнопку-шорткат.

### 4. QR/deep-link подключение
Отложено владельцем: серверная часть (генерация QR с url+token) не реализована. Когда
появится — ConnectScreen deep-link `multiagents://connect?url=…&token=***

### 5. Watchdog sentState × connected
Watchdog отправки (15с) не гейтится по состоянию WS; веб гейтит по connected — хвост фазы 2,
некритично (sendText и так тостует offline).

### 6. Исправление веба (для владельца, вне этого репо)
`web/src/api.ts`: тип `training_session_reopened` без поля `sessionId`, тогда как сервер
(`ws-types.ts:180`) его отдаёт — баг на стороне веба. Сервер — источник истины; наш клиент
верный. Кандидат на правку в multiagents.

## Сделано свежим (справка)
- Bootstrap-handshake + reauth-эпизод при ротации токена — `d427b32` (гайд
  mobile-api-guide.md §2/§4.5; ReauthEpisodes, onTokenSuspect, dead-token → ConnectScreen).