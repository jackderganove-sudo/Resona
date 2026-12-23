/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.files

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.security.MessageDigest
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min

/**
 * Writes a FLAC again with blocks of 4096 samples, bit-identical audio.
 *
 * Some shops cut their FLACs into much smaller blocks (882, 960, 1152 samples). Those files are
 * valid, but the PS5 seems to stop such songs right after the start, while files with the usual
 * 4096 play. Tags and cover stay as they are; the decoded audio is checked against the MD5 in the
 * file, so a mistake can never end up on the stick.
 */
object FlacReblock {
    const val BLOCK = 4096
    private const val SEEKTABLE = 3
    private const val HEADER_BYTES = 42

    class StreamInfo(val body: ByteArray) {
        private fun u(at: Int) = body[at].toInt() and 0xFF
        val maxBlock = (u(2) shl 8) or u(3)
        val sampleRate = (u(10) shl 12) or (u(11) shl 4) or (u(12) shr 4)
        val channels = ((u(12) shr 1) and 7) + 1
        val bits = (((u(12) and 1) shl 4) or (u(13) shr 4)) + 1
        val samples = ((u(13) and 15).toLong() shl 32) or (u(14).toLong() shl 24) or (u(15).toLong() shl 16) or (u(16).toLong() shl 8) or u(17).toLong()
        val md5: ByteArray = body.copyOfRange(18, 34)
    }

    /** Whether this FLAC has smaller blocks than 4096; null if [input] is none. Reads only its beginning. */
    fun hasSmallBlocks(input: InputStream): Boolean? {
        val reader = BitReader(input)
        return try {
            readMagic(reader)
            reader.bytes(4)
            StreamInfo(reader.bytes(34)).maxBlock < BLOCK
        } catch (_: IOException) {
            null
        }
    }

    /** Throws if the file is damaged or uses something that isn't supported; [target] is then worthless. */
    fun convert(source: File, target: File) {
        source.inputStream().use { input ->
            RandomAccessFile(target, "rw").use { out ->
                out.setLength(0)
                convert(input, out)
            }
        }
    }

    private fun convert(input: InputStream, out: RandomAccessFile) {
        val reader = BitReader(input)
        readMagic(reader)
        val blocks = ArrayList<Pair<Int, ByteArray>>()
        do {
            val head = reader.bytes(4)
            val size = ((head[1].toInt() and 0xFF) shl 16) or ((head[2].toInt() and 0xFF) shl 8) or (head[3].toInt() and 0xFF)
            blocks += (head[0].toInt() and 0x7F) to reader.bytes(size)
        } while (head[0].toInt() and 0x80 == 0)
        if (blocks[0].first != 0 || blocks[0].second.size != 34) throw IOException("no STREAMINFO")
        val info = StreamInfo(blocks[0].second)
        if (info.bits !in 8..24 || info.channels > 2) throw IOException("${info.bits} bit, ${info.channels} channels")
        // Without it nobody could tell whether the copy is right.
        if (info.md5.all { it == 0.toByte() }) throw IOException("no MD5")

        // The seek points hold byte positions of the old blocks.
        val kept = blocks.filter { it.first != SEEKTABLE }
        out.write("fLaC".toByteArray(Charsets.ISO_8859_1))
        kept.forEachIndexed { i, (type, body) -> out.write(FlacMeta.block(type, i == kept.lastIndex, body)) }

        val decoder = Decoder(reader, info)
        val encoder = Encoder(info)
        val md5 = MessageDigest.getInstance("MD5")
        val block = Array(info.channels) { IntArray(BLOCK) }
        var filled = 0
        var total = 0L
        var frames = 0
        var minFrame = Int.MAX_VALUE
        var maxFrame = 0
        fun flush() {
            if (filled == 0) return
            val frame = encoder.frame(block, filled, frames++)
            out.write(frame)
            minFrame = min(minFrame, frame.size)
            maxFrame = max(maxFrame, frame.size)
            filled = 0
        }
        while (true) {
            val n = decoder.next()
            if (n < 0) break
            md5.update(pcm(decoder.samples, n, info.bits))
            total += n
            var at = 0
            while (at < n) {
                val take = min(n - at, BLOCK - filled)
                for (c in block.indices) decoder.samples[c].copyInto(block[c], filled, at, at + take)
                filled += take
                at += take
                if (filled == BLOCK) flush()
            }
        }
        flush()
        if (info.samples != 0L && info.samples != total) throw IOException("$total of ${info.samples} samples")
        if (!md5.digest().contentEquals(info.md5)) throw IOException("MD5 differs")

        val body = info.body.copyOf()
        fun put(at: Int, value: Int, bytes: Int) = repeat(bytes) { body[at + it] = (value shr (8 * (bytes - 1 - it))).toByte() }
        put(0, BLOCK, 2)
        put(2, BLOCK, 2)
        put(4, minFrame, 3)
        put(7, maxFrame, 3)
        body[13] = ((body[13].toInt() and 0xF0) or ((total shr 32).toInt() and 15)).toByte()
        put(14, total.toInt(), 4)
        out.seek((HEADER_BYTES - body.size).toLong())
        out.write(body)
    }

