package dev.yabai.ocr.desktop

import dev.yabai.ocr.core.dict.DictionaryCompiler
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Which installed dictionaries the desktop calls stale (ROADMAP R46e).
 *
 * R46e's redirect target is a field inside the compiled term blob, and only a copy written by
 * format 4 has it. A copy from an older format answers 兩膝 with the entry that merely points at
 * 両膝, so the manager has to name it and offer the reinstall — without this the desktop showed the
 * bare link and looked like the fix had done nothing.
 */
class DictionaryStaleTest {

    @Test
    fun `a copy written before the redirect format is named`() {
        val dir = dictionaryTestFolder()
        try {
            dictionaryFolder(dir, "ggjz-pt.yabai", DictionaryCompiler.FORMAT_VERSION - 1, "Jitendex PT-BR")
            dictionaryFolder(dir, "jitendex.yabai", DictionaryCompiler.FORMAT_VERSION, "Jitendex")

            assertEquals(
                "the old-format copy was not named, so nothing offers to reinstall it",
                listOf("Jitendex PT-BR"),
                DesktopDictLoader.staleTitles(dir),
            )
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `a copy written by the current format is not stale`() {
        val dir = dictionaryTestFolder()
        try {
            dictionaryFolder(dir, "jitendex.yabai", DictionaryCompiler.FORMAT_VERSION, "Jitendex")

            assertEquals(emptyList<String>(), DesktopDictLoader.staleTitles(dir))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `a disabled dictionary is left out when the caller names it`() {
        val dir = dictionaryTestFolder()
        try {
            dictionaryFolder(dir, "kanjidic-en.yabai", DictionaryCompiler.FORMAT_VERSION - 1, "KANJIDIC")

            assertEquals(
                emptyList<String>(),
                DesktopDictLoader.staleTitles(dir, skip = setOf("kanjidic-en.yabai")),
            )
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `a folder with no dictionaries has nothing to warn about`() {
        val dir = dictionaryTestFolder()
        try {
            File(dir, "notes.txt").writeText("not a dictionary", Charsets.UTF_8)

            assertEquals(emptyList<String>(), DesktopDictLoader.staleTitles(dir))
        } finally {
            dir.deleteRecursively()
        }
    }

    /**
     * A `.yabai` that is a single file is no format any reader here opens — `CompactDictionary.open`
     * requires `meta.json` inside the entry — so it answers no lookup and there is nothing to warn
     * about. The warning must not name a dictionary that cannot be read at all.
     */
    @Test
    fun `a single-file yabai has no meta to read and is not named`() {
        val dir = dictionaryTestFolder()
        try {
            File(dir, "standalone.yabai").writeText("not a compiled folder", Charsets.UTF_8)

            assertEquals(emptyList<String>(), DesktopDictLoader.staleTitles(dir))
        } finally {
            dir.deleteRecursively()
        }
    }
}
