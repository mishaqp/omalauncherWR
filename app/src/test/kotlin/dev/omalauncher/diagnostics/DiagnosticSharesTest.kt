package dev.omalauncher.diagnostics

import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class DiagnosticSharesTest {
    @Test fun clearingPurgesTemporaryExportsAndRejectsStaleLauncherReports() {
        val dir = Files.createTempDirectory("oml-share").toFile()
        try {
            val version = DiagnosticShares.revision.value
            val unrelated = dir.resolve("share/other/important")
            unrelated.parentFile?.mkdirs()
            unrelated.writeText("keep")
            val file = DiagnosticShares.stage(dir, version) { it.write(1) }
            assertTrue(file.isFile)
            DiagnosticShares.clear(dir)
            assertFalse(file.exists())
            assertTrue(unrelated.isFile)
            assertTrue(runCatching { DiagnosticShares.stage(dir, version) { it.write(2) } }.isFailure)
            assertTrue(DiagnosticShares.stage(dir, DiagnosticShares.revision.value) { it.write(3) }.isFile)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun partialExportsAreRemovedAndCompletedCopiesAreBounded() {
        val dir = Files.createTempDirectory("oml-shares").toFile()
        try {
            assertTrue(runCatching { DiagnosticShares.stage(dir, null) { it.write(1)
                error("interrupted") } }.isFailure)
            assertTrue(dir.walkTopDown().none { it.isFile })
            val old = DiagnosticShares.stage(dir, null) { it.write(2) }
            assertTrue(old.setLastModified(System.currentTimeMillis() - 7_200_000))
            repeat(14) { DiagnosticShares.stage(dir, null) { output -> output.write(it) } }
            assertFalse(old.exists())
            assertEquals(8, dir.walkTopDown().count { it.isFile })
        } finally {
            dir.deleteRecursively()
        }
    }
}