    /** At "fLaC", also behind an ID3 tag that some programs put in front. */
    private fun readMagic(reader: BitReader) {
        var magic = reader.bytes(4)
        if (magic.decodeToString(0, 3) == "ID3") {
            val head = reader.bytes(6)
            val size = (2..5).fold(0) { acc, i -> (acc shl 7) or (head[i].toInt() and 0x7F) }
            reader.skip(size + if (head[1].toInt() and 0x10 != 0) 10 else 0)
            magic = reader.bytes(4)
        }
        if (!magic.contentEquals("fLaC".toByteArray(Charsets.ISO_8859_1))) throw IOException("no FLAC")
    }

    /** The samples as the MD5 in the file counts them: interleaved, little endian, whole bytes. */
    private fun pcm(samples: Array<IntArray>, n: Int, bits: Int): ByteArray {
        val width = (bits + 7) / 8
        val out = ByteArray(n * samples.size * width)
        var at = 0
        for (i in 0 until n) {
            for (channel in samples) {
                val v = channel[i]
                for (b in 0 until width) out[at++] = (v shr (8 * b)).toByte()
            }
        }
        return out
    }

    private class BitReader(private val input: InputStream) {
        private val buffer = ByteArray(1 shl 16)
        private var pos = 0
        private var limit = 0
        private var cache = 0L
        private var cached = 0

        /** The next byte, -1 at the end. */
        private fun byte(): Int {
            if (pos == limit) {
                limit = input.read(buffer)
                pos = 0
                if (limit <= 0) {
                    limit = 0
                    return -1
                }
            }
            return buffer[pos++].toInt() and 0xFF
        }

        fun atEnd(): Boolean {
            if (cached > 0) return false
            val b = byte()
            if (b < 0) return true
            cache = b.toLong()
            cached = 8
            return false
        }

        fun bits(n: Int): Int {
            if (n == 0) return 0
            while (cached < n) {
                val b = byte()
                if (b < 0) throw IOException("file ends in the middle")
                cache = (cache shl 8) or b.toLong()
                cached += 8
            }
            cached -= n
            return ((cache ushr cached) and ((1L shl n) - 1)).toInt()
        }

        fun signed(n: Int): Int = if (n == 0) 0 else (bits(n) shl (32 - n)) shr (32 - n)

        fun unary(): Int {
            var zeros = 0
            while (true) {
                val rest = cache and ((1L shl cached) - 1)
                if (rest != 0L) {
                    val top = 63 - rest.countLeadingZeroBits()
                    zeros += cached - 1 - top
                    cached = top
                    return zeros
                }
                zeros += cached
                val b = byte()
                if (b < 0) throw IOException("file ends in the middle")
                cache = b.toLong()
                cached = 8
            }
        }

        fun align() {
            cached -= cached % 8
        }

