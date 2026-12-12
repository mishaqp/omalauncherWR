package dev.omalauncher.system

import android.content.Context
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import android.os.Process
import dev.omalauncher.BuildConfig
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.system.exitProcess

internal class ShizukuUserService(context: Context) : Binder(DESCRIPTOR) {
    private val owner = context.applicationInfo.uid
    private val used = AtomicBoolean()

    init {
        require(context.packageName == BuildConfig.APPLICATION_ID && Process.isApplicationUid(owner))
        require(Process.myUid() == Process.SHELL_UID || Process.myUid() == Process.ROOT_UID)
    }

    override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
        if (code == DESTROY) {
            if (getCallingUid() != Process.myUid() || flags and IBinder.FLAG_ONEWAY == 0) return false
            data.enforceInterface(DESCRIPTOR)
            exitProcess(0)
        }
        if (code != EXECUTE) return super.onTransact(code, data, reply, flags)
        if (getCallingUid() != owner || reply == null || flags and IBinder.FLAG_ONEWAY != 0) return false
        data.enforceInterface(DESCRIPTOR)
        val raw = data.readString() ?: return false
        if (data.dataAvail() != 0) return false
        val command = SystemCommand.decode(raw) ?: return false
        if (command is SystemCommand.Stop && (command.user != owner / 100000 || command.pkg == BuildConfig.APPLICATION_ID)) return false
        if (!used.compareAndSet(false, true)) return false
        val ok = try {
            CommandRunner.shell(command)
        } catch (_: Exception) {
            false
        }
        reply.writeNoException()
        reply.writeInt(if (ok) 1 else 0)
        return true
    }

    companion object {
        const val DESCRIPTOR = "dev.omalauncher.oml.system.Command"
        const val EXECUTE = IBinder.FIRST_CALL_TRANSACTION
        private const val DESTROY = 16777115
    }
}
