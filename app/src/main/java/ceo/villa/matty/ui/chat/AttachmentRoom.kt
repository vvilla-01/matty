package ceo.villa.matty.ui.chat

import ceo.villa.matty.data.api.AttachmentAction
import ceo.villa.matty.data.api.AttachmentField
import ceo.villa.matty.data.api.MessageAttachment
import kotlinx.serialization.json.JsonPrimitive

/** How many characters all the cards of one message show: four times the longest message. */
internal const val MOST_CARD_TEXT = 4 * 16_383

/** How many cards, fields, buttons and menus one message is drawn with, all together. */
internal const val MOST_CARD_PIECES = 400

/** How many pictures they show, large and small: as many as a message's own text may have. */
internal const val MOST_CARD_PICTURES = 150

/** How many entries their menus have, which are only drawn once a menu is opened. */
internal const val MOST_MENU_ENTRIES = 1_000

/** The longest address a card's picture or link may have. */
private const val LONGEST_ADDRESS = 8_192

/** What stands for words that no longer fit. */
private const val LEFT_OUT = "…"

/**
 * [all] as far as they are drawn: what a message's cards are drawn with has a limit, as its own text
 * does. The titles, field names, buttons and footers come first, so that a button always says what it
 * does; then the texts, which share what one message may be drawn with ([Markdown.shareOf]): a picture
 * that stands [apart] from the words beside it takes more of it than one that stays a link. Where they
 * don't all fit, the shorter ones come first and each of the others shows its beginning. A card that no
 * longer fits is an ellipsis.
 */
internal fun drawnAttachments(all: List<MessageAttachment>, apart: (url: String) -> Boolean = { true }): List<MessageAttachment> {
    var letters = MOST_CARD_TEXT
    var pieces = MOST_CARD_PIECES
    var pictures = MOST_CARD_PICTURES
    var entries = MOST_MENU_ENTRIES
    var share = 1f
    fun fitting(s: String, longest: Int): String {
        if (s.isEmpty()) return s
        if (letters == 0) return LEFT_OUT
        return readable(s, minOf(letters, longest)).also { letters = (letters - it.length).coerceAtLeast(0) }
    }
    // Drawn as it is written.
    fun line(s: String): String = fitting(s, 1_000)
    // Drawn as Markdown, where not all texts fit: [toCome] of them, this one included, share what is left.
    // What would take more than its part is tried again shorter, so none is read much further than it is shown.
    fun words(s: String, toCome: Int): String {
        if (s.isEmpty()) return s
        val part = share / toCome
        var longest = minOf(LONGEST_MARKDOWN, letters / toCome)
        repeat(4) {
            val takes = Markdown.shareOf(readable(s, longest), apart)
            if (takes <= part) return fitting(s, longest).also { share -= takes }
            longest = (minOf(s.length, longest) * part / takes * 0.9f).toInt()
        }
        return LEFT_OUT
    }
    fun address(s: String): String = if (s.length > LONGEST_ADDRESS) "" else s
    fun picture(s: String): String = if (s.isBlank() || s.length > LONGEST_ADDRESS || pictures == 0) "" else s.also { pictures-- }
    fun <T, R> each(list: List<T>?, one: (T) -> R): List<R>? = list?.take(pieces)?.also { pieces -= it.size }?.map(one)
    fun menu(act: AttachmentAction) = act.options?.take(entries)?.also { entries -= it.size }?.map { it.copy(text = readable(it.text, 200)) }

    val cards = ArrayList<MessageAttachment>()
    for (a in all) {
        if (pieces == 0) break
        pieces--
        cards += a.copy(
            authorName = line(a.authorName), title = line(a.title), footer = line(a.footer),
            fields = each(a.fields) { f: AttachmentField -> f.copy(title = line(f.title)) },
            actions = each(a.actions) { act: AttachmentAction -> act.copy(name = line(act.name), options = menu(act)) },
            authorLink = address(a.authorLink), titleLink = address(a.titleLink),
            imageUrl = picture(a.imageUrl), thumbUrl = picture(a.thumbUrl), authorIcon = picture(a.authorIcon), footerIcon = picture(a.footerIcon),
        )
    }
    val texts = cards.flatMap { a -> listOf(a.pretext, a.text) + a.fields.orEmpty().map { it.valueText } }.toMutableList()
    val order = texts.indices.sortedBy { texts[it].length }
    // They fit while there is something left for each; the last one may take more than that.
    val fits = texts.sumOf { it.length } <= letters && order.all { i -> (share > 0f).also { if (it) share -= Markdown.shareOf(texts[i], apart) } }
    if (!fits) share = 1f
    order.forEachIndexed { n, i -> texts[i] = if (fits) fitting(texts[i], LONGEST_MARKDOWN) else words(texts[i], order.size - n) }
    val next = texts.iterator()
    val drawn = cards.mapTo(ArrayList()) { a ->
        a.copy(pretext = next.next(), text = next.next(), fields = a.fields?.map { it.copy(value = JsonPrimitive(next.next())) })
    }
    if (drawn.size < all.size) drawn += MessageAttachment(text = LEFT_OUT)
    return drawn
}