        fun bytes(n: Int) = ByteArray(n) { bits(8).toByte() }

        fun skip(n: Int) = repeat(n) { bits(8) }
    }

    private class Decoder(private val reader: BitReader, private val info: StreamInfo) {
        val samples = Array(info.channels) { IntArray(65536) }

        /** Reads one frame into [samples] and returns its length, -1 at the end. */
        fun next(): Int {
            if (reader.atEnd()) return -1
            if (reader.bits(15) != 0x7FFC) throw IOException("lost the frames")
            reader.bits(1)
            val sizeCode = reader.bits(4)
            val rateCode = reader.bits(4)
            val channelCode = reader.bits(4)
            val bitsCode = reader.bits(3)
            reader.bits(1)
            // Frame or sample number, coded like UTF-8.
            val first = reader.bits(8)
            var mask = 0x80
            var length = 0
            while (first and mask != 0) {
                length++
                mask = mask shr 1
            }
            if (length > 1) reader.skip(length - 1)
            val n =
                when (sizeCode) {
                    0 -> throw IOException("block size")
                    1 -> 192
                    in 2..5 -> 576 shl (sizeCode - 2)
                    6 -> reader.bits(8) + 1
                    7 -> reader.bits(16) + 1
                    else -> 256 shl (sizeCode - 8)
                }
            when (rateCode) {
                12 -> reader.bits(8)
                13, 14 -> reader.bits(16)
            }
            reader.bits(8)
            val bits = if (bitsCode == 0) info.bits else BITS[bitsCode]
            val channels = if (channelCode < 8) channelCode + 1 else 2
            if (channels != info.channels || bits != info.bits || channelCode > 10) throw IOException("format changes")
            for (c in 0 until channels) {
                val side = (channelCode == 8 && c == 1) || (channelCode == 9 && c == 0) || (channelCode == 10 && c == 1)
                subframe(samples[c], n, if (side) bits + 1 else bits)
            }
            val a = samples[0]
            when (channelCode) {
                8 -> samples[1].let { b -> for (i in 0 until n) b[i] = a[i] - b[i] }
                9 -> samples[1].let { b -> for (i in 0 until n) a[i] += b[i] }
                10 ->
                    samples[1].let { b ->
                        for (i in 0 until n) {
                            val mid = (a[i] shl 1) or (b[i] and 1)
                            val side = b[i]
                            a[i] = (mid + side) shr 1
                            b[i] = (mid - side) shr 1
                        }
                    }
            }
            reader.align()
            reader.bits(16)
            return n
        }

        private fun subframe(out: IntArray, n: Int, fullBits: Int) {
            reader.bits(1)
            val type = reader.bits(6)
            val wasted = if (reader.bits(1) == 1) reader.unary() + 1 else 0
            val bits = fullBits - wasted
            if (bits <= 0) throw IOException("wasted bits")
            when {
                type == 0 -> out.fill(reader.signed(bits), 0, n)
                type == 1 -> for (i in 0 until n) out[i] = reader.signed(bits)
                type in 8..12 -> {
                    val order = type - 8
                    for (i in 0 until order) out[i] = reader.signed(bits)
                    residual(out, n, order)
                    predict(out, n, FIXED[order], 0)
                }
                type >= 32 -> {
                    val order = type - 31
                    for (i in 0 until order) out[i] = reader.signed(bits)
                    val precision = reader.bits(4) + 1
                    if (precision == 16) throw IOException("LPC precision")
                    val shift = reader.signed(5)
                    if (shift < 0) throw IOException("LPC shift")
                    val coefficients = IntArray(order) { reader.signed(precision) }
                    residual(out, n, order)
                    predict(out, n, coefficients, shift)
                }
                else -> throw IOException("subframe type $type")
            }
            if (wasted > 0) for (i in 0 until n) out[i] = out[i] shl wasted
        }

