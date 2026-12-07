package dev.yabai.ocr.core.dict

/**
 * The particles that hold a Japanese sentence together, and the rule that keeps them out of a word
 * list when the reader does not want them translated (R80).
 *
 * A particle is grammar, not vocabulary: を, へ, に have entries of their own, and listed between
 * 食べる and 寿司 they explain a case instead of a word.
 *
 * What decides is the **headword**, never the surface: an entry whose term is `に` is the particle,
 * while 荷 (read に), 歯 (read は) and 辛い (read からい) are words and stay. A dictionary that
 * spells one of these as a kanji headword simply keeps it — a word wrongly hidden is worse than a
 * particle wrongly shown.
 */
object Particles {

    /**
     * The kana spellings a Japanese particle has as a headword: the case, binding, adverbial and
     * sentence-final ones, plus the compounds that are not a word of their own.
     *
     * Deliberately not the conjunctions that only look like particles (でも, そして): those carry a
     * meaning of their own, and whoever looks one up wants it.
     */
    private val SPELLINGS: Set<String> = setOf(
        "は", "が", "を", "に", "へ", "と", "で", "の", "も", "や",
        "か", "ね", "よ", "ぞ", "ぜ", "わ", "さ", "な", "ば", "なら",
        "から", "まで", "より", "など", "だけ", "しか", "って", "のに", "ので", "けど",
        "けれど", "けれども", "ながら", "たり", "だり", "では", "には",
    )

    /** True when [match] is the dictionary's own entry for a particle, not for a word. */
    fun isParticle(match: TokenMatch): Boolean = match.entry.term in SPELLINGS

    /** [matches] without the particles, in the order the sentence reads. */
    fun without(matches: List<TokenMatch>): List<TokenMatch> = matches.filterNot(::isParticle)
}
