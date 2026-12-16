package dev.omalauncher.eta

import java.io.IOException
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test

class EtaReferenceArchiveTest {
    private val files = mutableMapOf<String, String>()
    private var failIndex = false
    private var failDelete = false
    private fun archive(scope: String = "chat") = EtaConversationArchive(
        scope,
        { name, limit -> files[name]?.also { assertTrue(it.toByteArray().size <= limit) } },
        { name, value ->
            if (name.startsWith("index-") && failIndex) throw IOException("index unavailable")
            files[name] = value
        },
        { name ->
            if (failDelete && name.startsWith("image-")) throw IOException("delete unavailable")
            files.remove(name)
        },
    )
    private val rows = listOf(EtaMessage("user", "Please use the picture."))
    private fun id() = UUID.randomUUID().toString()
    private fun image(n: Int) = EtaAttachment.Image("photo-$n.jpg", byteArrayOf(-1, -40, n.toByte(), -1, -39))
    private fun blobs() = files.keys.filter { it.startsWith("image-") }

    @Test fun resumingAnInterruptedChatUsesOnlyItsVisibleReferenceEvenIfTheSentImageIsArchived() {
        val chat = id()
        val setId = id()
        val photo = image(1)
        val user = EtaMessage("user", "Review", attachmentNames = listOf(photo.name),
            imageAttachmentNames = listOf(photo.name), imageSetId = setId)
        val interrupted = archive().save(chat, null, listOf(user), references = listOf(photo),
            sentImages = listOf(photo), inFlight = true)
        fun reopen(draft: EtaDraft): EtaOutgoingFiles {
            val store = archive()
            val saved = store.history(chat)
            return etaDraftFiles(draft, saved.messages, store.reference(chat), saved.inFlight, canAttachImages = true)
        }
        assertArrayEquals(photo.jpeg, (reopen(EtaDraft()).items.single() as EtaAttachment.Image).jpeg)
        assertTrue(reopen(EtaDraft(referenceOverride = false)).items.isEmpty())
        archive().replaceReference(chat, interrupted.revision, emptyList())
        assertArrayEquals(photo.jpeg, archive().sentImages(chat, setId).single().jpeg)
        assertTrue(reopen(EtaDraft()).items.isEmpty())
        assertTrue(reopen(EtaDraft("Continue", referenceOverride = true)).items.isEmpty())
    }

    @Test fun aPublishedScreenAndItsPhotoCommitTogetherAndCannotReuseAnOlderSet() {
        val chat = id()
        val setId = id()
        val photo = image(1)
        val user = EtaMessage("user", "Make a new screen", attachmentNames = listOf(photo.name),
            imageAttachmentNames = listOf(photo.name), imageSetId = setId, requestId = id())
        val pair = listOf(user, EtaMessage("assistant", "Page added"))
        val images = listOf(photo)
        failIndex = true
        assertThrows(IOException::class.java) {
            archive().save(chat, null, pair, sentImages = images, references = images, completedImageSet = setId)
        }
        assertTrue(archive().sentImages(chat, setId).isEmpty())
        failIndex = false
        assertThrows(IllegalArgumentException::class.java) {
            archive().save(chat, null, pair, sentImages = images, completedImageSet = id())
        }
        val saved = archive().save(chat, null, pair, sentImages = images, references = images, completedImageSet = setId)
        assertEquals(pair, archive().history(chat).messages)
        assertArrayEquals(photo.jpeg, archive().sentImages(chat, setId).single().jpeg)
        assertThrows(IllegalArgumentException::class.java) {
            archive().save(chat, saved.revision, pair + pair, sentImages = images, completedImageSet = setId)
        }
    }