        private fun residual(out: IntArray, n: Int, order: Int) {
            val method = reader.bits(2)
            if (method > 1) throw IOException("residual coding")
            val parameterBits = 4 + method
            val escape = (1 shl parameterBits) - 1
            val partitions = 1 shl reader.bits(4)
            if (n % partitions != 0 || n / partitions < order) throw IOException("partitions")
            var at = order
            for (p in 0 until partitions) {
                val end = (p + 1) * (n / partitions)
                val k = reader.bits(parameterBits)
                if (k == escape) {
                    val raw = reader.bits(5)
                    while (at < end) out[at++] = reader.signed(raw)
                } else {
                    while (at < end) {
                        val u = (reader.unary() shl k) or reader.bits(k)
                        out[at++] = (u ushr 1) xor -(u and 1)
                    }
                }
            }
        }

        private fun predict(out: IntArray, n: Int, coefficients: IntArray, shift: Int) {
            val order = coefficients.size
            for (i in order until n) {
                var sum = 0L
                for (j in 0 until order) sum += coefficients[j].toLong() * out[i - 1 - j]
                out[i] += (sum shr shift).toInt()
            }
        }
    }

    private class BitWriter {
        private val out = ByteArrayOutputStream(1 shl 15)
        private var cache = 0L
        private var cached = 0

        fun bits(value: Int, n: Int) {
            if (n == 0) return
            cache = (cache shl n) or (value.toLong() and ((1L shl n) - 1))
            cached += n
            while (cached >= 8) {
                cached -= 8
                out.write((cache ushr cached).toInt())
            }
        }

        fun zeros(n: Int) {
            var left = n
            while (left > 0) {
                val take = min(left, 24)
                bits(0, take)
                left -= take
            }
        }

        fun align() {
            if (cached > 0) bits(0, 8 - cached)
        }

        fun bytes(): ByteArray = out.toByteArray()
    }

    /** How one channel is stored, with its size, so that the smallest way can be chosen. */
    private class Plan(
        val type: Int,
        val order: Int,
        val coefficients: IntArray,
        val shift: Int,
        val residual: IntArray,
        val partitionOrder: Int,
        val parameters: IntArray,
        val bits: Long,
    )

    private class Encoder(private val info: StreamInfo) {
        private val window =
            DoubleArray(BLOCK) { i ->
                // Tukey window, half of it flat.
                val edge = BLOCK / 4.0
                val x = min(i, BLOCK - 1 - i)
                if (x >= edge) 1.0 else 0.5 - 0.5 * cos(Math.PI * x / edge)
            }

        fun frame(block: Array<IntArray>, n: Int, number: Int): ByteArray {
            val out = BitWriter()
            var layout = info.channels - 1
            var channels = block.map { it.copyOf(n) }
            var side = -1
            if (info.channels == 2) {
                val (left, right) = channels
                val s = IntArray(n) { left[it] - right[it] }
                val m = IntArray(n) { (left[it] + right[it]) shr 1 }
                val costs = listOf(left, right, m, s).map { cost(it) }
                val sums = listOf(costs[0] + costs[1], costs[0] + costs[3], costs[3] + costs[1], costs[2] + costs[3])
                when (sums.indices.minBy { sums[it] }) {
                    1 -> { layout = 8; channels = listOf(left, s); side = 1 }
                    2 -> { layout = 9; channels = listOf(s, right); side = 0 }
                    3 -> { layout = 10; channels = listOf(m, s); side = 1 }
                }
            }
            out.bits(0xFFF8, 16)
            out.bits(if (n == BLOCK) 12 else 7, 4)
            out.bits(RATES[info.sampleRate] ?: 0, 4)
            out.bits(layout, 4)
            out.bits(max(0, BITS.indexOf(info.bits)), 3)
            out.bits(0, 1)
            number(out, number)
            if (n != BLOCK) out.bits(n - 1, 16)
            out.bits(crc(out.bytes(), 8, CRC8), 8)
            channels.forEachIndexed { c, samples -> subframe(out, samples, if (c == side) info.bits + 1 else info.bits) }
            out.align()
            out.bits(crc(out.bytes(), 16, CRC16), 16)
            return out.bytes()
        }

