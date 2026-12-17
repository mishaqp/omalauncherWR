package dev.omalauncher.voice

import androidx.compose.runtime.snapshots.Snapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class ParakeetModelTest {
    @Test
    fun speaksTheLauncherLanguagesItKnows() {
        for (tag in listOf("en-US", "en-DE", "de-DE", "de-AT", "es-ES", "pt-BR", "ru-RU", "uk-UA")) assertTrue(tag, ParakeetModel.speaks(Locale.forLanguageTag(tag)))
        for (tag in listOf("ja-JP", "zh-CN", "in-ID", "id-ID")) assertFalse(tag, ParakeetModel.speaks(Locale.forLanguageTag(tag)))
    }

    @Test
    fun theFirstReadOfThePickCanBeInAReadOnlySnapshot() {
        // The drawer asks whether Voice can hear the user inside a snapshotFlow, whose snapshot is read-only.
        val snapshot = Snapshot.takeSnapshot()
        try {
            assertTrue(snapshot.enter { ParakeetModel.files.onState { true }.value })
        } finally {
            snapshot.dispose()
        }
    }

    @Test
    fun downloadIsTheModelAndTheVad() {
        assertEquals(671_220_638L, ParakeetModel.files.size)
    }

    @Test
    fun parakeetFilesUseTheRevisionOfThePinnedEncoder() {
        val parts = ParakeetModel.parts.filter { it.name.startsWith("${ParakeetModel.MODEL}/") }
        val encoder = parts.single { it.name.endsWith("/encoder.int8.onnx") }
        assertEquals(652_282_294L, encoder.size)
        assertEquals("1afbe69c1ffdabee94755f42e4daf1d93549131a3da11356bda84fcef0f2c479", encoder.sha256)
        assertEquals(4, parts.size)
        val revision = "ed5d745623472f97cfc2e6c2916ee248798fc5a8"
        for (part in parts) {
            assertEquals(
                "https://huggingface.co/csukuangfj/sherpa-onnx-nemo-${ParakeetModel.MODEL}/resolve/$revision/${part.name.substringAfter('/')}",
                part.url,
            )
        }
    }

    @Test
    fun sendAfterDefaultIsOneOfTheChoices() {
        assertTrue(VoiceSession.DEFAULT_SEND_AFTER in VoiceSession.SEND_AFTER)
        assertTrue(0L in VoiceSession.SEND_AFTER)
    }
}
