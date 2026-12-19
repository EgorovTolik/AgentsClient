package soft.eac.agentsclient.data.net

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Чистый хелпер цели сохранения в галерею ([galleryImageTarget], фича владельца 19 дек):
 * имя файла с картиночным расширением сохраняется как есть, без/с чужим расширением —
 * добавляется `.png` с image/png. JVM-чистые, без Android-зависимостей.
 */
class GalleryImageTargetTest {

    @Test
    fun `картиночное расширение сохраняется, MIME по расширению`() {
        assertEquals(
            GalleryImageTarget("photo.png", "image/png"),
            galleryImageTarget("photo.png"),
        )
        // Регистр расширения не важен: и имя сохраняется, и MIME определяется.
        assertEquals(
            GalleryImageTarget("Photo.JPEG", "image/jpeg"),
            galleryImageTarget("Photo.JPEG"),
        )
        assertEquals(
            GalleryImageTarget("anim.gif", "image/gif"),
            galleryImageTarget("anim.gif"),
        )
        assertEquals(
            GalleryImageTarget("pic.webp", "image/webp"),
            galleryImageTarget("pic.webp"),
        )
        // HEIC-семейство и AVIF — MediaStore-типы image/heif / image/avif.
        assertEquals("image/heif", galleryImageTarget("scan.heic").mimeType)
        assertEquals("image/avif", galleryImageTarget("pic.avif").mimeType)
    }

    @Test
    fun `без расширения или с чужим — добавляется png`() {
        // Имя из filenameFromServerFileUrl ("file") без расширения → .png.
        assertEquals(
            GalleryImageTarget("file.png", "image/png"),
            galleryImageTarget("file"),
        )
        // Чужое расширение не картинка — имя + .png (не подменяем расширение).
        assertEquals(
            GalleryImageTarget("archive.zip.png", "image/png"),
            galleryImageTarget("archive.zip"),
        )
        // Dotfile без расширения: ведущая точка — часть имени, не «расширение».
        assertEquals(
            GalleryImageTarget(".gitignore.png", "image/png"),
            galleryImageTarget(".gitignore"),
        )
        // Пустое имя (защита от мусора filenameFromServerFileUrl) → ".png".
        assertEquals(GalleryImageTarget(".png", "image/png"), galleryImageTarget(""))
        // Хвостовая точка не даёт двойную точку: «file.» → «file.png» (N-1).
        assertEquals(
            GalleryImageTarget("file.png", "image/png"),
            galleryImageTarget("file."),
        )
    }

    @Test
    fun `пробелы и кириллица в имени не трогаются`() {
        // Легальные символы имени (percentDecode их сохраняет) — как есть.
        assertEquals(
            GalleryImageTarget("моё фото 1.png", "image/png"),
            galleryImageTarget("моё фото 1.png"),
        )
        assertEquals(
            GalleryImageTarget("a b.jpg", "image/jpeg"),
            galleryImageTarget("a b.jpg"),
        )
    }
}