        private fun number(out: BitWriter, value: Int) {
            if (value < 0x80) {
                out.bits(value, 8)
                return
            }
            var more = 1
            while (value ushr (6 * more + 6 - more) != 0) more++
            out.bits((0xFF00 ushr (more + 1)) and 0xFF or (value ushr (6 * more)), 8)
            for (i in more - 1 downTo 0) out.bits(0x80 or ((value ushr (6 * i)) and 0x3F), 8)
        }

        /** Rough size of a channel: how much a simple prediction misses. */
        private fun cost(x: IntArray): Double {
            var sum = 0L
            for (i in 2 until x.size) sum += abs(x[i].toLong() - 2L * x[i - 1] + x[i - 2])
            return ln(1.0 + sum.toDouble() / max(1, x.size))
        }

        private fun subframe(out: BitWriter, samples: IntArray, fullBits: Int) {
            var all = 0
            var changes = 0
            for (v in samples) {
                all = all or v
                changes = changes or (v xor samples[0])
            }
            if (changes == 0) {
                out.bits(0, 8)
                out.bits(samples[0], fullBits)
                return
            }
            // 16-bit music in a 24-bit file: the empty lower bits are not stored.
            val wasted = all.countTrailingZeroBits()
            val bits = fullBits - wasted
            val x = if (wasted == 0) samples else IntArray(samples.size) { samples[it] shr wasted }
            var best: Plan? = null
            for (order in 0..min(4, x.size - 1)) plan(x, 8 + order, FIXED[order], 0, bits, 0)?.let { if (best == null || it.bits < best!!.bits) best = it }
            if (x.size == BLOCK) for (order in LPC_ORDERS) lpc(x, order, bits)?.let { if (best == null || it.bits < best!!.bits) best = it }
            val plan = best?.takeIf { it.bits < bits.toLong() * x.size }
            out.bits((plan?.type ?: 1) shl 1 or if (wasted > 0) 1 else 0, 8)
            if (wasted > 0) {
                out.zeros(wasted - 1)
                out.bits(1, 1)
            }
            if (plan == null) {
                for (v in x) out.bits(v, bits)
                return
            }
            for (i in 0 until plan.order) out.bits(x[i], bits)
            if (plan.type >= 32) {
                out.bits(PRECISION - 1, 4)
                out.bits(plan.shift, 5)
                for (c in plan.coefficients) out.bits(c, PRECISION)
            }
            val wide = plan.parameters.any { it > 14 }
            out.bits(if (wide) 1 else 0, 2)
            out.bits(plan.partitionOrder, 4)
            val length = x.size shr plan.partitionOrder
            var at = plan.order
            plan.parameters.forEachIndexed { p, k ->
                out.bits(k, if (wide) 5 else 4)
                while (at < (p + 1) * length) {
                    val r = plan.residual[at++]
                    val u = (r shl 1) xor (r shr 31)
                    out.zeros(u ushr k)
                    out.bits(1, 1)
                    out.bits(u, k)
                }
            }
        }

        private fun lpc(x: IntArray, order: Int, bits: Int): Plan? {
            val windowed = DoubleArray(x.size) { x[it] * window[it] }
            val r = DoubleArray(order + 1) { lag ->
                var sum = 0.0
                for (i in lag until windowed.size) sum += windowed[i] * windowed[i - lag]
                sum
            }
            if (r[0] <= 0.0) return null
            // Levinson-Durbin.
            val a = DoubleArray(order)
            var error = r[0]
            for (i in 0 until order) {
                var k = r[i + 1]
                for (j in 0 until i) k -= a[j] * r[i - j]
                k /= error
                val before = a.copyOf()
                for (j in 0 until i) a[j] = before[j] - k * before[i - 1 - j]
                a[i] = k
                error *= 1 - k * k
                if (error <= 0.0) return null
            }
            val largest = a.maxOf { abs(it) }
            if (largest <= 0.0) return null
            val limit = (1 shl (PRECISION - 1)) - 1
            var shift = 15
            while (shift >= 0 && largest * (1 shl shift) > limit) shift--
            if (shift < 0) return null
            var rest = 0.0
            val coefficients =
                IntArray(order) {
                    val wanted = a[it] * (1 shl shift) + rest
                    val rounded = Math.round(wanted).toInt().coerceIn(-limit, limit)
                    rest = wanted - rounded
                    rounded
                }
            return plan(x, 31 + order, coefficients, shift, bits, order * PRECISION + 9)
        }

