package dev.yabai.ocr.desktop

import dev.yabai.ocr.core.dict.DictionaryCompiler
import dev.yabai.ocr.core.dict.DictionaryInfo
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Which installed file the catalogue claims (ROADMAP R65).
 *
 * The file name is all the desktop has to go on, and the installer writes exactly `<id>.yabai`; a
 * handed-imported file keeps whatever name its archive had. Recognising a name by the beginning of
 * the title made `jitendex-pt.yabai` the English Jitendex, so «Reinstall» downloaded the English
 * dictionary into `jitendex.yabai` and the Portuguese copy stayed stale.
 */
class DictionaryCatalogMatchTest {

    private fun info(compiledWith: Int) =
        DictionaryInfo("Jitendex PT-BR", "r1", 4, null, null, null, null, 3, 0, compiledWith)

    @Test
    fun `the installer's own file name is the catalogue entry`() {
        assertEquals("ggjz-pt", catalogEntryForDictionaryFile("ggjz-pt.yabai")?.id)
        assertEquals("jitendex", catalogEntryForDictionaryFile("jitendex.yabai")?.id)
        assertEquals("jmdict-en", catalogEntryForDictionaryFile("jmdict-en.yabai")?.id)
        assertEquals(
            "Windows ignores case, so a renamed file is the same dictionary",
            "jitendex",
            catalogEntryForDictionaryFile("Jitendex.yabai")?.id,
        )
    }

    @Test
    fun `a hand-imported jitendex-pt is not the English Jitendex`() {
        val entry = catalogEntryForDictionaryFile("jitendex-pt.yabai")

        assertNull("jitendex-pt.yabai was taken for a catalogue entry", entry)
        assertFalse(
            "«Reinstall» was offered, and it would have downloaded the English Jitendex",
            offersReinstall(info(DictionaryCompiler.FORMAT_VERSION - 1), entry),
        )
    }

    @Test
    fun `a name that merely contains an id is not that dictionary`() {
        assertNull(catalogEntryForDictionaryFile("jitendex-old.yabai"))
        assertNull(catalogEntryForDictionaryFile("my-ggjz-pt.yabai"))
        assertNull(catalogEntryForDictionaryFile("ggjz-pt-2026.yabai"))
    }

    @Test
    fun `the installer writes back the file it recognised`() {
        val entry = catalogEntryForDictionaryFile("ggjz-pt.yabai")!!

        assertEquals(
            "the reinstall would write a second folder instead of replacing the one on screen",
            "ggjz-pt.yabai",
            "${entry.id}.yabai",
        )
        assertEquals(
            "the catalogue owns a file that is not its own, so «Remove» and «Reinstall» would act on it",
            listOf("ggjz-pt.yabai"),
            installedDictionaryFilesFor(
                entry,
                listOf(File("ggjz-pt.yabai"), File("jitendex-pt.yabai"), File("jitendex.yabai")),
            ).map { it.name },
        )
    }

    @Test
    fun `only an old copy the catalogue knows offers a reinstall`() {
        val old = info(DictionaryCompiler.FORMAT_VERSION - 1)
        val current = info(DictionaryCompiler.FORMAT_VERSION)
        val portuguese = catalogEntryForDictionaryFile("ggjz-pt.yabai")

        assertTrue("the card of the file that had the bug does not offer a reinstall", offersReinstall(old, portuguese))
        assertFalse("a copy of the current format was offered a reinstall", offersReinstall(current, portuguese))
        assertFalse("a hand-imported dictionary was offered a download it has no source for", offersReinstall(old, null))
        assertFalse("a folder with no readable meta was offered a reinstall", offersReinstall(null, portuguese))
    }
}
