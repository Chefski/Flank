package com.chefski.flank.data.facts

import com.chefski.flank.data.api.pageUrl
import com.chefski.flank.data.model.V3ArticleContent
import com.chefski.flank.data.model.V3ContentLink
import com.chefski.flank.data.nilIfBlank

sealed interface NativeArticleSectionKind {
    data object Paragraph : NativeArticleSectionKind
    data object Heading : NativeArticleSectionKind
    data object Quote : NativeArticleSectionKind

    data class ListItem(
        /** The bullet or number, or null when this continues the item above. */
        val marker: String?,
        /** 1 for a top-level list. */
        val depth: Int,
    ) : NativeArticleSectionKind
}

/** Text with links in it. */
data class ArticleText(
    val text: String,
    val links: List<Link> = emptyList(),
) {
    /** The part of the text from [start] up to [end] leads to [url]. */
    data class Link(val start: Int, val end: Int, val url: String)
}

/** One run of an article that is shown as its own section. */
data class NativeArticleSection(
    val id: Int,
    val kind: NativeArticleSectionKind,
    val text: ArticleText,
) {
    companion object {
        /** The article in sections; its plain text when the HTML holds none. */
        fun of(content: V3ArticleContent): List<NativeArticleSection> {
            val sections = NativeArticleBlock.blocks(content.html).mapIndexedNotNull { index, block ->
                ArticleHtml.read(block.html)?.let { NativeArticleSection(index, block.kind, it) }
            }
            if (sections.isNotEmpty()) return sections

            val fallback = content.text.lines().filter { it.isNotEmpty() }.joinToString(" ").nilIfBlank()
                ?: return emptyList()
            val text = ArticleText(fallback, content.links.mapNotNull { link(fallback, it) }.sortedBy { it.start })
            return listOf(NativeArticleSection(0, NativeArticleSectionKind.Paragraph, text))
        }

        private fun link(text: String, link: V3ContentLink): ArticleText.Link? {
            val label = link.text.nilIfBlank() ?: return null
            val url = pageUrl(link.url) ?: return null
            val start = text.indexOf(label).takeIf { it >= 0 } ?: return null
            return ArticleText.Link(start, start + label.length, url)
        }
    }
}

/** One run of article HTML that belongs to a section of its own. */
data class NativeArticleBlock(
    val kind: NativeArticleSectionKind,
    val html: String,
) {
    private class OpenList(val isOrdered: Boolean, var nextNumber: Int)

    private class OpenTag(
        val name: String,
        val isHidden: Boolean,
        /** A list item's bullet or number, until its first text takes it. */
        var marker: String?,
    ) {
        val isList: Boolean get() = name == "ul" || name == "ol"
    }

    companion object {
        const val BULLET = "•"

        private val blockTag =
            Regex("""<(/?)(p|h[1-6]|blockquote|div|ul|ol|li)\b([^>]*)>""", RegexOption.IGNORE_CASE)
        private val invisible = Regex("<[^>]*>|&nbsp;|&#160;")
        private val listStart = Regex("""\bstart\s*=\s*["']?(-?[0-9]+)""", RegexOption.IGNORE_CASE)

        /**
         * Splits an article into blocks, in order.
         *
         * Text belongs to the innermost block tag around it and is cut wherever a block tag
         * starts or ends, so nested tags (a paragraph in a quote, a list in a list item) never
         * repeat it. Text outside every block tag is a paragraph, and hidden blocks are skipped.
         */
        fun blocks(html: String): List<NativeArticleBlock> {
            val blocks = mutableListOf<NativeArticleBlock>()
            val openTags = mutableListOf<OpenTag>()
            val lists = mutableListOf<OpenList>()
            var position = 0

            fun closeThrough(index: Int) {
                while (openTags.size > index) {
                    if (openTags.removeAt(openTags.lastIndex).isList) lists.removeAt(lists.lastIndex)
                }
            }

            fun addText(end: Int) {
                if (end <= position || openTags.lastOrNull()?.isHidden == true) return
                val text = html.substring(position, end)
                if (text.replace(invisible, "").isBlank()) return
                val heading = openTags.lastOrNull { it.name.startsWith("h") }?.name
                blocks += when {
                    lists.isNotEmpty() -> {
                        val item = openTags.lastOrNull { it.name == "li" }
                        val kind = NativeArticleSectionKind.ListItem(item?.marker, lists.size)
                        item?.marker = null
                        NativeArticleBlock(kind, "<p>$text</p>")
                    }
                    heading != null ->
                        NativeArticleBlock(NativeArticleSectionKind.Heading, "<$heading>$text</$heading>")
                    openTags.any { it.name == "blockquote" } -> NativeArticleBlock(NativeArticleSectionKind.Quote, "<p>$text</p>")
                    else -> NativeArticleBlock(NativeArticleSectionKind.Paragraph, "<p>$text</p>")
                }
            }

            for (match in blockTag.findAll(html)) {
                addText(match.range.first)
                position = match.range.last + 1

                val (slash, name, attributes) = match.destructured
                val tag = name.lowercase()
                if (slash.isNotEmpty()) {
                    val index = openTags.indexOfLast { it.name == tag }
                    if (index >= 0) closeThrough(index)
                    continue
                }

                var marker: String? = null
                when (tag) {
                    "ul", "ol" -> {
                        // An absurd start falls back to 1, like in browsers.
                        val start = listStart.find(attributes)?.groupValues?.get(1)?.toIntOrNull() ?: 1
                        lists += OpenList(isOrdered = tag == "ol", nextNumber = start)
                    }
                    "li" -> {
                        // The end tag is optional: a new item closes the one before it.
                        val index = openTags.indexOfLast { it.name == "li" || it.isList }
                        if (index >= 0 && !openTags[index].isList) closeThrough(index)
                        lists.lastOrNull()?.let { list ->
                            marker = if (list.isOrdered) "${list.nextNumber}." else BULLET
                            list.nextNumber += 1
                        }
                    }
                }
                val isHidden = openTags.lastOrNull()?.isHidden == true || ArticleHtml.hides(attributes)
                openTags += OpenTag(tag, isHidden, marker)
            }
            addText(html.length)
            return blocks
        }
    }
}