        private fun plan(x: IntArray, type: Int, coefficients: IntArray, shift: Int, bits: Int, headBits: Int): Plan? {
            val order = coefficients.size
            val residual = IntArray(x.size)
            for (i in order until x.size) {
                var sum = 0L
                for (j in 0 until order) sum += coefficients[j].toLong() * x[i - 1 - j]
                val d = x[i] - (sum shr shift)
                if (d > MAX_RESIDUAL || d < -MAX_RESIDUAL) return null
                residual[i] = d.toInt()
            }
            var partitionOrder = 0
            while (partitionOrder < 6 && x.size % (2 shl partitionOrder) == 0 && (x.size shr (partitionOrder + 1)) > order) partitionOrder++
            var sums =
                LongArray(1 shl partitionOrder) { p ->
                    val length = x.size shr partitionOrder
                    var sum = 0L
                    for (i in max(order, p * length) until (p + 1) * length) sum += ((residual[i] shl 1) xor (residual[i] shr 31)).toLong()
                    sum
                }
            var bestBits = Long.MAX_VALUE
            var bestOrder = 0
            var bestParameters = IntArray(0)
            while (true) {
                val length = x.size shr partitionOrder
                var total = 0L
                val parameters =
                    IntArray(sums.size) { p ->
                        val count = if (p == 0) length - order else length
                        var k = 0
                        var size = count + sums[p]
                        while (k < 30) {
                            val next = count.toLong() * (k + 2) + (sums[p] shr (k + 1))
                            if (next >= size) break
                            size = next
                            k++
                        }
                        total += size + 5
                        k
                    }
                if (total < bestBits) {
                    bestBits = total
                    bestOrder = partitionOrder
                    bestParameters = parameters
                }
                if (partitionOrder == 0) break
                partitionOrder--
                sums = LongArray(sums.size / 2) { sums[2 * it] + sums[2 * it + 1] }
            }
            return Plan(type, order, coefficients, shift, residual, bestOrder, bestParameters, bestBits + headBits + order.toLong() * bits)
        }

        private fun crc(data: ByteArray, width: Int, table: IntArray): Int {
            var crc = 0
            for (b in data) crc = ((crc shl 8) xor table[((crc ushr (width - 8)) xor b.toInt()) and 0xFF]) and ((1 shl width) - 1)
            return crc
        }
    }

    private const val PRECISION = 15
    private const val MAX_RESIDUAL = 1L shl 28
    private val LPC_ORDERS = intArrayOf(8, 12)

    private val FIXED = arrayOf(intArrayOf(), intArrayOf(1), intArrayOf(2, -1), intArrayOf(3, -3, 1), intArrayOf(4, -6, 4, -1))

    /** Bits per sample by their code in the frame header. */
    private val BITS = listOf(0, 8, 12, -1, 16, 20, 24, 32)
    private val RATES =
        mapOf(88200 to 1, 176400 to 2, 192000 to 3, 8000 to 4, 16000 to 5, 22050 to 6, 24000 to 7, 32000 to 8, 44100 to 9, 48000 to 10, 96000 to 11)

    private val CRC8 = crcTable(8, 0x07)
    private val CRC16 = crcTable(16, 0x8005)

    private fun crcTable(width: Int, polynomial: Int) =
        IntArray(256) { value ->
            var crc = value shl (width - 8)
            repeat(8) { crc = if (crc and (1 shl (width - 1)) != 0) (crc shl 1) xor polynomial else crc shl 1 }
            crc and ((1 shl width) - 1)
        }
}