    @Test fun sentImagesFollowTheirMessageAcrossReloadsEvenWhenTheNamesMatch() {
        val chat = id()
        val firstSet = id()
        val secondSet = id()
        val first = image(1)
        val second = image(2).copy(name = first.name)
        val firstRow = EtaMessage("user", "First", attachmentNames = listOf(first.name), imageAttachmentNames = listOf(first.name),
            imageSetId = firstSet)
        val secondRow = firstRow.copy(text = "Second", imageSetId = secondSet)
        val initial = archive().save(chat, null, listOf(firstRow), references = listOf(first), sentImages = listOf(first))
        val current = archive().save(chat, initial.revision, listOf(firstRow, secondRow), references = listOf(second), sentImages = listOf(second))

        assertEquals(listOf(firstRow, secondRow), etaDisplayHistory(archive().history(chat).messages))
        assertArrayEquals(first.jpeg, archive().sentImages(chat, firstSet).single().jpeg)
        assertArrayEquals(second.jpeg, archive().sentImages(chat, secondSet).single().jpeg)
        assertTrue(archive().sentImages(id(), firstSet).isEmpty())
        assertTrue(archive("elsewhere").sentImages(chat, firstSet).isEmpty())
        archive().replaceReference(chat, current.revision, emptyList())
        assertArrayEquals(second.jpeg, archive().sentImages(chat, secondSet).single().jpeg)
        archive().save(chat, current.revision, emptyList())
        assertTrue(files.keys.none { it.startsWith("sent-") })
    }

    @Test fun failedOrRolledBackSendsDoNotLeaveImageSetsInTheConversation() {
        val chat = id()
        val setId = id()
        val image = image(9)
        val draft = EtaMessage("user", "Draft", attachmentNames = listOf(image.name), imageAttachmentNames = listOf(image.name),
            imageSetId = setId)
        val previous = archive().save(chat, null, rows)
        failIndex = true
        assertThrows(IOException::class.java) {
            archive().save(chat, previous.revision, rows + draft, sentImages = listOf(image))
        }
        assertTrue(archive().sentImages(chat, setId).isEmpty())
        assertEquals(rows, archive().history(chat).messages)
        failIndex = false
        val sent = archive().save(chat, previous.revision, rows + draft, sentImages = listOf(image))
        archive().save(chat, sent.revision, rows, discardImageSet = setId)
        assertTrue(archive().sentImages(chat, setId).isEmpty())
        assertEquals(rows, archive().history(chat).messages)
    }

    @Test fun reloadKeepsBothImagesOutOfHistoryAndOtherChatsAndTargets() {
        val chat = id()
        val other = id()
        val start = archive().save(chat, null, rows)
        archive().save(other, null, rows)
        archive("other-scope").save(chat, null, rows)
        val before = files.toMap()
        val two = listOf(image(9), image(10))
        archive().replaceReference(chat, start.revision, two)
        val output = archive().reference(chat)
        assertEquals(two.map { it.name }, output.map { it.name })
        two.zip(output).forEach { (expected, stored) -> assertArrayEquals(expected.jpeg, stored.jpeg) }
        assertTrue(archive().reference(other).isEmpty())
        assertTrue(archive("other-scope").reference(chat).isEmpty())
        assertEquals(rows, archive().history(chat).messages)
        assertEquals(before.filterKeys { !it.startsWith("index-") }, files.filterKeys { !it.startsWith("index-") && !it.startsWith("image-") })
        assertFalse(files.getValue("index-chat").contains("photo-"))
        val next = archive().save(chat, start.revision, rows + EtaMessage("user", "Continue"), inFlight = true)
        assertEquals(two.map { it.name }, archive().reference(chat).map { it.name })
        assertThrows(EtaHistoryConflict::class.java) { archive().replaceReference(chat, start.revision, listOf(image(20))) }
        archive().replaceReference(chat, next.revision, emptyList())
        assertTrue(blobs().isEmpty())
    }

    @Test fun latestSixReferenceSetsSurviveAndDeletingOneCannotResurrectIt() {
        val ids = (1..7).map { id() }
        val revisions = ids.associateWith { archive().save(it, null, rows).revision }
        for (i in 0..5) archive().replaceReference(ids[i], revisions[ids[i]], listOf(image(i)))
        archive().replaceReference(ids[0], revisions[ids[0]], listOf(image(22)))
        archive().replaceReference(ids[6], revisions[ids[6]], listOf(image(30)))
        assertTrue(archive().reference(ids[1]).isEmpty())
        assertEquals(image(22).name, archive().reference(ids[0]).single().name)
        assertEquals(6, blobs().size)
        archive().save(ids[0], revisions[ids[0]], emptyList())
        assertTrue(archive().reference(ids[0]).isEmpty())
        assertEquals(5, blobs().size)
        assertThrows(EtaHistoryConflict::class.java) { archive().replaceReference(ids[0], revisions[ids[0]], listOf(image(33))) }
        archive().save(ids[0], null, rows)
        assertTrue(archive().reference(ids[0]).isEmpty())
    }

