package dev.omalauncher.ui.home

private fun String.searchTerm() = trim().lowercase().replace('ё', 'е').replace("‑", "-")

internal enum class DrawerAction(val panel: String?, vararg val terms: String) {
    Light(null, "torch", "flashlight", "фонарик", "вспышка"),
    Wifi("wifi", "wifi", "wi-fi", "wi fi", "вайфай", "вай фай", "сеть", "интернет"),
    Bluetooth("bluetooth", "bluetooth", "блютуз", "блютус"),
    Volume("volume", "volume", "sound", "звук", "громкость"),
    Dnd("dnd", "dnd", "do not disturb", "не беспокоить"),
    Dark("dark", "dark mode", "темная тема", "ночной режим"),
    Battery("battery", "battery", "power saver", "заряд", "батарея", "экономия заряда"),
    Display("display", "display", "screen", "brightness", "экран", "яркость"),
    Nfc("nfc", "nfc", "нфс"),
    Location("location", "location", "gps", "геолокация", "местоположение"),
    Launcher(null, "launcher settings", "oml", "настройки лаунчера", "лаунчер"),
    Notifications("notifications", "notifications", "уведомления"),
    ;

    fun matches(query: String, label: String): Boolean {
        if (query.length !in 2..64) return false
        val term = query.searchTerm()
        return term.length >= 2 && (terms.any { it.startsWith(term) } || label.searchTerm().startsWith(term))
    }
}
