package dev.openhands.mobile

/**
 * The site renders the open conversation's name in `[data-testid="conversation-name-title"]`, with
 * the full name in its `title` attribute. The header shows that name, so it has to survive whatever
 * the page puts there: newlines, runs of spaces, or a name far longer than the bar.
 */
object ConversationTitle {

    /** Longest title the header shows before it is cut with an ellipsis. */
    const val MAX_LENGTH = 40

    /** @return the title with runs of whitespace collapsed, or null when nothing is left. */
    fun sanitize(raw: String?): String? {
        if (raw == null) return null
        val out = StringBuilder(raw.length)
        var pendingSpace = false
        for (c in raw) {
            if (c.isWhitespace()) {
                pendingSpace = out.isNotEmpty()
            } else {
                if (pendingSpace) out.append(' ')
                pendingSpace = false
                out.append(c)
            }
        }
        return out.toString().takeIf { it.isNotEmpty() }
    }

    /** @return [title] cut to [MAX_LENGTH] characters, ellipsis included, without a dangling space. */
    fun truncate(title: String): String {
        if (title.length <= MAX_LENGTH) return title
        var end = MAX_LENGTH - 1
        // Never split a surrogate pair: half an emoji renders as a replacement character.
        if (Character.isHighSurrogate(title[end - 1])) end--
        return title.take(end).trimEnd() + ELLIPSIS
    }

    /** @return the full title, falling back to [fallback] when the page has none. */
    fun display(raw: String?, fallback: String): String = sanitize(raw) ?: fallback

    private const val ELLIPSIS = "\u2026"
}
