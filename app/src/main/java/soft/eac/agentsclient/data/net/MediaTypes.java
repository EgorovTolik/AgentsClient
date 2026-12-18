package soft.eac.agentsclient.data.net;

import okhttp3.MediaType;

/**
 * Мост к OkHttp 5.5.1 для создания MediaType из строки.
 *
 * В артефакте okhttp-android 5.5.1, используемом в проекте, deprecated-члены
 * MediaType.parse/get помечены DeprecationLevel.ERROR со ссылкой на extension-функции
 * toMediaType()/toMediaTypeOrNull(), но сами extension-функции в jar НЕ скомпилированы
 * (проверено: ни один класс не содержит метод toMediaType*), конструктор MediaType —
 * internal. Поэтому единственная рабочая точка входа — вызов из Java, где kotlin-аннотация
 * @Deprecated не проверяется компилятором.
 */
public final class MediaTypes {
    private MediaTypes() {}

    /** application/json; charset=utf-8 (валидная строка, parse не бросает). */
    public static MediaType jsonUtf8() {
        return MediaType.parse("application/json; charset=utf-8");
    }

    /**
     * JSON-тело запроса. Content-first перегрузка RequestBody.create(content, contentType)
     * (недеprecated «fix Java» вариант) видна только из Java — из Kotlin она не резолвится.
     */
    public static okhttp3.RequestBody jsonBody(String content) {
        return okhttp3.RequestBody.create(content, jsonUtf8());
    }
}