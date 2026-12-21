package com.novamusic.player.data.youtube

/**
 * Expands YouTube Discover search queries across Arabic, French, and Latin spellings
 * (especially Moroccan rap artists and genres) without injecting restrictive "official" suffixes.
 */
object YouTubeQueryExpander {

    private val EXPANSION_GROUPS: List<List<String>> = listOf(
        listOf("rap marocain", "moroccan rap", "راب مغربي", "rap maroc"),
        listOf("Draganov", "دراجانوف", "draga nov"),
        listOf("ElGrandeToto", "El Grande Toto", "toto", "طوطو", "الكبير طوطو"),
        listOf("Stormy", "ستورمي"),
        listOf("Dizzy DROS", "DizzyDros", "ديزي دروس"),
        listOf("7liwa", "hliwa", "حليوة"),
        listOf("Tagne", "تاغني"),
        listOf("Inkonnu", "Inkonu", "انكونو"),
        listOf("L7or", "Lhor", "الحر"),
        listOf("Don Bigg", "DonBigg", "دون بيغ"),
        listOf("new music", "nouvelle musique", "جديد الموسيقى"),
        listOf("musique marocaine", "moroccan music", "موسيقى مغربية"),
        listOf("chaabi marocain", "moroccan chaabi", "شعبي مغربي"),
        listOf("rai marocain", "الراي المغربي", "rai")
    )

    private val MULTI_SPACE_REGEX = Regex("\\s+")

    /**
     * Returns unique multilingual query variants for [rawQuery], preserving the original
     * query first and never appending restrictive words such as "official".
     */
    fun expandVariants(rawQuery: String): List<String> {
        val clean = rawQuery.trim().replace(MULTI_SPACE_REGEX, " ")
        if (clean.isEmpty()) return emptyList()

        val lowered = clean.lowercase()
        val compact = lowered.replace(" ", "")
        val result = LinkedHashSet<String>()
        result.add(clean)

        for (group in EXPANSION_GROUPS) {
            val matched = group.any { candidate ->
                val cLower = candidate.lowercase()
                cLower == lowered || cLower.replace(" ", "") == compact
            }
            if (matched) {
                group.forEach { variant ->
                    if (result.none { it.equals(variant, ignoreCase = true) }) {
                        result.add(variant)
                    }
                }
            }
        }
        return result.toList()
    }

    /**
     * Builds a YouTube Data API v3 OR query (`a | b | c`) combining expanded multilingual
     * variants for [rawQuery] while respecting [maxVariants].
     */
    fun buildOrQuery(rawQuery: String, maxVariants: Int = 4): String {
        val variants = expandVariants(rawQuery)
        if (variants.isEmpty()) return ""
        val limit = maxVariants.coerceIn(1, variants.size)
        return variants.take(limit).joinToString(" | ")
    }
}
