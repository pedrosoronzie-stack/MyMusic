package com.example.mymusic
import java.text.Normalizer
import kotlin.math.abs

object LyricsMatch {
    private val noise = Regex(
        """[(\[【][^)\]】]*\b(official|lyrics?|audio|video|visuali[sz]er|ncs release|feat\.?|ft\.?)\b[^)\]】]*[)\]】]""",
        RegexOption.IGNORE_CASE
    )
    private val trailingFeat = Regex("""\s(feat\.?|ft\.?|featuring)\s.*$""", RegexOption.IGNORE_CASE)
    private val channelSuffix = Regex("""(\s*-\s*topic|\s*vevo|\s+official)\s*$""", RegexOption.IGNORE_CASE)
    private val artistSplit = Regex("""\s*(,|&|;|\s(x|and|feat\.?|ft\.?|featuring|vs\.?)\s)\s*""", RegexOption.IGNORE_CASE)

    // Removes Latin accents only, so Japanese voiced marks survive.
    private fun normalize(s: String): String {
        val decomposed = Normalizer.normalize(s, Normalizer.Form.NFD)
            .replace(Regex("[\\u0300-\\u036f]"), "")
        return Normalizer.normalize(decomposed, Normalizer.Form.NFC)
            .lowercase()
            .filter { it.isLetterOrDigit() }
    }

    private fun title(s: String) = normalize(s.replace(noise, "").replace(trailingFeat, ""))

    private fun artists(s: String): Set<String> {
        val clean = s.replace(channelSuffix, "")
        return (clean.split(artistSplit) + clean)
            .map(::normalize)
            .filter { it.isNotEmpty() }
            .toSet()
    }

    /**
     * True only if BOTH title and artist match.
     * Also reads "Artist - Title" video titles, as used by label channels.
     * Durations are in seconds; pass null if unknown.
     */
    fun matches(
        wantedTitle: String,
        wantedArtist: String,
        foundTitle: String,
        foundArtist: String,
        wantedDuration: Double? = null,
        foundDuration: Double? = null
    ): Boolean {
        if (wantedDuration != null && foundDuration != null &&
            abs(wantedDuration - foundDuration) > 10
        ) return false

        val candidates = mutableListOf(wantedTitle to wantedArtist)
        val parts = wantedTitle.split(Regex("""\s[-–—]\s"""), limit = 2)
        if (parts.size == 2) candidates.add(parts[1] to parts[0])

        val gotTitle = title(foundTitle)
        val gotArtists = artists(foundArtist)

        return candidates.any { (t, a) ->
            gotTitle.isNotEmpty() && title(t) == gotTitle &&
                    artists(a).any { it in gotArtists }
        }
    }
}