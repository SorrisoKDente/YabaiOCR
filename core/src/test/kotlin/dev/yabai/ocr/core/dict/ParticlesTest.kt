package dev.yabai.ocr.core.dict

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R80: the particles are not listed as words when the reader asks them away.
 */
class ParticlesTest {

    private fun match(surface: String, term: String = surface, reading: String = term) =
        TokenMatch(
            surface = surface,
            start = 0,
            end = surface.length,
            entry = DictionaryEntry(
                term = term,
                reading = reading,
                tags = "",
                rulesFlags = 0,
                score = 0,
                definition = "definição de $term",
            ),
            dictionaryTitle = "Jitendex",
            reasons = emptyList(),
        )

    @Test
    fun `the kana glue of a sentence is not listed as a word`() {
        val matches = listOf(
            match("彼"),
            match("は"),
            match("毎日"),
            match("りんご"),
            match("を"),
            match("食べる"),
            match("に"),
        )

        assertEquals(
            listOf("彼", "毎日", "りんご", "食べる"),
            Particles.without(matches).map { it.surface },
        )
    }

    @Test
    fun `a word that is read like a particle stays in the list`() {
        val noun = match("に", term = "荷", reading = "に")
        val adjective = match("からい", term = "辛い", reading = "からい")

        assertFalse("荷 read に is a word, not the particle", Particles.isParticle(noun))
        assertEquals(
            listOf("に", "からい"),
            Particles.without(listOf(noun, adjective)).map { it.surface },
        )
    }

    @Test
    fun `the compound particles go too and an unrelated word does not`() {
        assertTrue(Particles.isParticle(match("から")))
        assertTrue(Particles.isParticle(match("まで")))
        assertTrue(Particles.isParticle(match("だけ")))
        assertFalse("でも is a conjunction with a meaning of its own", Particles.isParticle(match("でも")))
        assertFalse(Particles.isParticle(match("そして")))
    }
}
