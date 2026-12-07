package tv.torrframe.core.storage

object MetadataPriority {
    val defaultOrder = listOf("OMDb", "TMDB", "Kinopoisk")
    fun normalized(values: List<String>): List<String> {
        val valid = values.filter { it in defaultOrder }.distinct()
        return valid + defaultOrder.filter { it !in valid }
    }
    fun move(values: List<String>, provider: String, direction: Int): List<String> {
        require(direction == -1 || direction == 1)
        val order = normalized(values)
        return reorder(order, provider, order.indexOf(provider) + direction)
    }
    fun reorder(values: List<String>, provider: String, destination: Int): List<String> {
        val order = normalized(values)
        val index = order.indexOf(provider)
        if (index < 0 || destination !in order.indices || destination == index) return order
        return order.toMutableList().apply {
            removeAt(index)
            add(destination, provider)
        }
    }
    fun label(provider: String) = when(provider) {
        "OMDb" -> "OMDB"
        "Kinopoisk" -> "Kinopoisk"
        else -> provider
    }
}
