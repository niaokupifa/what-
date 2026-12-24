package com.whatorb.app.dict

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.Charset
import java.util.zip.Inflater

data class MdxMetadata(
    val title: String,
    val entryCount: Long,
    val version: Float,
    val encodingName: String
)

/**
 * Pure-Kotlin, low-memory MDict (.mdx) dictionary reader supporting v1.2 & v2.0 files
 * (including Oxford OALD, Longman, Collins, etc. in .mdx format).
 *
 * Uses binary search over key-block and record-block headers so even a 300MB Oxford .mdx
 * uses only ~1-2 MB RAM and answers lookups in a few milliseconds.
 */
class MdxDictionaryReader(private val file: File) {

    private data class KeyBlockInfo(
        val numEntries: Long,
        val firstKey: String,
        val lastKey: String,
        val compSize: Long,
        val decompSize: Long,
        val fileOffset: Long
    )

    private data class RecordBlockInfo(
        val compSize: Long,
        val decompSize: Long,
        val fileOffset: Long,
        val decompOffset: Long
    )

    val metadata: MdxMetadata

    private val version: Float
    private val numberWidth: Int
    private val encrypted: Int
    private val charset: Charset
    private val isUtf16: Boolean
    private val keyBlocks: List<KeyBlockInfo>
    private val recordBlocks: List<RecordBlockInfo>

    init {
        if (!file.exists() || !file.isFile) {
            throw IOException("MDX 文件不存在: ${file.absolutePath}")
        }

        RandomAccessFile(file, "r").use { raf ->
            // 1. Parse XML Header
            val headerLen = raf.readInt()
            if (headerLen <= 0 || headerLen > 2 * 1024 * 1024) {
                throw IOException("不是有效的 MDX 词典文件（头部长度异常）")
            }
            val headerBytes = ByteArray(headerLen)
            raf.readFully(headerBytes)
            raf.skipBytes(4) // header Adler32 checksum

            val headerXml = String(headerBytes, Charsets.UTF_16LE).trimEnd('\u0000')
            val attrs = parseHeaderAttributes(headerXml)

            version = attrs["GeneratedByEngineVersion"]?.toFloatOrNull() ?: 2.0f
            numberWidth = if (version >= 2.0f) 8 else 4
            encrypted = attrs["Encrypted"]?.toIntOrNull() ?: 0
            if ((encrypted and 1) != 0) {
                throw IOException("该 MDX 文件启用了版权记录加密（Encrypted=1），暂不支持读取")
            }

            val encName = normalizeEncoding(attrs["Encoding"])
            charset = try {
                Charset.forName(encName)
            } catch (_: Exception) {
                Charsets.UTF_8
            }
            isUtf16 = encName.equals("UTF-16LE", ignoreCase = true)

            val rawTitle = attrs["Title"]?.takeIf { it.isNotBlank() && it != "Title (No HTML code allowed)" }
                ?: file.nameWithoutExtension

            // 2. Parse Key Section Header
            val numKeyBlocks: Long
            val numEntries: Long
            val keyBlockInfoDecompSize: Long
            val keyBlockInfoCompSize: Long
            val keyBlockTotalSize: Long

            if (version >= 2.0f) {
                numKeyBlocks = raf.readLong()
                numEntries = raf.readLong()
                keyBlockInfoDecompSize = raf.readLong()
                keyBlockInfoCompSize = raf.readLong()
                keyBlockTotalSize = raf.readLong()
                raf.skipBytes(4) // Adler32 checksum
            } else {
                numKeyBlocks = raf.readInt().toLong() and 0xFFFFFFFFL
                numEntries = raf.readInt().toLong() and 0xFFFFFFFFL
                keyBlockInfoCompSize = raf.readInt().toLong() and 0xFFFFFFFFL
                keyBlockInfoDecompSize = keyBlockInfoCompSize
                keyBlockTotalSize = raf.readInt().toLong() and 0xFFFFFFFFL
            }

            // 3. Parse Key Block Info
            val keyBlockInfoRaw = ByteArray(keyBlockInfoCompSize.toInt())
            raf.readFully(keyBlockInfoRaw)
            val keyBlocksStartOffset = raf.filePointer

            val keyBlockInfoData = if (version >= 2.0f) {
                val blockBytes = keyBlockInfoRaw.copyOf()
                if ((encrypted and 2) != 0) {
                    val keySeed = ByteArray(8)
                    System.arraycopy(blockBytes, 4, keySeed, 0, 4)
                    keySeed[4] = 0x95.toByte()
                    keySeed[5] = 0x36.toByte()
                    keySeed[6] = 0x00.toByte()
                    keySeed[7] = 0x00.toByte()
                    val key = Ripemd128.digest(keySeed)
                    fastDecryptInPlace(blockBytes, 8, key)
                }
                decompressBlock(blockBytes, keyBlockInfoDecompSize.toInt())
            } else {
                keyBlockInfoRaw
            }

            keyBlocks = decodeKeyBlockInfo(
                data = keyBlockInfoData,
                numKeyBlocks = numKeyBlocks.toInt(),
                startFileOffset = keyBlocksStartOffset
            )

            // 4. Parse Record Section Header
            raf.seek(keyBlocksStartOffset + keyBlockTotalSize)
            val numRecordBlocks = readNumber(raf)
            readNumber(raf) // numEntries in record section
            readNumber(raf) // recordBlockInfoSize
            readNumber(raf) // recordBlockTotalSize

            val recList = ArrayList<RecordBlockInfo>(numRecordBlocks.toInt())
            var compOffset = raf.filePointer + numRecordBlocks * numberWidth * 2L
            var decompOffset = 0L
            for (i in 0 until numRecordBlocks.toInt()) {
                val cSize = readNumber(raf)
                val dSize = readNumber(raf)
                recList.add(RecordBlockInfo(cSize, dSize, compOffset, decompOffset))
                compOffset += cSize
                decompOffset += dSize
            }
            recordBlocks = recList

            metadata = MdxMetadata(
                title = stripHtmlToPlainText(rawTitle).ifBlank { file.nameWithoutExtension },
                entryCount = numEntries,
                version = version,
                encodingName = encName
            )
        }
    }

