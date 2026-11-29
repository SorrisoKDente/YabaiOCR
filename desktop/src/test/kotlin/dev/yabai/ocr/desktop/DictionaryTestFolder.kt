package dev.yabai.ocr.desktop

import dev.yabai.ocr.core.dict.DictFiles
import java.io.File
import java.nio.file.Files

/** A temporary folder for a dictionary test; the caller deletes it when it is done. */
internal fun dictionaryTestFolder(): File = Files.createTempDirectory("yabai-dict").toFile()

/**
 * A dictionary as these screens see it: a folder with the `meta.json` every one of them reads
 * ([dev.yabai.ocr.core.dict.CompactDictionary.readMeta]), so a test can say «this copy was written
 * by format 3» without compiling a real dictionary first.
 */
internal fun dictionaryFolder(parent: File, name: String, compiledWith: Int, title: String): File {
    val entry = File(parent, name)
    entry.mkdirs()
    File(entry, DictFiles.META).writeText(
        """{"title":"$title","revision":"r1","termCount":3,"compiledWith":$compiledWith}""",
        Charsets.UTF_8,
    )
    return entry
}
