// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.core

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.Buffer
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Finds, checks and creates the files that act as a USB drive or a CD. */
object Images {
    const val FOLDER = "PlugAs"
    private val SEARCHED = listOf("Download", FOLDER, "Documents")
    private val EXTENSIONS = setOf("iso", "img")
    private const val MAX_RESULTS = 300

    /** Kept free on the phone when an image is created, because a full phone misbehaves. */
    const val RESERVE = 1L shl 30

    /**
     * What the kernel's virtual CD can hold: from 300 blocks to just under 256 "minutes" of 75
     * blocks a second. It cuts a longer file off without a word, and an installer then fails halfway.
     */
    val CD_SIZES = 300L * 2048..(256L * 60 * 75 - 1) * 2048

    /**
     * Only an ordinary image file in shared storage may be handed to a computer. This is what keeps
     * a wrong path from exposing the phone's own partitions under /dev/block.
     */
    fun require(paths: Paths, path: String): File {
        val root = paths.media.canonicalFile
        val file = File(path).canonicalFile
        if (!file.path.startsWith(root.path + "/")) throw IOException("outside shared storage: $path")
        if (!file.isFile) throw IOException("not a file: $path")
        if (file.extension.lowercase() !in EXTENSIONS) throw IOException("not an image: $path")
        if (file.length() < 512) throw IOException("empty: $path")
        // The kernel cuts a line break off the end of a path and would open another file.
        if (path.any { it < ' ' }) throw IOException("unusual characters in the name")
        return file
    }

    fun find(paths: Paths): List<ImageFile> = SEARCHED.asSequence()
        .map { File(paths.media, it) }
        .flatMap { dir -> dir.walkTopDown().maxDepth(4).onFail { _, _ -> } }
        .filter { it.isFile && it.extension.lowercase() in EXTENSIONS }
        .take(MAX_RESULTS)
        .map { ImageFile(it.path, it.length()) }
        .sortedBy { it.path }
        .toList()

    fun create(paths: Paths, name: String, size: Long, exec: Exec): ImageFile {
        if (!name.matches(Regex("[^/\\p{Cntrl}]{1,60}")) || name.startsWith(".")) {
            throw PlugException(PlugError.BAD_IMAGE, "name")
        }
        if (size < Fat32.MIN_SIZE || size > Fat32.MAX_SIZE) throw PlugException(PlugError.BAD_IMAGE, "size $size")
        val dir = File(paths.media, FOLDER)
        val fresh = dir.mkdirs()
        if (dir.usableSpace - size < RESERVE) throw PlugException(PlugError.NO_SPACE, "${dir.usableSpace}")
        val file = File(dir, "$name.img")
        // createNewFile fails for an existing name, so nothing is ever overwritten.
        if (!file.createNewFile()) throw PlugException(PlugError.BAD_IMAGE, "exists: ${file.name}")
        try {
            // Reserving the space now means that the computer can't hit a full phone halfway
            // through a write, which would damage the file system in the image.
            exec(listOf("fallocate", "-l", size.toString(), file.path))
            Fat32.format(file, size, volumeId = (System.nanoTime() xor size).toInt())
            // The same owner as other shared files, so that file managers can see and delete it.
            runCatching {
                if (fresh) exec(listOf("chown", "media_rw:media_rw", dir.path))
                exec(listOf("chown", "media_rw:media_rw", file.path))
                exec(listOf("chmod", "660", file.path))
            }
        } catch (e: IOException) {
            file.delete()
            throw PlugException(PlugError.NO_SPACE, e.message.orEmpty(), e)
        }
        return ImageFile(file.path, file.length())
    }
}

/** Writes an empty FAT32 volume in an MBR partition, as on a drive from a shop. */
object Fat32 {
    const val MIN_SIZE = 64L shl 20
    const val MAX_SIZE = 64L shl 30
    private const val SECTOR = 512
    private const val PARTITION_START = 2048
    private const val RESERVED = 32
    private const val MEDIA: Byte = 0xF8.toByte()

