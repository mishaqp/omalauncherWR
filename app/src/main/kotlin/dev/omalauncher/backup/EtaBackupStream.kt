package dev.omalauncher.backup

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

internal object EtaBackupStream {
    const val MAX_FILE = 2L shl 30
    private const val MAX_RECORD = 10 shl 20
    private const val MAX_RECORDS = 100_000
    private const val HEADER = "OML-Eta-v1"

    private fun cipher(mode: Int, key: ByteArray, index: Int, keys: Boolean, workshop: Boolean): Cipher {
        val nonce = ByteBuffer.allocate(12).putInt(1).putLong(index.toLong()).array()
        return Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
            updateAAD((if (workshop) "$HEADER/$keys/workshop-v1" else "$HEADER/$keys").toByteArray())
        }
    }

    fun write(file: File, password: String, keys: Boolean, workshop: Boolean = false, produce: ((String, Long, ByteArray) -> Unit) -> Unit) {
        require(password.length >= BackupKeys.MIN_PASSWORD)
        val secret = ByteArray(32).also(SecureRandom()::nextBytes)
        DataOutputStream(file.outputStream().buffered()).use { out ->
            out.writeUTF(BackupKeys.lock(mapOf(HEADER to secret), password))
            var index = 0
            fun record(plain: ByteArray) {
                require(index <= MAX_RECORDS && plain.size <= MAX_RECORD)
                val sealed = cipher(Cipher.ENCRYPT_MODE, secret, index++, keys, workshop).doFinal(plain)
                out.writeInt(sealed.size)
                out.write(sealed)
                if (out.size().toLong() >= MAX_FILE - 64) throw IOException("Eta backup too large")
            }
            produce { name, time, data ->
                val path = name.toByteArray()
                require(path.size in 1..256 && data.size <= MAX_RECORD - 268)
                record(ByteBuffer.allocate(12 + path.size + data.size).putInt(path.size).put(path).putLong(time).put(data).array())
            }
            record(ByteArray(0))
        }
    }

    fun read(file: File, password: String, keys: Boolean, workshop: Boolean = false, consume: (String, Long, ByteArray) -> Unit) {
        if (password.isEmpty()) throw WrongPassword()
        try {
            DataInputStream(file.inputStream().buffered()).use { input ->
                val secret = BackupKeys.unlock(input.readUTF(), password)[HEADER] ?: throw NotABackup()
                require(secret.size == 32)
                val seen = hashSetOf<String>()
                while (true) {
                    val size = input.readInt()
                    require(size in 16..MAX_RECORD + 16 && seen.size <= MAX_RECORDS)
                    val plain = cipher(Cipher.DECRYPT_MODE, secret, seen.size, keys, workshop)
                        .doFinal(ByteArray(size).also(input::readFully))
                    if (plain.isEmpty()) {
                        require(input.read() == -1)
                        break
                    }
                    val buffer = ByteBuffer.wrap(plain)
                    val length = buffer.int
                    require(length in 1..256)
                    val name = ByteArray(length).also { buffer.get(it) }.decodeToString(throwOnInvalidSequence = true)
                    require(seen.add(name))
                    val time = buffer.long
                    consume(name, time, ByteArray(buffer.remaining()).also { buffer.get(it) })
                }
            }
        } catch (e: WrongPassword) {
            throw e
        } catch (e: Exception) {
            throw NotABackup(e)
        }
    }
}
