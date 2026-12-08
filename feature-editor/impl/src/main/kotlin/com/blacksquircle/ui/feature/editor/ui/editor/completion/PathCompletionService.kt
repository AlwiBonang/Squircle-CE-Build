/*
 * Copyright Squircle CE contributors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.blacksquircle.ui.feature.editor.ui.editor.completion

import com.blacksquircle.ui.feature.editor.api.interactor.EditorInteractor
import com.blacksquircle.ui.feature.explorer.api.factory.FilesystemFactory
import com.blacksquircle.ui.filesystem.base.Filesystem
import com.blacksquircle.ui.filesystem.base.model.FileModel
import com.blacksquircle.ui.filesystem.base.model.Permission
import com.blacksquircle.ui.filesystem.local.LocalFilesystem
import com.blacksquircle.ui.filesystem.saf.SAFFilesystem
import kotlinx.coroutines.runBlocking
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** The file that is open in the editor. */
internal class DocumentLocation(
    val fileUri: String,
    val filesystemUuid: String,
    val gitRepository: String? = null,
)

/**
 * Keeps directory listings so that typing in a path doesn't hit the filesystem on every key press.
 *
 * An entry is reused while it is younger than its time to live and, when the filesystem can tell (local
 * directories can: their modification time changes whenever an entry is added, removed or renamed), while the
 * directory is unchanged. Everything is dropped when the file explorer reports changes ([sync]).
 */
internal class DirectoryCache(
    private val maxDirectories: Int = 64,
    private val clock: () -> Long = System::currentTimeMillis,
) {

    private class Entry(val entries: List<PathEntry>?, val stamp: Long?, val loadedAt: Long)

    private val map = object : LinkedHashMap<String, Entry>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>?): Boolean {
            return size > maxDirectories
        }
    }
    private val locks = ConcurrentHashMap<String, Any>()

    @Volatile
    private var revision = Long.MIN_VALUE

    /** Drops everything when [newRevision] differs from the revision the cache was filled at. */
    fun sync(newRevision: Long) {
        if (revision == newRevision) return
        synchronized(map) {
            map.clear()
            revision = newRevision
        }
    }

    fun clear() {
        synchronized(map) { map.clear() }
    }

    /**
     * @param ttl how long a listing stays valid
     * @param stamp cheap fingerprint of the directory (`null` when the filesystem has none)
     * @param load the real listing (blocking)
     */
    fun get(key: String, ttl: Long, stamp: () -> Long?, load: () -> List<PathEntry>?): List<PathEntry>? {
        val current = stamp()
        cached(key, ttl, current)?.let { return it.entries }

        val lock = locks.getOrPut(key) { Any() }
        synchronized(lock) {
            cached(key, ttl, current)?.let { return it.entries }
            val entries = load()
            val entry = Entry(entries, current, clock())
            synchronized(map) { map[key] = entry }
            return entries
        }
    }

    private fun cached(key: String, ttl: Long, current: Long?): Entry? {
        val entry = synchronized(map) { map[key] } ?: return null
        val limit = if (entry.entries == null) minOf(ttl, MISSING_TTL) else ttl
        val fresh = clock() - entry.loadedAt < limit
        val unchanged = current == null || entry.stamp == null || current == entry.stamp
        return entry.takeIf { fresh && unchanged }
    }

    private companion object {
        /** Missing directories are re-checked soon: the user may be about to create them. */
        const val MISSING_TTL = 2_000L
    }
}

/**
 * Path completion for the editor.
 *
 * Works on the filesystem of the edited file (local storage, root, SFTP...), through the same [Filesystem] API the
 * file explorer uses. Everything here may block, so it is only ever called from Sora's completion thread, never from
 * the UI thread.
 */
