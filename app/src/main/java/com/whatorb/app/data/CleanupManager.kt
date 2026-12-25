package com.whatorb.app.data

import android.content.Context
import com.whatorb.app.dict.BuiltInDictionary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

data class CleanupReport(
    val removedHistoryCount: Int,
    val freedBytes: Long,
    val timestamp: Long
)

data class StorageStats(
    val builtInDbBytes: Long,
    val mdxBytes: Long,
    val cacheAndTempBytes: Long,
    val totalHistoryCount: Int,
    val starredCount: Int
)

/**
 * Lightweight scheduled & manual cleaner for expired lookup history and temporary cache files.
 * Starred/favorited words are always preserved.
 */
object CleanupManager {

    private const val DAY_MS = 24L * 60L * 60L * 1000L
    private const val AUTO_CHECK_INTERVAL_MS = 12L * 60L * 60L * 1000L

    /**
     * Pure filtering function (unit-tested): removes unstarred items older than [retentionDays].
     * When [retentionDays] <= 0, no items are expired.
     */
    internal fun pruneExpiredItems(
        items: List<WordHistoryItem>,
        retentionDays: Int,
        nowMs: Long
    ): Pair<List<WordHistoryItem>, Int> {
        if (retentionDays <= 0) return items to 0
        val cutoff = nowMs - retentionDays.toLong() * DAY_MS
        val kept = items.filter { it.starred || it.timestamp >= cutoff }
        return kept to (items.size - kept.size)
    }

    /**
     * Runs automatic maintenance in the background if at least 12h have elapsed since last run.
     */
    suspend fun runAutoCleanupIfDue(context: Context, repo: SettingsRepository): CleanupReport? {
        val cfg = repo.loadConfig()
        val now = System.currentTimeMillis()
        if (now - cfg.lastCleanupTimestamp < AUTO_CHECK_INTERVAL_MS) {
            return null
        }
        return runCleanup(context, repo, now)
    }

    /**
     * Runs immediate cleanup of expired non-starred history + temporary/cache junk files.
     */
    suspend fun runCleanup(
        context: Context,
        repo: SettingsRepository,
        nowMs: Long = System.currentTimeMillis()
    ): CleanupReport = withContext(Dispatchers.IO) {
        val cfg = repo.loadConfig()

        // 1. Prune expired non-starred history entries
        val history = repo.loadHistory()
        val (kept, removedCount) = pruneExpiredItems(history, cfg.historyRetentionDays, nowMs)
        if (removedCount > 0) {
            repo.saveHistory(kept)
        }

        // 2. Clean app cacheDir and stray .tmp / legacy DB files
        var freedBytes = 0L
        freedBytes += deleteChildrenSafely(context.cacheDir)
        context.externalCacheDir?.let { freedBytes += deleteChildrenSafely(it) }

        context.filesDir.listFiles()?.forEach { file ->
            val name = file.name
            if (name.endsWith(".tmp") || name in BuiltInDictionary.LEGACY_DB_FILES) {
                val len = file.length()
                if (file.delete()) freedBytes += len
            }
        }
        File(context.filesDir, "mdx").listFiles()?.forEach { file ->
            if (file.name.endsWith(".tmp")) {
                val len = file.length()
                if (file.delete()) freedBytes += len
            }
        }

        repo.saveLastCleanupTimestamp(nowMs)
        CleanupReport(removedHistoryCount = removedCount, freedBytes = freedBytes, timestamp = nowMs)
    }

    suspend fun getStorageStats(context: Context, repo: SettingsRepository): StorageStats =
        withContext(Dispatchers.IO) {
            val cfg = repo.loadConfig()
            val dbFile = File(context.filesDir, BuiltInDictionary.DB_FILE_NAME)
            val dbBytes = if (dbFile.exists()) dbFile.length() else 0L

            val mdxBytes = if (cfg.mdxFilePath.isNotBlank()) {
                val f = File(cfg.mdxFilePath)
                if (f.exists()) f.length() else 0L
            } else {
                0L
            }

            var cacheBytes = dirSize(context.cacheDir)
            context.externalCacheDir?.let { cacheBytes += dirSize(it) }
            context.filesDir.listFiles()?.forEach { f ->
                if (f.name.endsWith(".tmp") || f.name in BuiltInDictionary.LEGACY_DB_FILES) {
                    cacheBytes += f.length()
                }
            }

            val history = repo.loadHistory()
            StorageStats(
                builtInDbBytes = dbBytes,
                mdxBytes = mdxBytes,
                cacheAndTempBytes = cacheBytes,
                totalHistoryCount = history.size,
                starredCount = history.count { it.starred }
            )
        }

    fun formatBytes(bytes: Long): String = when {
        bytes < 1024L -> "${bytes} B"
        bytes < 1024L * 1024L -> String.format("%.1f KB", bytes / 1024.0)
        else -> String.format("%.2f MB", bytes / (1024.0 * 1024.0))
    }

    private fun deleteChildrenSafely(dir: File?): Long {
        if (dir == null || !dir.exists() || !dir.isDirectory) return 0L
        var freed = 0L
        dir.listFiles()?.forEach { child ->
            freed += if (child.isDirectory) {
                val sub = deleteChildrenSafely(child)
                child.delete()
                sub
            } else {
                val len = child.length()
                if (child.delete()) len else 0L
            }
        }
        return freed
    }

    private fun dirSize(dir: File?): Long {
        if (dir == null || !dir.exists()) return 0L
        if (dir.isFile) return dir.length()
        var total = 0L
        dir.listFiles()?.forEach { child ->
            total += if (child.isDirectory) dirSize(child) else child.length()
        }
        return total
    }
}
