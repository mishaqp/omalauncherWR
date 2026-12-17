package dev.omalauncher.apps

import android.content.Intent
import org.junit.Assert.*
import org.junit.Test

class IconJourneyTest {
    @Test fun centersInsideMeasuredIconInsteadOfUsingTheFingerOrIncludingTheLabel() {
        assertEquals(IconFrame(60, 300, 64), iconFrame(40, 300, 104, 64, 500, 1000))
        assertEquals(IconFrame(30, 320, 64), iconFrame(30, 300, 64, 104, 500, 1000))
        assertEquals(IconFrame(436, 936, 64), iconFrame(436, 936, 64, 64, 500, 1000))
    }

    @Test fun neverTargetsTheNextPageOrAnIconClippedAfterRotation() {
        assertNull(iconFrame(-1, 200, 80, 80, 540, 920))
        assertNull(iconFrame(461, 200, 80, 80, 540, 920))
        assertNull(iconFrame(1, 600, 80, 80, 920, 540))
        assertNull(iconFrame(1, 10, 0, 0, 920, 540))
        assertNull(iconFrame(Int.MAX_VALUE, 10, 80, 80, 920, 540))
    }

    private val notes = IconKey("test.notes", null, "Notes")
    private val home = IconCandidate(notes, IconSource.GRID, Any(), IconFrame(120, 55, 74))
    private val dock = IconCandidate(notes, IconSource.DOCK, Any(), IconFrame(84, 750, 62))
    private val launch = IconLaunch(notes, 0, IconSource.DOCK, dock.token, 29_083)

    @Test fun onlyTheLatestSuccessfulLaunchCanReplyAndOnlyOnce() {
        val trip = IconJourney<Int>()
        trip.start(launch)
        val next = launch.copy(at = 29_090)
        trip.start(next)
        assertFalse(trip.consume(launch))
        assertTrue(trip.consume(next))
        assertFalse(trip.consume(next))
        assertEquals(QuickstepResult.NO_LAUNCH, trip.refusal(notes.pkg, 0, 29_110))
    }

    @Test fun invalidRequestsCannotStealALegitimateReturnOrReadAnUnrelatedProfile() {
        val trip = IconJourney<Int>()
        trip.start(launch)
        assertEquals(QuickstepResult.DIFFERENT_APP, trip.refusal("other", 0, 30_000))
        assertEquals(QuickstepResult.DIFFERENT_PROFILE, trip.refusal(notes.pkg, 10, 30_000))
        assertNull(trip.refusal(notes.pkg, 0, 30_001))
        assertEquals(QuickstepResult.EXPIRED, trip.refusal(notes.pkg, 0, 29_082))
        assertEquals(QuickstepResult.EXPIRED, trip.refusal(notes.pkg, 0, 1_829_084))
        trip.clear()
        assertEquals(QuickstepResult.NO_LAUNCH, trip.refusal(notes.pkg, 0, 30_002))
    }

    @Test fun returnFromHyprlandOnOmlResolvesCurrentPositionEvenAfterIntermediateHome() {
        val trip = IconJourney<Int>()
        trip.start(launch)
        trip.homeWithoutContract()
        trip.focus(31_362)
        assertNull(trip.refusal(notes.pkg, 0, 36_713))
        assertEquals(home, selectIcon(trip.current!!, "Read", listOf(home)).icon)
        assertEquals(QuickstepResult.NO_VISIBLE_ICON, selectIcon(launch, "Read", emptyList()).result)
        val moved = home.copy(frame = IconFrame(400, 290, 90))
        assertEquals(moved, selectIcon(launch, "Read", listOf(moved)).icon)
    }

    @Test fun backAndOrdinaryHomeHaveBoundedWindowsForAnOutOfOrderCallback() {
        val trip = IconJourney<Int>()
        trip.start(launch)
        trip.focus(31_362)
        assertNull(trip.refusal(notes.pkg, 0, 31_372))
        assertEquals(QuickstepResult.EXPIRED, trip.refusal(notes.pkg, 0, 31_863))
        trip.start(launch)
        trip.homeWithoutContract()
        trip.focus(31_362)
        trip.focus(90_000)
        assertNull(trip.refusal(notes.pkg, 0, 89_360))
        assertEquals(QuickstepResult.EXPIRED, trip.refusal(notes.pkg, 0, 121_363))
    }

    @Test fun originalWinsOverDuplicateThenExactComponentThenUniquePackage() {
        val other = home.copy(key = notes.copy(activity = "Other"), token = Any())
        assertEquals(dock, selectIcon(launch, "Other", listOf(home, other, dock)).icon)
        assertEquals(home, selectIcon(launch, "Other", listOf(other, home)).icon)
        assertEquals(IconMatch.TASK, selectIcon(launch, "Other", listOf(other)).match)
        assertEquals(IconMatch.PACKAGE, selectIcon(launch, "Read", listOf(other)).match)
        val alternate = other.copy(key = notes.copy(activity = "Alternate"), frame = dock.frame)
        assertEquals(QuickstepResult.AMBIGUOUS, selectIcon(launch, "Read", listOf(other, alternate)).result)
        assertEquals(QuickstepResult.AMBIGUOUS, selectIcon(launch, "Read", listOf(other, alternate.copy(source = IconSource.DOCK))).result)
    }