internal class PathCompletionService(
    private val filesystemFactory: FilesystemFactory,
    private val editorInteractor: EditorInteractor,
) {

    private val cache = DirectoryCache()
    private val filesystems = ConcurrentHashMap<String, Filesystem>()

    @Volatile
    private var seenRevision = Long.MIN_VALUE

    /**
     * @return suggestions when the cursor is inside a path (an empty result still means "this is a path, show
     * nothing"), or `null` when it isn't and other completion should take over.
     */
    fun suggest(
        location: DocumentLocation,
        scope: String,
        line: String,
        column: Int,
        manual: Boolean,
    ): SuggestResult? {
        val context = PathContextDetector.detect(scope, line, column) ?: return null
        val target = resolve(location) ?: return SuggestResult.NONE

        val revision = editorInteractor.filesRevision.value
        if (revision != seenRevision) {
            // Filesystem instances may hold stale server settings, too.
            filesystems.clear()
            seenRevision = revision
        }
        cache.sync(revision)

        val filesystem = filesystem(location.filesystemUuid) ?: return SuggestResult.NONE
        val lister = FilesystemLister(filesystem, target, cache)
        return PathCompletionEngine(lister).suggest(context, target.location, manual)
    }

    /**
     * The edited file and its project folder, for completion that reads other files (PHP includes, stylesheets).
     * `null` unless the file is on the local filesystem.
     */
    fun project(location: DocumentLocation): ProjectRoot? {
        if (location.filesystemUuid != LocalFilesystem.LOCAL_UUID) return null
        val target = resolve(location) ?: return null
        val filePath = PathMath.normalize(location.fileUri.substringAfterLast("://")) ?: return null
        return ProjectRoot(filePath, target.location.root)
    }

    private fun filesystem(uuid: String): Filesystem? {
        filesystems[uuid]?.let { return it }
        return try {
            runBlocking { filesystemFactory.create(uuid) }.also { filesystems[uuid] = it }
        } catch (e: Exception) {
            null
        }
    }

    private class Target(
        val uuid: String,
        val scheme: String,
        val location: PathLocation,
    )

    private fun resolve(location: DocumentLocation): Target? {
        val uuid = location.filesystemUuid
        if (uuid == SAFFilesystem.SAF_UUID) return null // document trees have no real paths

        val fileUri = location.fileUri
        val rawPath = fileUri.substringAfterLast("://")
        if (!fileUri.contains("://") || !rawPath.startsWith("/")) return null
        val scheme = fileUri.removeSuffix(rawPath)
        val filePath = PathMath.normalize(rawPath) ?: return null
        val fileDir = PathMath.parent(filePath)

        val workspace = editorInteractor.workspaceRoot.value
            ?.takeIf { it.filesystemUuid == uuid }
            ?.let { PathMath.normalize(it.path) }
            ?.takeIf { PathMath.isWithin(fileDir, it) }
        val repository = location.gitRepository
            ?.takeIf { uuid == LocalFilesystem.LOCAL_UUID }
            ?.let { PathMath.normalize(it) }
            ?.takeIf { PathMath.isWithin(fileDir, it) }

        // Not in the open workspace and not in a repository: stay in the folder of the file.
        val root = workspace ?: repository ?: fileDir
        return Target(uuid, scheme, PathLocation(fileDir, root))
    }

    private class FilesystemLister(
        private val filesystem: Filesystem,
        private val target: Target,
        private val cache: DirectoryCache,
    ) : DirectoryLister {

        private val local = target.uuid == LocalFilesystem.LOCAL_UUID
        private val canonicalRoot: String? by lazy {
            if (local) runCatching { File(target.location.root).canonicalPath }.getOrNull() else null
        }

        override fun list(dir: String): List<PathEntry>? {
            val key = target.uuid + ":" + dir
            return cache.get(
                key = key,
                ttl = if (local) LOCAL_TTL else REMOTE_TTL,
                stamp = { if (local) File(dir).lastModified().takeIf { it > 0L } else null },
                load = { load(dir) },
            )
        }

        private fun load(dir: String): List<PathEntry>? {
            if (local && !isInsideRoot(dir)) return null
            val parent = FileModel(
                fileUri = target.scheme + dir,
                filesystemUuid = target.uuid,
                isDirectory = true,
            )
            return try {
                filesystem.listFiles(parent)
                    .asSequence()
                    .filter(::isReadable)
                    .take(MAX_LISTED)
                    .map { PathEntry(it.name, it.isDirectory) }
                    .toList()
            } catch (e: Exception) {
                null
            }
        }

        /** A symbolic link must not lead out of the workspace. */
        private fun isInsideRoot(dir: String): Boolean {
            val root = canonicalRoot ?: return false
            val canonical = runCatching { File(dir).canonicalPath }.getOrNull() ?: return false
            return PathMath.isWithin(canonical, root)
        }

        /** Filesystems that don't report permissions leave them empty; those entries are taken as readable. */
        private fun isReadable(file: FileModel): Boolean {
            return file.permission == Permission.EMPTY || file.permission and Permission.OWNER_READ != 0
        }
    }

    private companion object {
        const val LOCAL_TTL = 10_000L
        const val REMOTE_TTL = 20_000L
        const val MAX_LISTED = 20_000
    }
}