    fun format(file: File, size: Long, volumeId: Int, label: String = "PLUGAS") {
        val total = (size / SECTOR - PARTITION_START).toInt()
        val perCluster = when {
            size <= 260L shl 20 -> 1
            size <= 8L shl 30 -> 8
            size <= 16L shl 30 -> 16
            size <= 32L shl 30 -> 32
            else -> 64
        }
        val fat = fatSectors(total, perCluster)
        val clusters = (total - RESERVED - 2 * fat) / perCluster
        val volumeLabel = label.uppercase().padEnd(11).take(11)

        RandomAccessFile(file, "rw").use { f ->
            f.setLength(size)
            f.at(0, mbr(total, volumeId))
            val boot = bootSector(total, perCluster, fat, volumeId, volumeLabel)
            val info = fsInfo(clusters - 1)
            val start = PARTITION_START.toLong()
            for (copy in intArrayOf(0, 6)) {
                f.at(start + copy, boot)
                f.at(start + copy + 1, info)
                f.at(start + copy + 2, signed(ByteArray(SECTOR)))
            }
            val table = sector { b ->
                b.putInt(0x0FFFFF00 or (MEDIA.toInt() and 0xFF))
                b.putInt(0x0FFFFFFF)
                b.putInt(0x0FFFFFFF) // the root directory is one cluster long
            }
            f.at(start + RESERVED, table)
            f.at(start + RESERVED + fat, table)
            f.at(start + RESERVED + 2L * fat, sector { b ->
                b.put(volumeLabel.toByteArray(Charsets.US_ASCII))
                b.put(0x08) // volume label entry
            })
            f.fd.sync()
        }
    }

    /** Big enough for every cluster that would remain if the table took no room itself. */
    private fun fatSectors(total: Int, perCluster: Int): Int {
        val data = (total - RESERVED).toLong()
        val entriesPerSector = SECTOR / 4
        return ((data + 2L * perCluster + (perCluster.toLong() * entriesPerSector + 2) - 1) /
            (perCluster.toLong() * entriesPerSector + 2)).toInt() + 1
    }

    private fun bootSector(total: Int, perCluster: Int, fat: Int, id: Int, label: String) = signed(sector { b ->
        b.put(byteArrayOf(0xEB.toByte(), 0x58, 0x90.toByte()))
        b.put("PLUGAS  ".toByteArray(Charsets.US_ASCII))
        b.putShort(SECTOR.toShort())
        b.put(perCluster.toByte())
        b.putShort(RESERVED.toShort())
        b.put(2) // two tables
        b.putShort(0)
        b.putShort(0)
        b.put(MEDIA)
        b.putShort(0)
        b.putShort(63)
        b.putShort(255)
        b.putInt(PARTITION_START)
        b.putInt(total)
        b.putInt(fat)
        b.putShort(0)
        b.putShort(0)
        b.putInt(2) // root cluster
        b.putShort(1) // info sector
        b.putShort(6) // backup boot sector
        b.seek(64)
        b.put(0x80.toByte())
        b.put(0)
        b.put(0x29)
        b.putInt(id)
        b.put(label.toByteArray(Charsets.US_ASCII))
        b.put("FAT32   ".toByteArray(Charsets.US_ASCII))
    })

    private fun fsInfo(free: Int) = signed(sector { b ->
        b.putInt(0x41615252)
        b.seek(484)
        b.putInt(0x61417272)
        b.putInt(free)
        b.putInt(3)
    })

    private fun mbr(total: Int, id: Int) = signed(sector { b ->
        b.seek(440)
        b.putInt(id)
        b.seek(446)
        b.put(0)
        b.put(byteArrayOf(0xFE.toByte(), 0xFF.toByte(), 0xFF.toByte())) // CHS is unused on disks this size
        b.put(0x0C) // FAT32 with LBA
        b.put(byteArrayOf(0xFE.toByte(), 0xFF.toByte(), 0xFF.toByte()))
        b.putInt(PARTITION_START)
        b.putInt(total)
    })

    /** Through the base class: Android 13 and older lack the newer variant in ByteBuffer itself. */
    private fun ByteBuffer.seek(position: Int) {
        (this as Buffer).position(position)
    }

    private inline fun sector(fill: (ByteBuffer) -> Unit): ByteArray {
        val bytes = ByteArray(SECTOR)
        fill(ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN))
        return bytes
    }

    private fun signed(sector: ByteArray): ByteArray {
        sector[510] = 0x55
        sector[511] = 0xAA.toByte()
        return sector
    }

    private fun RandomAccessFile.at(sector: Long, data: ByteArray) {
        seek(sector * SECTOR)
        write(data)
    }
}
