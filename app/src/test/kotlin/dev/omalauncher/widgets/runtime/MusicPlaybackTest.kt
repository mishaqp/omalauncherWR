package dev.omalauncher.widgets.runtime

import android.media.session.PlaybackState
import dev.omalauncher.ui.home.musicTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicPlaybackTest {
    private val playing = MusicPlayback(
        PlaybackState.STATE_PLAYING,
        PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SEEK_TO,
        position = 1_000,
        updated = 2_000,
        speed = 1.5f,
        duration = 10_000,
    )

    @Test
    fun onlyActionsMatchingTheCurrentStateAreOffered() {
        assertTrue(playing.supports(MusicAction.Pause))
        assertTrue(playing.supports(MusicAction.Next))
        assertTrue(playing.supports(MusicAction.Seek))
        assertFalse(playing.supports(MusicAction.Play))
        assertFalse(playing.supports(MusicAction.Previous))
        val paused = playing.copy(state = PlaybackState.STATE_PAUSED)
        assertTrue(paused.supports(MusicAction.Play))
        assertFalse(paused.supports(MusicAction.Pause))
        assertFalse(paused.copy(actions = PlaybackState.ACTION_PAUSE).supports(MusicAction.Play))
        assertFalse(playing.copy(actions = PlaybackState.ACTION_PLAY).supports(MusicAction.Pause))
        assertTrue(playing.copy(actions = PlaybackState.ACTION_SKIP_TO_PREVIOUS).supports(MusicAction.Previous))
        assertFalse(playing.copy(state = PlaybackState.STATE_ERROR).supports(MusicAction.Play))
        assertTrue(MusicAction.entries.none { playing.copy(actions = 0).supports(it) })
    }

    @Test
    fun aSeekRequiresBothTimingAndPlayerSupport() {
        assertFalse(playing.copy(duration = 0).supports(MusicAction.Seek))
        assertFalse(playing.copy(position = PlaybackState.PLAYBACK_POSITION_UNKNOWN).supports(MusicAction.Seek))
        assertFalse(playing.copy(actions = PlaybackState.ACTION_PAUSE).supports(MusicAction.Seek))
        assertNull(playing.copy(position = -1).positionAt(4_000))
    }

    @Test
    fun elapsedTimeTracksPlaybackSpeedAndStopsAtTheEnds() {
        assertEquals(4_000L, playing.positionAt(4_000))
        assertEquals(10_000L, playing.positionAt(90_000))
        assertEquals(0L, playing.copy(speed = -1f).positionAt(9_000))
        assertEquals(1_000L, playing.copy(state = PlaybackState.STATE_PAUSED).positionAt(4_000))
        assertEquals(1_000L, playing.positionAt(1_000))
        assertEquals(1_000L, playing.copy(updated = 0).positionAt(4_000))
        assertEquals(1_000L, playing.copy(speed = Float.NaN).positionAt(4_000))
        assertEquals(4_000L, playing.copy(duration = 0).positionAt(4_000))
    }

    @Test
    fun shortAndHourLongPositionsFitCompactRows() {
        assertEquals("0:00", musicTime(-1))
        assertEquals("0:59", musicTime(59_999))
        assertEquals("1:00", musicTime(60_000))
        assertEquals("1:07:03", musicTime(4_023_999))
    }
}
