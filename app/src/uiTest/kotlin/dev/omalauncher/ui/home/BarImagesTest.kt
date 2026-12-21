package dev.omalauncher.ui.home

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.media.ExifInterface
import android.net.Uri
import androidx.compose.ui.graphics.asAndroidBitmap
import dev.omalauncher.bar.BarDesign
import dev.omalauncher.widgets.lang.sha256Hex
import java.io.ByteArrayOutputStream
import java.io.File
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [37])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BarImagesTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val folder get() = File(context.noBackupFilesDir, "bar-images")

    private suspend fun pick(bytes: ByteArray, settings: PromptBarSettings? = null): String? {
        val uri = Uri.parse("content://picker/private-photo")
        shadowOf(context.contentResolver).registerInputStream(uri, bytes.inputStream())
        return importBarImage(context, uri, settings)
    }

    private fun bitmap(format: Bitmap.CompressFormat): ByteArray {
        val bitmap = Bitmap.createBitmap(2560, 960, Bitmap.Config.ARGB_8888)
        return try {
            bitmap.eraseColor(Color.BLUE)
            val out = ByteArrayOutputStream()
            check(bitmap.compress(format, 94, out))
            out.toByteArray()
        } finally {
            bitmap.recycle()
        }
    }

    @Test fun normalizedCopiesArePrivateBoundedDeduplicatedAndRemovable() = runBlocking {
        val png = bitmap(Bitmap.CompressFormat.PNG)
        val id = checkNotNull(pick(png))
        assertTrue(BarDesign.isImageId(id))
        assertEquals(id, pick(png))
        val copy = folder.listFiles()!!.single()
        assertTrue(copy.length() in 1..1_048_576)
        assertEquals(id, sha256Hex(copy.readBytes()))
        val image = checkNotNull(loadBarImage(context, id))
        assertEquals(1280, image.width)
        assertEquals(480, image.height)
        val thumb = checkNotNull(loadBarImage(context, id, true))
        assertEquals(160, thumb.width)
        assertEquals(60, thumb.height)
        assertSame(thumb, loadBarImage(context, id, true))
        assertNull(loadBarImage(context, "../$id"))
        deleteBarImage(context, id)
        assertFalse(copy.exists())
        assertNull(loadBarImage(context, id))
        assertNull(loadBarImage(context, id, true))
        assertFalse(image.asAndroidBitmap().isRecycled)
    }

    @Test fun restoredLibraryFreesMissingSlotsWithoutLosingStylesOrOtherLocalFiles() = runBlocking {
        val prefs = context.getSharedPreferences("bar-gallery", Context.MODE_PRIVATE)
        val settings = PromptBarSettings(prefs)
        val png = bitmap(Bitmap.CompressFormat.PNG)
        val id = checkNotNull(pick(png, settings))
        val style = checkNotNull(PromptBarStyle.fromDesign(BarDesign(image = id)))
        settings.applyStyle(style)
        assertTrue(settings.savePreset("Local", style))
        assertFalse(deleteBarImage(context, id, settings))
        repeat(PromptBarSettings.MAX_IMAGES - 1) { assertTrue(settings.addImage(it.toString().padStart(64, '0'))) }
        val restored = PromptBarSettings(prefs)
        assertEquals(PromptBarSettings.MAX_IMAGES, restored.images.size)
        assertTrue(File(folder, id).delete())
        val partial = File(folder, "import123.part").apply { writeBytes(png) }
        val other = File(folder, sha256Hex(png)).apply { writeBytes(png) }
        reconcileBarImages(context, restored)
        val reopened = PromptBarSettings(prefs)
        assertTrue(reopened.images.isEmpty())
        assertEquals(id, reopened.custom?.design?.image)
        assertEquals(id, reopened.presets["Local"]?.design?.image)
        assertTrue(other.exists())
        assertFalse(partial.exists())
        assertNull(loadBarImage(context, id, true))
        assertEquals(id, pick(png, reopened))
        assertEquals(setOf(id), PromptBarSettings(prefs).images)
        assertEquals(160, loadBarImage(context, id, true)?.width)
    }

    @Test fun cancelledPickerCompletesDeletionOnceTheLibraryEntryIsRemoved() = runBlocking {
        val prefs = context.getSharedPreferences("bar-deletion", Context.MODE_PRIVATE)
        val settings = PromptBarSettings(prefs)
        val id = checkNotNull(pick(bitmap(Bitmap.CompressFormat.PNG), settings))
        val removal = launch(start = CoroutineStart.UNDISPATCHED) {
            deleteBarImage(context, id, settings)
        }
        assertFalse(id in settings.images)
        removal.cancelAndJoin()
        assertFalse(File(folder, id).exists())
        assertNull(loadBarImage(context, id, true))
        assertTrue(PromptBarSettings(prefs).images.isEmpty())
    }

    @Test fun jpegOrientationIsAppliedAndMetadataDiscarded() = runBlocking {
        val source = File(context.cacheDir, "camera.jpg")
        source.writeBytes(bitmap(Bitmap.CompressFormat.JPEG))
        ExifInterface(source.path).apply {
            setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString())
            setAttribute(ExifInterface.TAG_MODEL, "PrivateCamera")
            saveAttributes()
        }
        val id = checkNotNull(pick(source.readBytes()))
        val image = checkNotNull(loadBarImage(context, id))
        assertEquals(480, image.width)
        assertEquals(1280, image.height)
        assertFalse(folder.listFiles()!!.single().readBytes().decodeToString().contains("PrivateCamera"))
    }

    @Test fun webpAndStaticSvgPreserveProportionsAndTransparency() = runBlocking {
        val webp = checkNotNull(pick(bitmap(Bitmap.CompressFormat.WEBP_LOSSY)))
        assertEquals(1280, loadBarImage(context, webp)?.width)
        val svg = """<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 20 10">
            <g fill="#44ccff"><circle cx="10" cy="5" r="4"/></g>
        </svg>"""
        val id = checkNotNull(pick(svg.encodeToByteArray()))
        val art = checkNotNull(loadBarImage(context, id)).asAndroidBitmap()
        assertEquals(art.width, art.height * 2)
        assertEquals(0, Color.alpha(art.getPixel(0, 0)))
        assertEquals(255, Color.alpha(art.getPixel(art.width / 2, art.height / 2)))
    }

    @Test fun rejectsOversizeRasterAndDoesNotUseReplacedOrDamagedCopies() = runBlocking {
        val wide = Bitmap.createBitmap(16_385, 1, Bitmap.Config.ARGB_8888)
        val out = ByteArrayOutputStream()
        assertTrue(wide.compress(Bitmap.CompressFormat.PNG, 100, out))
        wide.recycle()
        assertNull(pick(out.toByteArray()))
        val photo = bitmap(Bitmap.CompressFormat.JPEG)
        assertNull(pick(photo.copyOf((12 shl 20) + 1)))
        val id = checkNotNull(pick(photo))
        val copy = folder.listFiles()!!.single()
        copy.writeBytes(photo)
        assertNull(loadBarImage(context, id))
        copy.writeBytes(byteArrayOf(1, 2, 3))
        assertNull(loadBarImage(context, id, true))
        assertEquals(id, pick(photo))
        assertEquals(1280, loadBarImage(context, id)?.width)
    }

    @Test fun externalReferencesActiveContentMalformedOrOversizeInputLeaveNoFiles() = runBlocking {
        assertNull(importBarImage(context, Uri.parse("file:///private.png")))
        assertNull(importBarImage(context, Uri.parse("https://example.org/a.png")))
        val rect = """<rect width="8" height="8"/>"""
        for (extra in listOf(
            "<script>alert(1)</script>", """<image href="https://example.org/image"/>""",
            """<use href="#recurse"/>""", """<path onload="bad()"/>""",
            """<path fill="url(file:///private)"/>""", "<g>".repeat(100) + "</g>".repeat(100),
            "<desc>" + "x".repeat(256 * 1024) + "</desc>",
        )) {
            assertNull(pick("""<svg viewBox="0 0 8 8">$rect$extra</svg>""".encodeToByteArray()))
        }
        assertNull(pick("""<!DOCTYPE svg [<!ENTITY x "x">]><svg viewBox="0 0 8 8">$rect</svg>""".encodeToByteArray()))
        assertNull(pick(byteArrayOf(1, 2, 3)))
        assertTrue(folder.listFiles().isNullOrEmpty())
    }
}
