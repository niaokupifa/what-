package com.whatorb.app.dict

import java.io.File
import java.io.InputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.util.zip.GZIPInputStream

/** The activity, floating service and text-selection popup may cold-start together. */
internal object DictionaryInstaller {
    // Size of the unpacked ecdict_ultra_v3.db, checked against the shipped asset in tests.
    private const val DB_BYTES = 77_369_344L

    @Synchronized
    fun install(target: File, openAsset: () -> InputStream) {
        if (target.length() == DB_BYTES) return

        // Cleanup only removes *.tmp. Never expose a partial database to readers.
        val staging = File(target.parentFile, "${target.name}.installing")
        try {
            openAsset().use { raw ->
                GZIPInputStream(raw, 64 * 1024).use { gzip ->
                    staging.outputStream().use { gzip.copyTo(it, 64 * 1024) }
                }
            }
            if (staging.length() != DB_BYTES) throw IOException("离线词库不完整，请检查可用空间")
            Files.move(staging.toPath(), target.toPath(), ATOMIC_MOVE)
        } finally {
            staging.delete()
        }
    }
}