    /**
     * Looks up a headword (case-insensitive) and returns cleaned plain text ready for the floating bar,
     * following `@@@LINK=` redirects automatically up to 3 hops.
     */
    @Synchronized
    fun lookup(word: String, maxRedirects: Int = 3): Pair<String, String>? {
        val target = word.trim()
        if (target.isEmpty() || keyBlocks.isEmpty() || recordBlocks.isEmpty()) return null

        val match = findEntryOffset(target) ?: return null
        val rawHtml = readRecord(match.recordOffset, match.nextRecordOffset) ?: return null
        val trimmed = rawHtml.trim()

        if (trimmed.startsWith("@@@LINK=", ignoreCase = true) && maxRedirects > 0) {
            val linkedWord = trimmed.substring(8).trim()
            if (linkedWord.isNotEmpty() && !linkedWord.equals(target, ignoreCase = true)) {
                return lookup(linkedWord, maxRedirects - 1)
            }
        }

        val cleanText = stripHtmlToPlainText(trimmed)
        if (cleanText.isBlank()) return null
        return match.headword to cleanText
    }

    private data class FoundKey(
        val headword: String,
        val recordOffset: Long,
        val nextRecordOffset: Long
    )

    private fun findEntryOffset(target: String): FoundKey? {
        val targetNorm = normalizeSortKey(target)

        // Binary search key blocks using normalized sort keys
        var lo = 0
        var hi = keyBlocks.lastIndex
        var candidateIdx = 0
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val blk = keyBlocks[mid]
            val firstNorm = normalizeSortKey(blk.firstKey)
            val lastNorm = normalizeSortKey(blk.lastKey)
            when {
                targetNorm < firstNorm -> {
                    hi = mid - 1
                    candidateIdx = mid
                }
                targetNorm > lastNorm -> {
                    lo = mid + 1
                    candidateIdx = mid
                }
                else -> {
                    candidateIdx = mid
                    break
                }
            }
        }

        // Check candidate block and immediate neighbors (handles case-sensitive / punctuation sort quirks)
        val indicesToCheck = linkedSetOf(
            candidateIdx,
            (candidateIdx - 1).coerceAtLeast(0),
            (candidateIdx + 1).coerceAtMost(keyBlocks.lastIndex),
            lo.coerceIn(0, keyBlocks.lastIndex)
        )

