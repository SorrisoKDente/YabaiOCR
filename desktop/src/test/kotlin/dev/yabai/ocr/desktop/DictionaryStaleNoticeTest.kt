package dev.yabai.ocr.desktop

import dev.yabai.ocr.core.dict.DictionaryCompiler
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The stale warning follows the dictionary folder (ROADMAP R65).
 *
 * It used to be a picture taken when the window opened: reinstalling from the manager with the
 * result window still on screen left «Dicionário em formato antigo» there, naming a dictionary
 * that was already current. What is proved here is only the watcher — a change in the folder
 * reaches the window, including the folder appearing after the window opened, and stops reaching
 * it once it closes. Which copies get named is `DictionaryStaleTest`'s.
 */
class DictionaryStaleNoticeTest {

    @Test
    fun `a reinstall in the folder reaches the window`() {
        val dir = dictionaryTestFolder()
        val latch = CountDownLatch(1)
        try {
            val old = dictionaryFolder(dir, "ggjz-pt.yabai", DictionaryCompiler.FORMAT_VERSION - 1, "Jitendex PT-BR")

            val watcher = watchDictionaryFolder(dir) { latch.countDown() }
            try {
                // What the installer does: drop the old copy and write the new one in its place.
                old.deleteRecursively()
                dictionaryFolder(dir, "ggjz-pt.yabai", DictionaryCompiler.FORMAT_VERSION, "Jitendex PT-BR")

                assertTrue(
                    "the folder change never reached the window, so the old line would stay",
                    latch.await(10, TimeUnit.SECONDS),
                )
            } finally {
                watcher.close()
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    /**
     * A window can be open before the folder exists (a first install, or a fresh settings file):
     * the watcher has to sit on the parent and move itself inside, or nothing would follow.
     */
    @Test
    fun `a folder created after the window opened is followed`() {
        val home = dictionaryTestFolder()
        val dir = File(home, "dicts")
        val events = LinkedBlockingQueue<Unit>()
        try {
            assertFalse("the fixture already has the folder", dir.exists())
            val watcher = watchDictionaryFolder(dir) { events.offer(Unit) }
            try {
                dir.mkdirs()
                assertNotNull(
                    "creating the dictionary folder never reached the window",
                    events.poll(10, TimeUnit.SECONDS),
                )

                // Only possible if the registration actually moved into the new folder.
                dictionaryFolder(dir, "ggjz-pt.yabai", DictionaryCompiler.FORMAT_VERSION - 1, "Jitendex PT-BR")
                assertNotNull(
                    "the watcher did not move into the folder it saw being created",
                    events.poll(10, TimeUnit.SECONDS),
                )
            } finally {
                watcher.close()
            }
        } finally {
            home.deleteRecursively()
        }
    }

    @Test
    fun `a closed watcher stops calling back`() {
        val dir = dictionaryTestFolder()
        val latch = CountDownLatch(1)
        try {
            val watcher = watchDictionaryFolder(dir) { latch.countDown() }
            watcher.close()
            // The window disposes on close and on window close: closing twice must stay a no-op.
            watcher.close()

            File(dir, "new.yabai").mkdirs()

            assertFalse("a closed watcher kept watching the folder", latch.await(1, TimeUnit.SECONDS))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `a folder whose parent is not a folder draws a watcher that does nothing`() {
        val home = dictionaryTestFolder()
        try {
            val notAFolder = File(home, "home.txt").apply { writeText("not a folder", Charsets.UTF_8) }
            val watcher = watchDictionaryFolder(File(notAFolder, "dicts")) {
                throw AssertionError("nothing changed, so nothing should be reported")
            }
            watcher.close()
        } finally {
            home.deleteRecursively()
        }
    }
}
