package dev.omalauncher.graphics

import android.content.ComponentCallbacks2
import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import dev.omalauncher.App
import java.io.File
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = App::class, sdk = [37])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ThumbnailMemoryTest {
    @Test fun etaPreviewsSerializeAndReuseTheRendererAfterCancellation() = runBlocking {
        val app = RuntimeEnvironment.getApplication() as App
        val display = app.etaDraftDisplay
        val first = display.render { it }
        withTimeout(20_000) {
            val current = launch(start = CoroutineStart.UNDISPATCHED) {
                display.render<Unit> { awaitCancellation() }
            }
            val waiting = async(start = CoroutineStart.UNDISPATCHED) {
                app.etaDraftDisplay.verify { first === it }
            }
            delay(3_600)
            assertFalse(waiting.isCompleted)
            current.cancelAndJoin()
            assertTrue(waiting.await())
            assertFalse(display.verify { awaitCancellation() })
            assertSame(first, display.render { it })
        }
    }

    @Test fun backgroundTrimReleasesCachedPreviewsWithoutRecyclingVisibleImages() {
        val app = RuntimeEnvironment.getApplication()
        val file = File.createTempFile("wallpaper", ".png", app.cacheDir)
        try {
            file.outputStream().use {
                assertTrue(Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it))
            }
            val preview = checkNotNull(Thumbnails.load(file.path, file, 24))
            app.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN)
            assertSame(preview, Thumbnails.cached(file.path, 24))
            app.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)
            assertNull(Thumbnails.cached(file.path, 24))
            assertFalse(preview.asAndroidBitmap().isRecycled)
            assertEquals(24, Thumbnails.load(file.path, file, 24)?.width)
        } finally {
            file.delete()
            Thumbnails.release()
        }
    }
}
