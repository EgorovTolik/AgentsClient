package soft.eac.agentsclient

import android.app.Application
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import okhttp3.OkHttpClient
import soft.eac.agentsclient.data.net.AuthTokenHolder

/**
 * Application-точка инициализации Coil (ревью 19 дек, A-M1): синглтон и OkHttpClient
 * строятся ОДИН раз на процесс. Раньше `installCoilWithAuth` вызывался из каждого
 * `MainActivity.onCreate` — у активности нет configChanges, поэтому при каждой ротации
 * экрана создавался новый OkHttp (пулы потоков) и перезаписывался SingletonImageLoader:
 * in-flight загрузки markdown-картинок/lightbox рвались, старый клиент жил до GC.
 */
class AgentsClientApp : Application() {

    override fun onCreate() {
        super.onCreate()
        // Coil-синглтон с OkHttp-интерцептором X-Token: картинки `/api/files?…` в markdown
        // идут через REST под auth (mobile-api-guide §3), без заголовка сервер отвечает 401
        // и на месте изображения оставалась пустота. Токен/origin сервера обновляет
        // AuthTokenHolder из RootApp при изменении настроек/ротации bootstrap-токена.
        val ok = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val request = chain.request()
                // Скоуп по хосту настроенного сервера (ревью 19 дек №6): X-Token идёт только
                // запросам К НАШЕМУ серверу — внешним картинкам из markdown токен не утекает.
                // Строже правила «или path /api/»: чужой хост с путём /api/ токен бы получил.
                val token = AuthTokenHolder.token
                val addToken = token.isNotBlank() &&
                    request.header("X-Token") == null &&
                    AuthTokenHolder.isServerUrl(request.url)
                if (addToken) {
                    chain.proceed(request.newBuilder().header("X-Token", token).build())
                } else {
                    chain.proceed(request)
                }
            }
            .build()
        SingletonImageLoader.setUnsafe(
            ImageLoader.Builder(this)
                .components { add(OkHttpNetworkFetcherFactory(ok)) }
                .build(),
        )
    }
}
