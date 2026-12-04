package dev.omalauncher.widgets.lang

object KwgtSignalWords {
    private val name = Regex("[a-z][a-z0-9_]{0,31}")
    private val value = Regex("[A-Za-z0-9_-][A-Za-z0-9_.-]{0,63}")

    fun validName(text: String?) = text != null && name.matches(text)

    fun validValue(text: String?) = text != null && value.matches(text)
}
