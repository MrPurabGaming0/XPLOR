package com.example.core.adb

import com.example.core.common.FileEntry
import com.example.core.common.Formatters
import com.example.core.common.PathUtils
import com.example.core.common.ProviderSource
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Binary ADB "sync:" protocol client supporting LIS2/LIST, STA2/STAT, RECV, and SEND
 * without shell quoting issues or loading large files into RAM.
 */
class AdbSyncClient(
    private val protocolClient: AdbProtocolClient
) {
    companion object {
        private const val ID_STAT = "STAT"
        private const val ID_STA2 = "STA2"
        private const val ID_LIST = "LIST"
        private const val ID_LIS2 = "LIS2"
        private const val ID_SEND = "SEND"
        private const val ID_RECV = "RECV"
        private const val ID_DATA = "DATA"
        private const val ID_DONE = "DONE"
        private const val ID_DENT = "DENT"
        private const val ID_DNT2 = "DNT2"
        private const val ID_OKAY = "OKAY"
        private const val ID_FAIL = "FAIL"

        private const val S_IFMT = 0xF000
        private const val S_IFDIR = 0x4000
        private const val S_IFLNK = 0xA000
        private const val CHUNK_SIZE = 64 * 1024
    }

    suspend fun stat(path: String): FileEntry? {
        val stream = protocolClient.openStream("sync:")
        stream.use { s ->
            val pathBytes = path.toByteArray(Charsets.UTF_8)
            s.write(makeRequest(ID_STA2, pathBytes))
            val respId = String(s.readExact(4), Charsets.US_ASCII)
            when (respId) {
                ID_STA2 -> {
                    val data = s.readExact(68)
                    val buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
                    val error = buf.getInt()
                    buf.getLong() // dev
                    buf.getLong() // ino
                    val mode = buf.getInt()
                    buf.getInt() // nlink
                    buf.getInt() // uid
                    buf.getInt() // gid
                    val size = buf.getLong()
                    buf.getLong() // atime
                    val mtimeSec = buf.getLong()
                    buf.getLong() // ctime
                    if (error != 0 || mode == 0) return null
                    return FileEntry(
                        name = PathUtils.nameOf(path),
                        path = PathUtils.normalize(path),
                        isDirectory = (mode and S_IFMT) == S_IFDIR,
                        sizeBytes = size,
                        lastModifiedMillis = mtimeSec * 1000L,
                        permissions = Formatters.posixModeToString(mode),
                        isSymlink = (mode and S_IFMT) == S_IFLNK,
                        providerSource = ProviderSource.ADB_SYNC
                    )
                }
                ID_FAIL -> {
                    val len = readIntLE(s)
                    if (len in 1..4096) s.readExact(len)
                    // Fallback to v1 STAT if STA2 unsupported
                    return statV1(path)
                }
                else -> return statV1(path)
            }
        }
    }

    private suspend fun statV1(path: String): FileEntry? {
        val stream = protocolClient.openStream("sync:")
        stream.use { s ->
            s.write(makeRequest(ID_STAT, path.toByteArray(Charsets.UTF_8)))
            val respId = String(s.readExact(4), Charsets.US_ASCII)
            if (respId != ID_STAT) return null
            val data = s.readExact(12)
            val buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
            val mode = buf.getInt()
            val size = buf.getInt().toLong() and 0xFFFFFFFFL
            val mtimeSec = buf.getInt().toLong() and 0xFFFFFFFFL
            if (mode == 0) return null
            return FileEntry(
                name = PathUtils.nameOf(path),
                path = PathUtils.normalize(path),
                isDirectory = (mode and S_IFMT) == S_IFDIR,
                sizeBytes = size,
                lastModifiedMillis = mtimeSec * 1000L,
                permissions = Formatters.posixModeToString(mode),
                isSymlink = (mode and S_IFMT) == S_IFLNK,
                providerSource = ProviderSource.ADB_SYNC
            )
        }
    }

    suspend fun listDirectory(path: String): Result<List<FileEntry>> {
        val normalized = PathUtils.normalize(path)
        val v2 = listDirectoryV2(normalized)
        if (v2.isSuccess) return v2
        return listDirectoryV1(normalized)
    }

    private suspend fun listDirectoryV2(path: String): Result<List<FileEntry>> = runCatching {
        val entries = mutableListOf<FileEntry>()
        protocolClient.openStream("sync:").use { s ->
            s.write(makeRequest(ID_LIS2, path.toByteArray(Charsets.UTF_8)))
            while (true) {
                val id = String(s.readExact(4), Charsets.US_ASCII)
                when (id) {
                    ID_DNT2 -> {
                        val header = s.readExact(68)
                        val buf = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
                        val error = buf.getInt()
                        buf.getLong() // dev
                        buf.getLong() // ino
                        val mode = buf.getInt()
                        buf.getInt() // nlink
                        buf.getInt() // uid
                        buf.getInt() // gid
                        val size = buf.getLong()
                        buf.getLong() // atime
                        val mtimeSec = buf.getLong()
                        buf.getLong() // ctime
                        val nameLen = buf.getInt()
                        val nameBytes = if (nameLen > 0) s.readExact(nameLen) else ByteArray(0)
                        val name = String(nameBytes, Charsets.UTF_8)
                        if (error == 0 && name != "." && name != ".." && name.isNotEmpty()) {
                            entries += FileEntry(
                                name = name,
                                path = PathUtils.join(path, name),
                                isDirectory = (mode and S_IFMT) == S_IFDIR,
                                sizeBytes = size,
                                lastModifiedMillis = mtimeSec * 1000L,
                                permissions = Formatters.posixModeToString(mode),
                                isSymlink = (mode and S_IFMT) == S_IFLNK,
                                providerSource = ProviderSource.ADB_SYNC
                            )
                        }
                    }
                    ID_DONE -> {
                        s.readExact(68)
                        break
                    }
                    ID_FAIL -> {
                        val len = readIntLE(s)
                        val msg = if (len in 1..8192) String(s.readExact(len), Charsets.UTF_8) else "Sync LIST failed"
                        throw IOException(msg)
                    }
                    else -> throw IOException("Unexpected sync response: $id")
                }
            }
        }
        entries
    }

    private suspend fun listDirectoryV1(path: String): Result<List<FileEntry>> = runCatching {
        val entries = mutableListOf<FileEntry>()
        protocolClient.openStream("sync:").use { s ->
            s.write(makeRequest(ID_LIST, path.toByteArray(Charsets.UTF_8)))
            while (true) {
                val id = String(s.readExact(4), Charsets.US_ASCII)
                when (id) {
                    ID_DENT -> {
                        val header = s.readExact(16)
                        val buf = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
                        val mode = buf.getInt()
                        val size = buf.getInt().toLong() and 0xFFFFFFFFL
                        val mtime = buf.getInt().toLong() and 0xFFFFFFFFL
                        val nameLen = buf.getInt()
                        val name = String(s.readExact(nameLen), Charsets.UTF_8)
                        if (name != "." && name != ".." && name.isNotEmpty()) {
                            entries += FileEntry(
                                name = name,
                                path = PathUtils.join(path, name),
                                isDirectory = (mode and S_IFMT) == S_IFDIR,
                                sizeBytes = size,
                                lastModifiedMillis = mtime * 1000L,
                                permissions = Formatters.posixModeToString(mode),
                                isSymlink = (mode and S_IFMT) == S_IFLNK,
                                providerSource = ProviderSource.ADB_SYNC
                            )
                        }
                    }
                    ID_DONE -> {
                        s.readExact(16)
                        break
                    }
                    ID_FAIL -> {
                        val len = readIntLE(s)
                        val msg = if (len in 1..8192) String(s.readExact(len), Charsets.UTF_8) else "Sync LIST failed"
                        throw IOException(msg)
                    }
                    else -> throw IOException("Unexpected sync v1 response: $id")
                }
            }
        }
        entries
    }

    suspend fun receiveFile(
        remotePath: String,
        output: OutputStream,
        onBytesCopied: suspend (Long) -> Unit,
        checkPausedOrCancelled: suspend () -> Unit
    ) {
        protocolClient.openStream("sync:").use { s ->
            s.write(makeRequest(ID_RECV, remotePath.toByteArray(Charsets.UTF_8)))
            var copied = 0L
            while (true) {
                checkPausedOrCancelled()
                val id = String(s.readExact(4), Charsets.US_ASCII)
                when (id) {
                    ID_DATA -> {
                        val len = readIntLE(s)
                        val chunk = s.readExact(len)
                        output.write(chunk)
                        copied += len
                        onBytesCopied(copied)
                    }
                    ID_DONE -> {
                        readIntLE(s)
                        output.flush()
                        break
                    }
                    ID_FAIL -> {
                        val len = readIntLE(s)
                        val msg = if (len in 1..8192) String(s.readExact(len), Charsets.UTF_8) else "ADB RECV failed"
                        throw IOException(msg)
                    }
                    else -> throw IOException("Unexpected sync RECV frame: $id")
                }
            }
        }
    }

    suspend fun sendFile(
        remotePath: String,
        input: InputStream,
        mode: Int = 0b110_100_100, // 0644
        mtimeSeconds: Long = System.currentTimeMillis() / 1000L,
        onBytesCopied: suspend (Long) -> Unit,
        checkPausedOrCancelled: suspend () -> Unit
    ) {
        protocolClient.openStream("sync:").use { s ->
            val spec = "$remotePath,$mode".toByteArray(Charsets.UTF_8)
            s.write(makeRequest(ID_SEND, spec))
            val buffer = ByteArray(CHUNK_SIZE)
            var copied = 0L
            while (true) {
                checkPausedOrCancelled()
                val read = input.read(buffer)
                if (read <= 0) break
                val dataHeader = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
                    .put(ID_DATA.toByteArray(Charsets.US_ASCII))
                    .putInt(read)
                    .array()
                s.write(dataHeader)
                s.write(buffer, 0, read)
                copied += read
                onBytesCopied(copied)
            }
            val doneFrame = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
                .put(ID_DONE.toByteArray(Charsets.US_ASCII))
                .putInt(mtimeSeconds.toInt())
                .array()
            s.write(doneFrame)

            val respId = String(s.readExact(4), Charsets.US_ASCII)
            when (respId) {
                ID_OKAY -> readIntLE(s)
                ID_FAIL -> {
                    val len = readIntLE(s)
                    val msg = if (len in 1..8192) String(s.readExact(len), Charsets.UTF_8) else "ADB SEND failed"
                    throw IOException(msg)
                }
                else -> throw IOException("Unexpected sync SEND response: $respId")
            }
        }
    }

    private fun makeRequest(id: String, payload: ByteArray): ByteArray {
        return ByteBuffer.allocate(8 + payload.size).order(ByteOrder.LITTLE_ENDIAN)
            .put(id.toByteArray(Charsets.US_ASCII))
            .putInt(payload.size)
            .put(payload)
            .array()
    }

    private suspend fun readIntLE(stream: AdbStream): Int {
        val bytes = stream.readExact(4)
        return ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).getInt()
    }
}
