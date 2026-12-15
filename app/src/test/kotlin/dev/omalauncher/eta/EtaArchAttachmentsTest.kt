package dev.omalauncher.eta

import dev.omalauncher.linux.GuestFs
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class EtaArchAttachmentsTest {
    @get:Rule val folder = TemporaryFolder()
    private val fs = GuestFs({ File(folder.root, it.removePrefix("/")) }, { it.toPath().startsWith(folder.root.toPath()) })

    @Test fun allVisibleEntriesRemainSelectableAndFilteringOnlyReadsNames() = runBlocking {
        val directory = folder.newFolder("work")
        File(directory, "фото").mkdir()
        File(directory, ".hidden").createNewFile()
        repeat(350) { File(directory, "файл-$it.txt").createNewFile() }
        val entries = etaArchAttachments(fs, "/work")
        assertEquals(351, entries.size)
        assertEquals("фото", entries.first().name)
        assertSame(entries, etaFilterArchAttachments(entries, "  "))
        assertEquals("/work/файл-349.txt", etaFilterArchAttachments(entries, " ФАЙЛ-349 ").single().path)
        assertEquals("фото", etaFilterArchAttachments(entries, "ФОТ").single().name)
        assertEquals(emptyList<Any>(), etaFilterArchAttachments(entries, "work"))
    }

    @Test fun missingInvalidOrNonDirectoryPathsAreNotEmptyFolders() {
        folder.newFolder("empty")
        folder.newFile("file")
        assertEquals(emptyList<Any>(), etaArchAttachments(fs, "/empty"))
        for (invalid in listOf("empty", "/missing", "/file", "/empty\n")) {
            assertThrows(IllegalArgumentException::class.java) { etaArchAttachments(fs, invalid) }
        }
    }
}