        RandomAccessFile(file, "r").use { raf ->
            for (idx in indicesToCheck) {
                val entries = readKeyBlockEntries(raf, idx)
                for (i in entries.indices) {
                    val (offset, key) = entries[i]
                    if (key.equals(target, ignoreCase = true)) {
                        val nextOffset = if (i + 1 < entries.size) {
                            entries[i + 1].first
                        } else if (idx + 1 < keyBlocks.size) {
                            val nextBlockEntries = readKeyBlockEntries(raf, idx + 1)
                            nextBlockEntries.firstOrNull()?.first ?: -1L
                        } else {
                            -1L
                        }
                        return FoundKey(key, offset, nextOffset)
                    }
                }
            }
        }
        return null
    }

    private fun readKeyBlockEntries(raf: RandomAccessFile, blockIdx: Int): List<Pair<Long, String>> {
        val blk = keyBlocks[blockIdx]
        val comp = ByteArray(blk.compSize.toInt())
        raf.seek(blk.fileOffset)
        raf.readFully(comp)
        val decomp = decompressBlock(comp, blk.decompSize.toInt())

        val result = ArrayList<Pair<Long, String>>(blk.numEntries.toInt().coerceAtLeast(1))
        val buf = ByteBuffer.wrap(decomp).order(ByteOrder.BIG_ENDIAN)
        val termWidth = if (isUtf16) 2 else 1

        while (buf.remaining() >= numberWidth + termWidth) {
            val recordOffset = if (numberWidth == 8) buf.long else (buf.int.toLong() and 0xFFFFFFFFL)
            val strStart = buf.position()
            var strEnd = strStart
            if (isUtf16) {
                while (strEnd + 1 < decomp.size && !(decomp[strEnd] == 0.toByte() && decomp[strEnd + 1] == 0.toByte())) {
                    strEnd += 2
                }
            } else {
                while (strEnd < decomp.size && decomp[strEnd] != 0.toByte()) {
                    strEnd += 1
                }
            }
            val keyStr = String(decomp, strStart, (strEnd - strStart).coerceAtLeast(0), charset)
            buf.position((strEnd + termWidth).coerceAtMost(decomp.size))
            result.add(recordOffset to keyStr)
        }
        return result
    }

    private fun readRecord(recordOffset: Long, nextRecordOffset: Long): String? {
        // Binary search recordBlocks for recordOffset
        var lo = 0
        var hi = recordBlocks.lastIndex
        var blockIdx = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val blk = recordBlocks[mid]
            val end = blk.decompOffset + blk.decompSize
            when {
                recordOffset < blk.decompOffset -> hi = mid - 1
                recordOffset >= end -> lo = mid + 1
                else -> {
                    blockIdx = mid
                    break
                }
            }
        }
        if (blockIdx < 0) return null

        val blk = recordBlocks[blockIdx]
        val comp = ByteArray(blk.compSize.toInt())
        RandomAccessFile(file, "r").use { raf ->
            raf.seek(blk.fileOffset)
            raf.readFully(comp)
        }
        val decomp = decompressBlock(comp, blk.decompSize.toInt())
        val localStart = (recordOffset - blk.decompOffset).toInt().coerceIn(0, decomp.size)
        val localEnd = if (nextRecordOffset > recordOffset && nextRecordOffset <= blk.decompOffset + blk.decompSize) {
            (nextRecordOffset - blk.decompOffset).toInt().coerceIn(localStart, decomp.size)
        } else {
            // Find null terminator or end of block
            var p = localStart
            if (isUtf16) {
                while (p + 1 < decomp.size && !(decomp[p] == 0.toByte() && decomp[p + 1] == 0.toByte())) {
                    p += 2
                }
            } else {
                while (p < decomp.size && decomp[p] != 0.toByte()) {
                    p += 1
                }
            }
            p
        }

        return String(decomp, localStart, (localEnd - localStart).coerceAtLeast(0), charset)
            .trimEnd('\u0000')
    }

    private fun decodeKeyBlockInfo(
        data: ByteArray,
        numKeyBlocks: Int,
        startFileOffset: Long
    ): List<KeyBlockInfo> {
        val buf = ByteBuffer.wrap(data).order(ByteOrder.BIG_ENDIAN)
        val result = ArrayList<KeyBlockInfo>(numKeyBlocks)
        val charWidth = if (isUtf16) 2 else 1
        val textTerm = if (version >= 2.0f) 1 else 0
        var fileOffset = startFileOffset

        for (i in 0 until numKeyBlocks) {
            val numEntries = if (numberWidth == 8) buf.long else (buf.int.toLong() and 0xFFFFFFFFL)

            val firstLenUnits = if (version >= 2.0f) (buf.short.toInt() and 0xFFFF) else (buf.get().toInt() and 0xFF)
            val firstByteLen = (firstLenUnits + textTerm) * charWidth
            val firstBytes = ByteArray(firstByteLen)
            buf.get(firstBytes)
            val firstKey = String(firstBytes, 0, firstLenUnits * charWidth, charset).trimEnd('\u0000')

            val lastLenUnits = if (version >= 2.0f) (buf.short.toInt() and 0xFFFF) else (buf.get().toInt() and 0xFF)
            val lastByteLen = (lastLenUnits + textTerm) * charWidth
            val lastBytes = ByteArray(lastByteLen)
            buf.get(lastBytes)
            val lastKey = String(lastBytes, 0, lastLenUnits * charWidth, charset).trimEnd('\u0000')

            val compSize = if (numberWidth == 8) buf.long else (buf.int.toLong() and 0xFFFFFFFFL)
            val decompSize = if (numberWidth == 8) buf.long else (buf.int.toLong() and 0xFFFFFFFFL)

            result.add(KeyBlockInfo(numEntries, firstKey, lastKey, compSize, decompSize, fileOffset))
            fileOffset += compSize
        }
        return result
    }

    private fun readNumber(raf: RandomAccessFile): Long =
        if (numberWidth == 8) raf.readLong() else (raf.readInt().toLong() and 0xFFFFFFFFL)

    companion object {
        private fun normalizeEncoding(raw: String?): String {
            val v = raw?.trim().orEmpty()
            return when {
                v.isEmpty() || v.equals("UTF-8", true) || v.equals("UTF8", true) -> "UTF-8"
                v.equals("UTF-16", true) || v.equals("UTF-16LE", true) -> "UTF-16LE"
                v.equals("GBK", true) || v.equals("GB2312", true) || v.equals("GB18030", true) -> "GB18030"
                else -> v
            }
        }

        private fun normalizeSortKey(s: String): String =
            s.trim().lowercase().replace(Regex("[^a-z0-9\\u4e00-\\u9fff]"), "")

        private fun fastDecryptInPlace(data: ByteArray, startOffset: Int, key: ByteArray) {
            var previous = 0x36
            for (i in startOffset until data.size) {
                val orig = data[i].toInt() and 0xFF
                var t = ((orig ushr 4) or (orig shl 4)) and 0xFF
                val idx = i - startOffset
                t = t xor previous xor (idx and 0xFF) xor (key[idx % key.size].toInt() and 0xFF)
                previous = orig
                data[i] = t.toByte()
            }
        }

        private fun decompressBlock(block: ByteArray, expectedSize: Int): ByteArray {
            if (block.size < 8) return block
            val compType = block[0].toInt() and 0xFF
            val payloadOffset = 8
            val payloadLen = block.size - payloadOffset

            return when (compType) {
                0 -> block.copyOfRange(payloadOffset, block.size)
                2 -> {
                    val inflater = Inflater()
                    try {
                        inflater.setInput(block, payloadOffset, payloadLen)
                        val out = ByteArrayOutputStream(expectedSize.coerceAtLeast(256))
                        val buf = ByteArray(4096)
                        while (!inflater.finished()) {
                            val count = inflater.inflate(buf)
                            if (count == 0) {
                                if (inflater.needsInput() || inflater.needsDictionary()) break
                            } else {
                                out.write(buf, 0, count)
                            }
                        }
                        out.toByteArray()
                    } finally {
                        inflater.end()
                    }
                }
                else -> throw IOException("不支持的 MDX 压缩算法类型 ($compType)，目前支持标准 zlib/无压缩格式")
            }
        }

        internal fun parseHeaderAttributes(xml: String): Map<String, String> {
            val map = LinkedHashMap<String, String>()
            val regex = Regex("""(\w+)\s*=\s*"([^"]*)"""")
            regex.findAll(xml).forEach { m ->
                map[m.groupValues[1]] = m.groupValues[2]
            }
            return map
        }

        internal fun stripHtmlToPlainText(html: String): String {
            var s = html
                // Remove script, style, and audio/link tags completely
                .replace(Regex("(?is)<(script|style)[^>]*>.*?</\\1>"), "")
                // Preserve structural line breaks for dictionary entries
                .replace(Regex("(?i)<br\\s*/?>"), "\n")
                .replace(Regex("(?i)</(p|div|li|tr|h[1-6]|dt|dd)>"), "\n")
                .replace(Regex("(?i)<(li|dt)[^>]*>"), "• ")
                // Strip remaining tags
                .replace(Regex("<[^>]+>"), " ")
                // Decode common HTML entities
                .replace("&nbsp;", " ")
                .replace("&amp;", "&")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&quot;", "\"")
                .replace("&#39;", "'")
                .replace("&apos;", "'")

            // Decode numeric entities like &#x2C8; or &#601; (IPA phonetics in Oxford MDX!)
            s = Regex("&#x([0-9a-fA-F]+);").replace(s) { m ->
                val cp = m.groupValues[1].toIntOrNull(16)
                if (cp != null && Character.isValidCodePoint(cp)) String(Character.toChars(cp)) else ""
            }
            s = Regex("&#(\\d+);").replace(s) { m ->
                val cp = m.groupValues[1].toIntOrNull()
                if (cp != null && Character.isValidCodePoint(cp)) String(Character.toChars(cp)) else ""
            }

            return s.lines()
                .map { it.replace(Regex("\\s+"), " ").trim() }
                .filter { it.isNotEmpty() }
                .joinToString("\n")
                .take(1800)
        }
    }
}
