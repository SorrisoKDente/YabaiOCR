package dev.yabai.ocr.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import java.io.File
import java.nio.file.ClosedWatchServiceException
import java.nio.file.FileSystems
import java.nio.file.Path
import java.nio.file.StandardWatchEventKinds.ENTRY_CREATE
import java.nio.file.StandardWatchEventKinds.ENTRY_DELETE
import java.nio.file.StandardWatchEventKinds.ENTRY_MODIFY
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withContext

/**
 * Calls [onChanged] when the dictionary folder changes, and does nothing else.
 *
 * The result window writes «Dicionário em formato antigo» when it opens; reinstalling from the
 * manager with that window still on screen left a line the user had already fixed. The operating
 * system reports the change (`ReadDirectoryChangesW` on Windows), so this costs one registered
 * folder and no re-reading of dictionaries: the caller re-reads the `meta.json` of each entry only
 * when something actually moved. The 250 ms wait is a timeout on that blocking OS call, not a scan
 * of the folder.
 *
 * A folder that does not exist yet cannot be registered, so its parent is watched instead and the
 * registration moves into [directory] as soon as it appears — otherwise a window opened before the
 * first install would never follow anything. The move happens in reverse if the folder is removed
 * while the window is open, and while the parent is the one registered only events naming the
 * folder are worth a reload.
 *
 * The callback runs on the watcher thread; a caller that draws must hand it to its own dispatcher.
 * [AutoCloseable.close] stops the thread and is safe to call twice.
 */
internal fun watchDictionaryFolder(directory: File, onChanged: () -> Unit): AutoCloseable {
    val target = directory.absoluteFile
    // Nothing to observe above a path whose parent is missing or is not a folder.
    val parent = target.parentFile?.takeIf { it.isDirectory } ?: return AutoCloseable { }

    val service = runCatching { FileSystems.getDefault().newWatchService() }.getOrNull()
        ?: return AutoCloseable { }
    fun register(path: Path): Boolean =
        runCatching {
            path.register(service, ENTRY_CREATE, ENTRY_DELETE, ENTRY_MODIFY)
            true
        }.getOrDefault(false)

    val targetPath = target.toPath()
    val parentPath = parent.toPath()
    // The dictionaries themselves, or their parent while the folder still has to be created.
    var watching: Path = if (target.isDirectory) targetPath else parentPath
    if (!register(watching)) {
        service.close()
        return AutoCloseable { }
    }

    val running = AtomicBoolean(true)
    val thread = Thread({
        while (running.get()) {
            val key = try {
                service.poll(250, TimeUnit.MILLISECONDS)
            } catch (e: InterruptedException) {
                null
            } catch (e: ClosedWatchServiceException) {
                null
            }
            if (key == null) continue
            // Drain the burst first: an install removes and writes several entries, and one reload
            // per file would read every `meta.json` in the folder for nothing.
            val events = key.pollEvents()
            key.reset()
            if (!running.get()) break

            // Change of the folder itself, or (while watching the parent) anything else: the latter
            // must not reload every time an unrelated sibling moves.
            val touched = watching == targetPath ||
                events.any { event -> (event.context() as? Path)?.fileName?.toString() == target.name }
            val wanted = if (target.isDirectory) targetPath else parentPath
            if (wanted != watching) {
                key.cancel()
                // The folder can vanish between the check and the registration; falling back to
                // the parent keeps the next creation visible instead of watching nothing.
                if (register(wanted)) watching = wanted
                else if (wanted == targetPath && register(parentPath)) watching = parentPath
            }
            if (touched) runCatching { onChanged() }
        }
    }, "yabai-dict-watch").apply {
        isDaemon = true
        start()
    }

    return AutoCloseable {
        if (running.getAndSet(false)) {
            runCatching { service.close() }
            thread.join(1_000)
        }
    }
}

/**
 * The dictionaries an old format wrote, kept current while the window is open.
 *
 * A snapshot taken when the window opened goes stale the moment the manager reinstalls the
 * dictionary behind it; this value follows the folder instead, and re-reads names and `meta.json`
 * only when [watchDictionaryFolder] reports a change.
 *
 * A folder that does not exist yet is followed through its parent ([watchDictionaryFolder]), so a
 * window opened before the first dictionary install still picks that install up.
 */
@Composable
internal fun rememberStaleDictTitles(
    settings: DesktopSettings,
    skip: Set<String> = emptySet(),
): List<String> {
    val directory = remember(settings) { settings.dictDirectory() }
    return produceState(emptyList<String>(), directory, skip) {
        suspend fun refresh() {
            value = withContext(Dispatchers.IO) { DesktopDictLoader.staleTitles(directory, skip) }
        }
        refresh()
        val changes = Channel<Unit>(Channel.CONFLATED)
        val watcher = watchDictionaryFolder(directory) { changes.trySend(Unit) }
        try {
            while (true) {
                changes.receive()
                refresh()
            }
        } finally {
            watcher.close()
            changes.close()
        }
    }.value
}