    @Test fun packageFallbackHandlesTwoActivitiesInOneFolderAndADuplicateElsewhereInAnyOrder() {
        val first = home.copy(source = IconSource.FOLDER, key = notes.copy(activity = "Other"))
        val second = first.copy(key = notes.copy(activity = "Alternate"))
        val copy = dock.copy(key = first.key)
        assertEquals(first.frame, selectIcon(launch, "Read", listOf(first, second)).icon?.frame)
        for (icons in listOf(listOf(first, second, copy), listOf(second, copy, first), listOf(copy, first, second))) {
            assertEquals(QuickstepResult.AMBIGUOUS, selectIcon(launch, "Read", icons).result)
        }
    }

    @Test fun drawerIsOnlyALaunchSourceAndCannotBecomeAnInvisibleDestination() {
        val source = launch.copy(source = IconSource.DRAWER, anchor = null)
        val drawer = home.copy(source = IconSource.DRAWER)
        val strip = home.copy(source = IconSource.STRIP)
        assertNull(selectIcon(source, "Notes", listOf(drawer)).icon)
        assertEquals(home, selectIcon(source, "Notes", listOf(drawer, strip, home)).icon)
        assertEquals(strip, selectIcon(source, "Notes", listOf(drawer, strip)).icon)
    }

    @Test fun closedFolderOwnsOnlyItsMembersAndNeverACloneOrAnotherChat() {
        val chat = notes.copy(activity = null, shortcut = "chat")
        val item = home.copy(key = chat, source = IconSource.FOLDER)
        val source = launch.copy(key = chat, source = IconSource.FOLDER_ITEM)
        assertEquals(item, selectIcon(source, "Notes", listOf(dock, item)).icon)
        assertNull(selectIcon(launch, "Notes", listOf(item)).icon)
        assertNull(selectIcon(source, "Notes", listOf(item.copy(key = chat.copy(shortcut = "other")))).icon)
        assertNull(selectIcon(source, "Notes", listOf(item.copy(key = chat.copy(profile = 40L)))).icon)
        assertEquals(home, selectIcon(source, "Notes", listOf(home)).icon)
    }

    @Test fun rebuiltSourceRetainsPriorityWhenTheOriginalTokenIsGone() {
        val strip = home.copy(source = IconSource.STRIP, token = Any(), frame = IconFrame(30, 800, 64))
        val recent = launch.copy(source = IconSource.STRIP, anchor = Any())
        assertTrue(selectIcon(recent, "Notes", listOf(home)).awaitPlacement(recent.source))
        assertFalse(selectIcon(recent, "Notes", listOf(home, strip)).awaitPlacement(recent.source))
        assertFalse(selectIcon(launch, "Notes", listOf(home)).awaitPlacement(launch.source))
        assertEquals(strip, selectIcon(recent, "Notes", listOf(home, dock, strip)).icon)
        assertEquals(dock, selectIcon(recent, "Notes", listOf(home, dock)).icon)
        val folder = home.copy(source = IconSource.FOLDER)
        val child = launch.copy(source = IconSource.FOLDER_ITEM, anchor = Any())
        assertEquals(folder, selectIcon(child, "Notes", listOf(dock, folder)).icon)
    }

    @Test fun onlyVerifiedRecentsCanReceiveCoordinatesForAnotherUser() {
        assertTrue(permitsIconReply(-1, true) { error("unknown uid") })
        assertFalse(permitsIconReply(-1, false) { error("unknown uid") })
        assertFalse(permitsIconReply(10001, true) { false })
        assertFalse(permitsIconReply(10001, false) { false })
        assertTrue(permitsIconReply(10001, false) { it == 10001 })
    }

    @Test fun profileSerialIsNotTheUserIdentifier() {
        val clone = notes.copy(profile = 51L)
        val user = launch.copy(key = clone, user = 10)
        val trip = IconJourney<Int>().apply { start(user) }
        assertNull(trip.refusal(notes.pkg, 10, 30_000))
        assertEquals(QuickstepResult.DIFFERENT_PROFILE, trip.refusal(notes.pkg, 51, 30_000))
        assertNull(selectIcon(user, "Notes", listOf(home, dock)).icon)
        val badge = home.copy(key = clone)
        assertEquals(badge, selectIcon(user, "Notes", listOf(home, dock, badge)).icon)
    }

    @Test fun returningFromQuickstepOrTranslucentAppIsNotASecondHomePress() {
        assertTrue(repeatHome(false, true, Intent.FLAG_ACTIVITY_NEW_TASK, false))
        assertFalse(repeatHome(false, true, Intent.FLAG_ACTIVITY_NEW_TASK, true))
        assertFalse(repeatHome(false, false, 0, false))
        assertFalse(repeatHome(false, true, Intent.FLAG_ACTIVITY_BROUGHT_TO_FRONT, false))
        assertFalse(repeatHome(true, true, 0, false))
    }
}
