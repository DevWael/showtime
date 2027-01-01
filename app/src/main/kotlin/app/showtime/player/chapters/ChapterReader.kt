package app.showtime.player.chapters

import android.content.Context
import android.net.Uri
import app.showtime.core.device.openUri
import app.showtime.player.film.OpenFiles
import java.io.FileInputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/** Reads the chapters of an mkv or webm file in the background. Every other kind comes with what Media3 finds. */
class ChapterReader(
    private val context: Context,
    private val files: OpenFiles = OpenFiles(context),
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    suspend fun read(uri: String): List<Chapter> = withContext(io) {
        try {
            files.counting {
                files.onDrives.openUri(context.contentResolver, Uri.parse(uri)).whole { file ->
                    FileInputStream(file.fileDescriptor).use { stream ->
                        MatroskaChapters(ChannelBytes(stream.channel)) { isActive }.read()
                    }
                }
            }
        } catch (_: IOException) {
            emptyList()
        } catch (_: SecurityException) {
            emptyList()
        } catch (_: IllegalArgumentException) {
            emptyList()
        }
    }
}

private class ChannelBytes(private val channel: FileChannel) : Bytes {
    override val length = channel.size()

    override fun read(at: Long, into: ByteArray): Int {
        val buffer = ByteBuffer.wrap(into)
        while (buffer.hasRemaining()) {
            if (channel.read(buffer, at + buffer.position()) < 0) break
        }
        return buffer.position()
    }
}
