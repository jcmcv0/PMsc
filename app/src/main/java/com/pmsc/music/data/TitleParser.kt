package com.pmsc.music.data

/**
 * Limpia títulos de videos subidos por usuarios, p. ej.
 * "01. Lamb of God - Black Label (Official Audio) [HD]" -> artista "Lamb of God", título "Black Label".
 */
object TitleParser {
    private val noise = Regex(
        """\s*[(\[][^)\]]*(official|oficial|lyrics?|letra|audio|video|vídeo|\bhd\b|\bhq\b|4k|remaster|full album|álbum completo|album completo|visuali[sz]er)[^)\]]*[)\]]""",
        RegexOption.IGNORE_CASE,
    )
    private val leadingNumber = Regex("""^\s*\d{1,2}\s*[.\-)–—:]\s*""")
    private val separators = listOf(" - ", " – ", " — ", " | ")

    fun clean(raw: String): String =
        raw.replace(noise, "").replace(leadingNumber, "").replace(Regex("\\s+"), " ").trim()

    /** Devuelve (artista o null, título). */
    fun split(raw: String): Pair<String?, String> {
        val c = clean(raw)
        for (sep in separators) {
            val idx = c.indexOf(sep)
            if (idx > 0) {
                val artist = c.substring(0, idx).trim()
                val title = c.substring(idx + sep.length).replace(leadingNumber, "").trim()
                if (artist.isNotEmpty() && title.isNotEmpty()) return artist to title
            }
        }
        return null to c
    }

    /** Artista que aparece en la mayoría de los títulos (al menos la mitad), o null. */
    fun dominantArtist(artists: List<String?>): String? {
        val named = artists.filterNotNull()
        if (named.isEmpty()) return null
        val best = named.groupBy { it.lowercase() }.maxByOrNull { it.value.size } ?: return null
        return if (best.value.size * 2 >= artists.size) best.value.first() else null
    }
}
