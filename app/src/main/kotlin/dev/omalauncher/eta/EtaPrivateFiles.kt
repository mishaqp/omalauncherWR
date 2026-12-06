package dev.omalauncher.eta

internal interface EtaPrivateFiles {
    fun read(name: String, maxBytes: Int): ByteArray?
    fun write(name: String, bytes: ByteArray)
    fun delete(name: String)
    fun names(): List<String>
    fun <T> locked(action: () -> T): T
}
