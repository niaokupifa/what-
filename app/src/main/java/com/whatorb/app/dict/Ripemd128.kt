package com.whatorb.app.dict

/**
 * Pure-Kotlin RIPEMD-128 digest used by MDict v2.0 encrypted key-block headers (Encrypted=2).
 */
internal object Ripemd128 {

    private val RL = intArrayOf(
        0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15,
        7, 4, 13, 1, 10, 6, 15, 3, 12, 0, 9, 5, 2, 14, 11, 8,
        3, 10, 14, 4, 9, 15, 8, 1, 2, 7, 0, 6, 13, 11, 5, 12,
        1, 9, 11, 10, 0, 8, 12, 4, 13, 3, 7, 15, 14, 5, 6, 2
    )

    private val RR = intArrayOf(
        5, 14, 7, 0, 9, 2, 11, 4, 13, 6, 15, 8, 1, 10, 3, 12,
        6, 11, 3, 7, 0, 13, 5, 10, 14, 15, 8, 12, 4, 9, 1, 2,
        15, 5, 1, 3, 7, 14, 6, 9, 11, 8, 12, 2, 10, 0, 4, 13,
        8, 6, 4, 1, 3, 11, 15, 0, 5, 12, 2, 13, 9, 7, 10, 14
    )

    private val SL = intArrayOf(
        11, 14, 15, 12, 5, 8, 7, 9, 11, 13, 14, 15, 6, 7, 9, 8,
        7, 6, 8, 13, 11, 9, 7, 15, 7, 12, 15, 9, 11, 7, 13, 12,
        11, 13, 6, 7, 14, 9, 13, 15, 14, 8, 13, 6, 5, 12, 7, 5,
        11, 12, 14, 15, 14, 15, 9, 8, 9, 14, 5, 6, 8, 6, 5, 12
    )

    private val SR = intArrayOf(
        8, 9, 9, 11, 13, 15, 15, 5, 7, 7, 8, 11, 14, 14, 12, 6,
        9, 13, 15, 7, 12, 8, 9, 11, 7, 7, 12, 7, 6, 15, 13, 11,
        9, 7, 15, 11, 8, 6, 6, 14, 12, 13, 5, 14, 13, 13, 7, 5,
        15, 5, 8, 11, 14, 14, 6, 14, 6, 9, 12, 9, 12, 5, 15, 8
    )

    fun digest(input: ByteArray): ByteArray {
        val bitLen = input.size.toLong() * 8L
        val padLen = ((55 - input.size) and 63) + 1
        val padded = ByteArray(input.size + padLen + 8)
        System.arraycopy(input, 0, padded, 0, input.size)
        padded[input.size] = 0x80.toByte()
        for (i in 0 until 8) {
            padded[padded.size - 8 + i] = ((bitLen ushr (i * 8)) and 0xFFL).toByte()
        }

        var h0 = 0x67452301
        var h1 = 0xEFCDAB89.toInt()
        var h2 = 0x98BADCFE.toInt()
        var h3 = 0x10325476

        val x = IntArray(16)
        var offset = 0
        while (offset < padded.size) {
            for (i in 0 until 16) {
                val j = offset + i * 4
                x[i] = (padded[j].toInt() and 0xFF) or
                    ((padded[j + 1].toInt() and 0xFF) shl 8) or
                    ((padded[j + 2].toInt() and 0xFF) shl 16) or
                    ((padded[j + 3].toInt() and 0xFF) shl 24)
            }

            var al = h0; var bl = h1; var cl = h2; var dl = h3
            var ar = h0; var br = h1; var cr = h2; var dr = h3

            for (j in 0 until 64) {
                val fl = when (j / 16) {
                    0 -> bl xor cl xor dl
                    1 -> (bl and cl) or (bl.inv() and dl)
                    2 -> (bl or cl.inv()) xor dl
                    else -> (bl and dl) or (cl and dl.inv())
                }
                val kl = when (j / 16) {
                    0 -> 0x00000000
                    1 -> 0x5A827999
                    2 -> 0x6ED9EBA1
                    else -> 0x8F1BBCDC.toInt()
                }
                val tl = Integer.rotateLeft(al + fl + x[RL[j]] + kl, SL[j])
                al = dl; dl = cl; cl = bl; bl = tl

                val fr = when (j / 16) {
                    0 -> (br and dr) or (cr and dr.inv())
                    1 -> (br or cr.inv()) xor dr
                    2 -> (br and cr) or (br.inv() and dr)
                    else -> br xor cr xor dr
                }
                val kr = when (j / 16) {
                    0 -> 0x50A28BE6
                    1 -> 0x5C4DD124
                    2 -> 0x6D703EF3
                    else -> 0x00000000
                }
                val tr = Integer.rotateLeft(ar + fr + x[RR[j]] + kr, SR[j])
                ar = dr; dr = cr; cr = br; br = tr
            }

            val t = h1 + cl + dr
            h1 = h2 + dl + ar
            h2 = h3 + al + br
            h3 = h0 + bl + cr
            h0 = t

            offset += 64
        }

        val out = ByteArray(16)
        val hs = intArrayOf(h0, h1, h2, h3)
        for (i in 0 until 4) {
            out[i * 4] = (hs[i] and 0xFF).toByte()
            out[i * 4 + 1] = ((hs[i] ushr 8) and 0xFF).toByte()
            out[i * 4 + 2] = ((hs[i] ushr 16) and 0xFF).toByte()
            out[i * 4 + 3] = ((hs[i] ushr 24) and 0xFF).toByte()
        }
        return out
    }
}
