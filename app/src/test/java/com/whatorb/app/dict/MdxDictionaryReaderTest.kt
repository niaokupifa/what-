package com.whatorb.app.dict

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.Adler32
import java.util.zip.Deflater

class MdxDictionaryReaderTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun readsPlainAndEncryptedV2MdxFilesWithRedirectsAndHtml() {
        val entries = listOf(
            "ephemeral" to "<div class='hw'>ephemeral &#x2F;&#x26A;&#x2C8;fem&#x259;r&#x259;l&#x2F;</div><p>adj. 短暂的；朝生暮死的</p><style>.hw{color:red}</style>",
            "paradigm" to "<p><b>n.</b> 范式；典范<br/>Example: a new paradigm</p>",
            "paradigms" to "@@@LINK=paradigm"
        )

        for (encryptedFlag in listOf(0, 2)) {
            val mdxFile = tempFolder.newFile("test_enc_$encryptedFlag.mdx")
            writeSampleV2Mdx(mdxFile, "Oxford Sample Dict", entries, encryptedFlag)

            val reader = MdxDictionaryReader(mdxFile)
            assertEquals("Oxford Sample Dict", reader.metadata.title)
            assertEquals(3L, reader.metadata.entryCount)

            val hit1 = reader.lookup("ephemeral")
            assertNotNull(hit1)
            assertEquals("ephemeral", hit1!!.first)
            assertTrue(hit1.second.contains("短暂的"))
            assertTrue(hit1.second.contains("ˈfemərəl"))
            assertTrue(!hit1.second.contains("color:red"))

            // Case-insensitive lookup + @@@LINK redirect
            val hitRedirect = reader.lookup("PARADIGMS")
            assertNotNull(hitRedirect)
            assertEquals("paradigm", hitRedirect!!.first)
            assertTrue(hitRedirect.second.contains("范式"))

            assertNull(reader.lookup("nonexistentword"))
        }
    }

    /**
     * Minimal spec-compliant MDict v2.0 writer for unit testing both Encrypted=0 and Encrypted=2.
     */
    private fun writeSampleV2Mdx(
        file: File,
        title: String,
        entries: List<Pair<String, String>>,
        encrypted: Int
    ) {
        val sorted = entries.sortedBy { it.first.lowercase() }

        // Build uncompressed record block
        val recordStream = ByteArrayOutputStream()
        val keyOffsets = ArrayList<Pair<Long, String>>()
        for ((word, html) in sorted) {
            val offset = recordStream.size().toLong()
            keyOffsets.add(offset to word)
            recordStream.write(html.toByteArray(Charsets.UTF_8))
            recordStream.write(0)
        }
        val rawRecordBlock = recordStream.toByteArray()
        val compRecordBlock = compressZlibBlock(rawRecordBlock)

        // Build uncompressed key block
        val keyBlockStream = ByteArrayOutputStream()
        val keyDos = DataOutputStream(keyBlockStream)
        for ((offset, word) in keyOffsets) {
            keyDos.writeLong(offset)
            keyDos.write(word.toByteArray(Charsets.UTF_8))
            keyDos.writeByte(0)
        }
        val rawKeyBlock = keyBlockStream.toByteArray()
        val compKeyBlock = compressZlibBlock(rawKeyBlock)

        // Build Key Block Info
        val firstKey = sorted.first().first.toByteArray(Charsets.UTF_8)
        val lastKey = sorted.last().first.toByteArray(Charsets.UTF_8)
        val kbiStream = ByteArrayOutputStream()
        val kbiDos = DataOutputStream(kbiStream)
        kbiDos.writeLong(sorted.size.toLong())
        kbiDos.writeShort(firstKey.size)
        kbiDos.write(firstKey)
        kbiDos.writeByte(0)
        kbiDos.writeShort(lastKey.size)
        kbiDos.write(lastKey)
        kbiDos.writeByte(0)
        kbiDos.writeLong(compKeyBlock.size.toLong())
        kbiDos.writeLong(rawKeyBlock.size.toLong())
        val rawKbi = kbiStream.toByteArray()
        val compKbi = compressZlibBlock(rawKbi)

        if ((encrypted and 2) != 0) {
            val seed = ByteArray(8)
            System.arraycopy(compKbi, 4, seed, 0, 4)
            seed[4] = 0x95.toByte()
            seed[5] = 0x36.toByte()
            val key = Ripemd128.digest(seed)
            fastEncryptInPlace(compKbi, 8, key)
        }

        // Write full MDX v2.0 file
        val out = ByteArrayOutputStream()
        val dos = DataOutputStream(out)

        // 1. Header XML (UTF-16LE with trailing null)
        val xml = """<Dictionary GeneratedByEngineVersion="2.0" Encrypted="$encrypted" Encoding="UTF-8" Title="$title"/>""" + "\u0000"
        val xmlBytes = xml.toByteArray(Charsets.UTF_16LE)
        dos.writeInt(xmlBytes.size)
        dos.write(xmlBytes)
        dos.writeInt(adler32(xmlBytes))

        // 2. Key Section Header (5 longs + adler32)
        val kshBuf = ByteBuffer.allocate(40).order(ByteOrder.BIG_ENDIAN)
        kshBuf.putLong(1L) // numKeyBlocks
        kshBuf.putLong(sorted.size.toLong()) // numEntries
        kshBuf.putLong(rawKbi.size.toLong()) // keyBlockInfoDecompSize
        kshBuf.putLong(compKbi.size.toLong()) // keyBlockInfoCompSize
        kshBuf.putLong(compKeyBlock.size.toLong()) // keyBlockTotalSize
        val kshBytes = kshBuf.array()
        dos.write(kshBytes)
        dos.writeInt(adler32(kshBytes))

        // 3. Key Block Info + Key Blocks
        dos.write(compKbi)
        dos.write(compKeyBlock)

        // 4. Record Section Header + Record Block Info + Record Block
        dos.writeLong(1L) // numRecordBlocks
        dos.writeLong(sorted.size.toLong()) // numEntries
        dos.writeLong(16L) // recordBlockInfoSize
        dos.writeLong(compRecordBlock.size.toLong()) // recordBlockTotalSize
        dos.writeLong(compRecordBlock.size.toLong())
        dos.writeLong(rawRecordBlock.size.toLong())
        dos.write(compRecordBlock)

        file.writeBytes(out.toByteArray())
    }

    private fun compressZlibBlock(raw: ByteArray): ByteArray {
        val deflater = Deflater()
        deflater.setInput(raw)
        deflater.finish()
        val payload = ByteArrayOutputStream()
        val buf = ByteArray(1024)
        while (!deflater.finished()) {
            val n = deflater.deflate(buf)
            payload.write(buf, 0, n)
        }
        deflater.end()
        val deflated = payload.toByteArray()

        val block = ByteArrayOutputStream()
        val dos = DataOutputStream(block)
        dos.write(byteArrayOf(2, 0, 0, 0)) // zlib compression header
        dos.writeInt(adler32(raw))
        dos.write(deflated)
        return block.toByteArray()
    }

    private fun fastEncryptInPlace(data: ByteArray, startOffset: Int, key: ByteArray) {
        var previous = 0x36
        for (i in startOffset until data.size) {
            val idx = i - startOffset
            var t = (data[i].toInt() and 0xFF) xor previous xor (idx and 0xFF) xor (key[idx % key.size].toInt() and 0xFF)
            t = ((t shl 4) or (t ushr 4)) and 0xFF
            previous = t
            data[i] = t.toByte()
        }
    }

    private fun adler32(bytes: ByteArray): Int {
        val a = Adler32()
        a.update(bytes)
        return a.value.toInt()
    }
}
