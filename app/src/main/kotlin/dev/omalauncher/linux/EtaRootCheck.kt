package dev.omalauncher.linux

internal enum class EtaRootCheck {
    Ready, LinuxStopped, StartFailed, TimedOut, Unconfirmed, ArchFailed, AndroidFailed, Failed, Cancelled,
}
