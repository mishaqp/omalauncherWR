package dev.omalauncher.widgets.runtime

import dev.omalauncher.widgets.lang.Compiler
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.lang.reflect.Proxy

class WidgetImagesTest {
    @Test fun anEvictedDownloadCannotReportALateFailure() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        val base = Proxy.newProxyInstance(Services::class.java.classLoader, arrayOf(Services::class.java)) { _, _, _ -> null } as Services
        val services = object : Services by base {
            override suspend fun remoteFile(url: String): File? {
                started.complete(Unit)
                finish.await()
                return null
            }
        }
        val program = Compiler.compile("widget {\n meta { owl: 31 }\n Image { src: \"~/pet.gif\" }\n}")
        val errors = mutableListOf<String>()
        var now = 0L
        val images = WidgetImages(program, services, errors::add, uptime = { now })
        val old = "https://example.org/old.gif"
        withTimeout(5_000) {
            images.scope = this
            images.image(old)
            started.await()
            now = 5_000L
            coroutineScope {
                images.scope = this
                repeat(64) { images.image("asset:$it") }
            }
            finish.complete(Unit)
        }
        assertTrue(errors.any { "asset:63" in it })
        assertFalse(errors.any { old in it })
    }
}