    @Test fun failedReplacementAndDeletionPreservePreviousReferenceAndClearStaging() {
        val chat = id()
        val revision = archive().save(chat, null, rows).revision
        archive().replaceReference(chat, revision, listOf(image(1)))
        val committed = files.toMap()
        failIndex = true
        assertThrows(IOException::class.java) { archive().replaceReference(chat, revision, listOf(image(2))) }
        assertThrows(IOException::class.java) { archive().save(chat, revision, emptyList()) }
        failIndex = false
        assertEquals(committed, files)
        assertArrayEquals(image(1).jpeg, archive().reference(chat).single().jpeg)
        failDelete = true
        archive().replaceReference(chat, revision, listOf(image(7)))
        failDelete = false
        assertEquals(image(7).name, archive().reference(chat).single().name)
        assertEquals(1, blobs().size)
    }

    @Test fun imageAndPromptCheckpointAreAtomicEvenIfReclamationWasInterrupted() {
        val chat = id()
        val before = archive().save(chat, null, rows, inFlight = true, references = listOf(image(1)))
        val newerRows = rows + EtaMessage("user", "Use the new reference instead")
        val stored = files.toMap()
        failIndex = true
        failDelete = true
        assertThrows(IOException::class.java) {
            archive().save(chat, before.revision, newerRows, inFlight = true, references = listOf(image(2)))
        }
        failIndex = false
        failDelete = false
        val reopened = archive()
        assertEquals(rows, reopened.history(chat).messages)
        assertArrayEquals(image(1).jpeg, reopened.reference(chat).single().jpeg)
        assertEquals(stored, files)
        val accepted = reopened.save(chat, before.revision, newerRows, inFlight = true, references = listOf(image(2)))
        assertEquals(accepted.revision, archive().history(chat).revision)
        assertArrayEquals(image(2).jpeg, archive().reference(chat).single().jpeg)
        assertEquals(1, blobs().size)
    }

    @Test fun maxSizeJpegsRoundTripAndAReferenceOwnedByAnotherChatIsRejected() {
        val chat = id()
        val other = id()
        val jpeg = ByteArray(350 * 1024) { -1 }.also { it[1] = -40; it[it.lastIndex] = -39 }
        val both = listOf(EtaAttachment.Image("one.jpg", jpeg), EtaAttachment.Image("two.jpg", jpeg.copyOf()))
        archive().save(chat, null, rows, references = both)
        val good = blobs().single()
        assertTrue(files.getValue(good).length + 28 <= 1024 * 1024)
        assertArrayEquals(jpeg, archive().reference(chat)[1].jpeg)
        archive().save(other, null, rows, references = listOf(image(3)))
        val otherBlob = blobs().single { it != good }
        files[good] = files.getValue(otherBlob)
        assertThrows(IOException::class.java) { archive().reference(chat) }
        assertEquals(rows, archive().history(chat).messages)
    }

    @Test fun oldHistoriesDefaultToNoImagesAndInvalidInputsCannotDisplaceValidSet() {
        files["chat"] = """[{"role":"user","text":"old","attachment_names":["old.jpg"]}]"""
        assertTrue(archive().reference("legacy").isEmpty())
        val revision = archive().history("legacy").revision
        archive().replaceReference("legacy", revision, listOf(image(3)))
        for (invalid in listOf(
            listOf(image(1), image(2), image(3)),
            listOf(EtaAttachment.Image("x.jpg", byteArrayOf(1, 2, 3))),
            listOf(EtaAttachment.Image("x.jpg", ByteArray(350 * 1024 + 1))),
            listOf(image(1).copy(name = "../private.jpg")),
        )) {
            assertThrows(IllegalArgumentException::class.java) { archive().replaceReference("legacy", revision, invalid) }
        }
        assertEquals(image(3).name, archive().reference("legacy").single().name)
    }
}