/** Reads the text and links of one block, the way a browser would show them. */
internal object ArticleHtml {
    private val tag = Regex(
        """<!--.*?-->|<(/?)([a-zA-Z][a-zA-Z0-9]*)((?:"[^"]*"|'[^']*'|[^>"'])*)>""",
        RegexOption.DOT_MATCHES_ALL,
    )
    private val href = Regex("""\shref\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))""", RegexOption.IGNORE_CASE)
    private val entity = Regex("&(#[xX]?[0-9a-fA-F]+|[a-zA-Z]+);")
    private val hidden = Regex(
        """\sclass="([^"]*\s)?article-ref-card[\s"]|\shidden(=|$)|\sstyle="[^"]*display\s*:\s*none""",
        RegexOption.IGNORE_CASE,
    )
    private val voidTags = setOf("area", "br", "col", "embed", "hr", "img", "input", "link", "source", "track", "wbr")
    private val hiddenTags = setOf("iframe", "noscript", "script", "style", "svg", "video", "audio")

    /**
     * Whether a tag with these attributes is hidden: VLR.GG's hover cards, `hidden`, or an
     * inline `display: none`.
     */
    fun hides(attributes: String): Boolean = hidden.containsMatchIn(attributes)

    /** Null when there is nothing to read. */
    fun read(html: String): ArticleText? {
        val text = TextBuilder()
        /** Tags opened inside a hidden one, that one included. */
        val hiddenTags = ArrayDeque<String>()
        var position = 0
        for (match in tag.findAll(html)) {
            if (hiddenTags.isEmpty()) text.append(decoded(html.substring(position, match.range.first)))
            position = match.range.last + 1
            val (slash, rawName, attributes) = match.destructured
            val name = rawName.lowercase()
            val isEnd = slash.isNotEmpty()
            when {
                name.isEmpty() -> Unit
                name == "br" -> if (hiddenTags.isEmpty()) text.append(" ")
                name in voidTags || attributes.endsWith("/") -> Unit
                hiddenTags.isNotEmpty() ->
                    if (!isEnd) {
                        hiddenTags.addLast(name)
                    } else if (name in hiddenTags) {
                        do {
                            val closed = hiddenTags.removeLast()
                        } while (closed != name)
                    }
                !isEnd && (name in this.hiddenTags || hides(attributes)) -> hiddenTags.addLast(name)
                name == "a" -> text.link(if (isEnd) null else url(attributes))
            }
        }
        if (hiddenTags.isEmpty()) text.append(decoded(html.substring(position)))
        return text.build()
    }

    private fun url(attributes: String): String? =
        href.find(attributes)?.groupValues?.drop(1)?.firstOrNull { it.isNotEmpty() }?.let { pageUrl(decoded(it)) }

    private fun decoded(text: String): String = text.replace(entity) { match ->
        val name = match.groupValues[1]
        val code = when {
            name.startsWith("#x", ignoreCase = true) -> name.drop(2).toIntOrNull(16)
            name.startsWith("#") -> name.drop(1).toIntOrNull()
            else -> namedEntities[name]?.code
        }
        if (code != null && Character.isValidCodePoint(code) && code != 0) {
            String(Character.toChars(code))
        } else {
            match.value
        }
    }

    // The API escapes only the first few and sends everything else as it is.
    private val namedEntities = mapOf(
        "amp" to '&', "lt" to '<', "gt" to '>', "quot" to '"', "apos" to '\'', "nbsp" to ' ',
        "ndash" to '–', "mdash" to '—', "lsquo" to '‘', "rsquo" to '’', "ldquo" to '“', "rdquo" to '”',
        "hellip" to '…', "bull" to '•', "middot" to '·', "euro" to '€', "pound" to '£', "copy" to '©',
        "reg" to '®', "trade" to '™', "times" to '×', "laquo" to '«', "raquo" to '»',
    )

    /** Joins text with single spaces and none before punctuation, and keeps links where they were. */
    private class TextBuilder {
        private val text = StringBuilder()
        private val links = mutableListOf<ArticleText.Link>()
        private var hasSpace = false
        private var url: String? = null
        private var linkStart = -1

        fun append(part: String) {
            for (character in part) {
                if (character.isWhitespace()) {
                    hasSpace = true
                    continue
                }
                if (hasSpace && text.isNotEmpty() && character !in ",.;:!?") text.append(' ')
                hasSpace = false
                // From the first letter: VLR.GG pads the names in its links with spaces.
                if (url != null && linkStart < 0) linkStart = text.length
                text.append(character)
            }
        }

        fun link(url: String?) {
            endLink()
            this.url = url
        }

        fun build(): ArticleText? {
            endLink()
            return if (text.isEmpty()) null else ArticleText(text.toString(), links)
        }

        private fun endLink() {
            val target = url
            if (target != null && linkStart >= 0) links += ArticleText.Link(linkStart, text.length, target)
            url = null
            linkStart = -1
        }
    }
}
