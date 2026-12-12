package tv.torrframe.core.storage

internal enum class UiTheme(val id: String) {
    Dark("dark"),
    Light("light"),
    Amoled("amoled");

    companion object {
        fun normalized(id: String?) = entries.firstOrNull { it.id == id } ?: Dark
    }
}
