package com.salimgear.momdocviewer

/**
 * v1.7.3 — what the compact "사진 속 링크 보기" button lists.
 *
 * A photographed page can carry one link or several (a printed short URL, an e-mail address, a
 * PDF link annotation). The button opens them as a list, so the rules for which links appear and
 * how each row reads are kept here, pure Kotlin, and unit tested.
 */
object DocLinkListUi {

    /** Same links as [links], but each address appears once, in the order it was found. */
    fun unique(links: List<DocLink>): List<DocLink> {
        val seen = HashSet<String>()
        val out = ArrayList<DocLink>(links.size)
        for (link in links) {
            val url = link.url.trim()
            if (url.isEmpty()) continue
            if (seen.add(keyOf(url))) out.add(DocLink(url = url, label = link.label.trim()))
        }
        return out
    }

    /** First line of a row: the printed wording when there is one, otherwise the address. */
    fun title(link: DocLink): String {
        val label = link.label.trim()
        return if (label.isEmpty()) link.url else label
    }

    /**
     * Second line of a row: the full address, or null when the title already is the address
     * (nothing extra worth a second line).
     */
    fun subtitle(link: DocLink): String? {
        val url = link.url.trim()
        if (url.isEmpty()) return null
        return if (title(link) == url) null else url
    }

    /** `https://a.com/x` and `http://A.com/x/` are the same address for the list. */
    private fun keyOf(url: String): String =
        url.lowercase()
            .removePrefix("https://")
            .removePrefix("http://")
            .trimEnd('/')
}
