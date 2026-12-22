package ceo.villa.matty.data.emoji

/**
 * A skin tone for emoji of people and hands, as Mattermost names them: an emoji's own name with
 * the tone behind it ("wave_medium_light_skin_tone").
 */
enum class SkinTone(val key: String, val label: String) {
    Plain("", "Default tone"),
    Light("light", "Light"),
    MediumLight("medium_light", "Medium light"),
    Medium("medium", "Medium"),
    MediumDark("medium_dark", "Medium dark"),
    Dark("dark", "Dark");

    /** [name] in this tone, or as it is when it comes in none (a heart, a server's own emoji). */
    fun of(name: String, known: (String) -> Boolean = EmojiStore::isKnown): String =
        if (key.isEmpty()) name else "${name}_${key}_skin_tone".takeIf(known) ?: name

    companion object {
        fun saved(key: String?): SkinTone = entries.firstOrNull { it.key == key } ?: Plain
    }
}
