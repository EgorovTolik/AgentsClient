package soft.eac.agentsclient.data.media

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Сохранение изображения чата в системную галерею (фича владельца 19 дек: кнопка
 * «Сохранить в галерею» в lightbox [soft.eac.agentsclient.ui.chat.ImageViewer]).
 *
 * - **API 29+ (scoped storage)**: запись через MediaStore — insert с RELATIVE_PATH
 *   `Pictures/AgentsClient`; байты — contentResolver.openOutputStream, пермиссии не нужны.
 *   Коллизия имён: если запись с тем же DISPLAY_NAME в том же каталоге уже есть —
 *   перезаписываем её ("rwt"), дубли не плодим.
 * - **API 28**: прямая запись файла в `Pictures/AgentsClient` (permission
 *   WRITE_EXTERNAL_STORAGE запрашивает вызывающий ДО входа сюда; манифест — maxSdkVersion=28)
 *   + строка в MediaStore (DATA-коллонка), чтобы галерея увидела снимок.
 *
 * Ошибки IO/MediaStore пробрасываются наружу — сообщение показывает вызывающий
 * (оверлей lightbox). Имя файла и MIME приходят из [galleryImageTarget].
 */
object GallerySaver {

    /** Каталог галереи: Pictures/AgentsClient (RELATIVE_PATH для API 29+, подкаталог Pictures для API 28). */
    private const val RELATIVE_DIR = "Pictures/AgentsClient"

    /**
     * Сохраняет картинку в галерею и возвращает Uri записи (MediaStore на 29+, file-uri на 28).
     * Все IO — на [Dispatchers.IO].
     */
    suspend fun saveImageToGallery(
        context: Context,
        bytes: ByteArray,
        filename: String,
        mimeType: String,
    ): Uri = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            saveScoped(context, bytes, filename, mimeType)
        } else {
            @Suppress("DEPRECATION")
            saveLegacy(context, bytes, filename, mimeType)
        }
    }

    /** API 29+: MediaStore.insert + openOutputStream; существующая запись с тем же именем — перезапись. */
    private fun saveScoped(context: Context, bytes: ByteArray, filename: String, mimeType: String): Uri {
        val resolver = context.contentResolver
        val collection = MediaStore.Images.Media.EXTERNAL_CONTENT_URI

        // MediaStore нормализует RELATIVE_PATH с хвостовым слэшем — принимаем оба варианта.
        // OWNER_PACKAGE=self: запись чужого приложения в том же пути не считаем «своей» —
        // иначе openOutputStream чужой строки формально может упасть (G-F1).
        val existingId = resolver.query(
            collection,
            arrayOf(MediaStore.Images.Media._ID),
            "${MediaStore.Images.Media.RELATIVE_PATH} IN (?, ?)"
                + " AND ${MediaStore.Images.Media.DISPLAY_NAME}=?"
                + " AND ${MediaStore.Images.Media.OWNER_PACKAGE_NAME}=?",
            arrayOf(RELATIVE_DIR, "$RELATIVE_DIR/", filename, context.packageName),
            null,
        )?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getLong(0) else null
        }

        val uri = if (existingId != null) {
            ContentUris.withAppendedId(collection, existingId)
        } else {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, filename)
                put(MediaStore.Images.Media.MIME_TYPE, mimeType)
                put(MediaStore.Images.Media.RELATIVE_PATH, RELATIVE_DIR)
            }
            resolver.insert(collection, values) ?: error("MediaStore не принял запись '${RELATIVE_DIR}/$filename'")
        }
        // "rwt" — truncate-write: и новая запись, и перезапись существующей пишутся одинаково.
        resolver.openOutputStream(uri, "rwt")?.use { it.write(bytes) }
            ?: error("Не открылся output-stream записи $uri")
        return uri
    }

    /**
     * API 28: прямая запись в `Environment.getExternalStoragePublicDirectory(PICTURES)/AgentsClient`
     * (пермиссия уже выдана вызывающим) + строка MediaStore с DATA-коллонкой, чтобы снимок
     * появился в системной галерее. Перезапись: тот же путь = та же строка MediaStore (DATA=?).
     */
    @Suppress("DEPRECATION")
    private fun saveLegacy(context: Context, bytes: ByteArray, filename: String, mimeType: String): Uri {
        val dir = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
            "AgentsClient",
        ).apply { mkdirs() }
        val file = File(dir, filename)
        file.writeBytes(bytes)

        val resolver = context.contentResolver
        val collection = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val existing = resolver.query(
            collection,
            arrayOf(MediaStore.Images.Media._ID),
            "${MediaStore.Images.Media.DATA}=?",
            arrayOf(file.absolutePath),
            null,
        )?.use { it.moveToFirst() }

        if (existing != true) {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DATA, file.absolutePath)
                put(MediaStore.Images.Media.DISPLAY_NAME, filename)
                put(MediaStore.Images.Media.MIME_TYPE, mimeType)
            }
            // null (конфликт/отказ провайдера) не критичен: файл на диске есть, MediaStore
            // подхватит снимок при следующем скане — галерея его покажет.
            resolver.insert(collection, values)
        }
        return Uri.fromFile(file)
    }
}
