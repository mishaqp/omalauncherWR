package dev.omalauncher

import org.junit.Assert.*
import org.junit.Test

class RecoveryLogTest {
    @Test fun previousProcessOnlyAcceptsStructuredRows() {
        val known = RecoverySample(180, RecoveryEvent.EDGE_CANCEL, HomeMode.HYPR, 66, 197)
        assertEquals(known, RecoverySample.read(known.row()))
        for (invalid in listOf(
            known.row() + " private title", "20 START package.name 123 12", "21 private OML 1 1",
            "4 FOCUS_IN OML -2 0", "0 RESUME ANDROID 0 256", "partial", "",
        )) assertNull(RecoverySample.read(invalid))
    }

    @Test fun journalIsBoundedAndSnapshotIsIndependent() {
        val log = RecoveryLog()
        repeat(300) { log.add(RecoverySample(it.toLong(), RecoveryEvent.START, HomeMode.OML, 0, 0)) }
        val copy = log.snapshot()
        log.add(RecoverySample(300, RecoveryEvent.STOP, HomeMode.HYPR, 0, 3))
        assertEquals(RecoveryLog.LIMIT, copy.size)
        assertEquals(299L, copy.last().at)
        assertEquals((301 - RecoveryLog.LIMIT).toLong(), log.snapshot().first().at)
    }

    @Test fun stallReportsOnlyACategory() {
        fun sample(name: String) = StackTraceElement(name, "private", "file", 123)
        val frames = arrayOf(sample("dev.omalauncher.wayland.WindowRenderer"), sample("java.util.concurrent.locks.ReentrantLock"))
        assertEquals(RecoveryEvent.STALL_RENDER, RecoveryLog.classify(frames))
        assertEquals(RecoveryEvent.STALL_BINDER, RecoveryLog.classify(frames + sample("android.os.BinderProxy")))
        assertEquals(RecoveryEvent.STALL_OTHER, RecoveryLog.classify(arrayOf(sample("private"))))
    }
}
