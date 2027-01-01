@file:OptIn(UnstableApi::class)

package app.showtime.player.film

import android.content.ContentResolver
import android.content.Context
import android.content.res.AssetFileDescriptor
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.TransferListener
import app.showtime.core.device.DriveFiles
import app.showtime.core.device.volumeOf
import java.io.Closeable
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.IOException
import kotlin.math.min

/**
 * Reads a film for the player. Media3's own sources keep their file to themselves, and only the thread that reads may
 * close them. This one hands it to [DriveFiles], which shuts it from any thread the moment the drive goes, also in the
 * middle of a read. Then reading fails. It never looks like the end of the film, as the film would count as watched.
 *
 * What is cut is the file that is open, not the source: once the drive is back, the same source opens again.
 */
class DriveSource private constructor(private val context: Context, private val files: DriveFiles) : BaseDataSource(false) {
    private class Open(private val descriptor: AssetFileDescriptor) : Closeable {
        /** Set before the file is shut, as from then on its number can belong to another file. */
        @Volatile var cut = false
            private set
        val start = descriptor.startOffset
        val length = descriptor.length
        val stream = FileInputStream(descriptor.fileDescriptor)

        override fun close() {
            cut = true
            descriptor.close()
        }
    }

    private var uri: Uri? = null
    private var held: DriveFiles.Held<Open>? = null

    /** What is still to come, or [C.LENGTH_UNSET]. */
    private var left = 0L
    private var started = false

    override fun open(dataSpec: DataSpec): Long {
        uri = dataSpec.uri
        transferInitializing(dataSpec)
        try {
            val file = files.open(volumeOf(dataSpec.uri)) { Open(descriptorOf(dataSpec.uri)) }.also { held = it }.file
            left = moveTo(dataSpec.position, file)
            if (file.cut) throw IOException(CUT)
        } catch (e: DataSourceException) {
            throw e
        } catch (e: FileNotFoundException) {
            val refused = "EACCES" in e.message.orEmpty()
            throw DataSourceException(
                e, if (refused) PlaybackException.ERROR_CODE_IO_NO_PERMISSION else PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND,
            )
        } catch (e: IOException) {
            throw DataSourceException(e, PlaybackException.ERROR_CODE_IO_UNSPECIFIED)
        }
        if (dataSpec.length != C.LENGTH_UNSET.toLong()) {
            left = if (left == C.LENGTH_UNSET.toLong()) dataSpec.length else min(left, dataSpec.length)
        }
        started = true
        transferStarted(dataSpec)
        return if (dataSpec.length != C.LENGTH_UNSET.toLong()) dataSpec.length else left
    }

    private fun descriptorOf(uri: Uri): AssetFileDescriptor {
        if (uri.scheme != ContentResolver.SCHEME_CONTENT) {
            val file = ParcelFileDescriptor.open(File(uri.path.orEmpty()), ParcelFileDescriptor.MODE_READ_ONLY)
            return AssetFileDescriptor(file, 0, AssetFileDescriptor.UNKNOWN_LENGTH)
        }
        // The film as it is, and not made over into a kind that Android thinks we know.
        val asIs = Bundle().apply { putBoolean(MediaStore.EXTRA_ACCEPT_ORIGINAL_MEDIA_FORMAT, true) }
        return context.contentResolver.openTypedAssetFileDescriptor(uri, "*/*", asIs) ?: throw FileNotFoundException("Nothing at $uri")
    }

    /** How much there is from [position] on. */
    private fun moveTo(position: Long, file: Open): Long {
        // A jump past the end works, and the first read would then say that the film is over.
        if (file.length != AssetFileDescriptor.UNKNOWN_LENGTH && position > file.length) outOfRange()
        val to = file.start + position
        // Not every pipe takes even a jump of nothing.
        if (to > 0 && file.stream.skip(to) != to) outOfRange()
        val left = if (file.length != AssetFileDescriptor.UNKNOWN_LENGTH) {
            file.length - position
        } else {
            // What comes through a pipe says 0.
            val size = file.stream.channel.size()
            if (size == 0L) return C.LENGTH_UNSET.toLong()
            size - file.start - position
        }
        if (left < 0) outOfRange()
        return left
    }

    private fun outOfRange(): Nothing = throw DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (left == 0L) return C.RESULT_END_OF_INPUT
        val file = held?.file ?: throw DataSourceException(IOException("Not open"), PlaybackException.ERROR_CODE_IO_UNSPECIFIED)
        val most = if (left == C.LENGTH_UNSET.toLong()) length else min(left, length.toLong()).toInt()
        val got = try {
            if (file.cut) throw IOException(CUT)
            // Whatever came in while it was shut is not to be believed, least of all an end.
            file.stream.read(buffer, offset, most).also { if (file.cut) throw IOException(CUT) }
        } catch (e: IOException) {
            throw DataSourceException(e, PlaybackException.ERROR_CODE_IO_UNSPECIFIED)
        }
        if (got < 0) return C.RESULT_END_OF_INPUT
        if (left != C.LENGTH_UNSET.toLong()) left -= got
        bytesTransferred(got)
        return got
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        uri = null
        val old = held
        held = null
        left = 0
        old?.close()
        if (started) {
            started = false
            transferEnded()
        }
    }

    /** Media3 opens whatever is no file, such as something inside the app. */
    class Factory(private val context: Context, private val files: DriveFiles) : DataSource.Factory {
        override fun createDataSource(): DataSource = Either(DriveSource(context, files), DefaultDataSource(context, false))
    }

    private class Either(private val drive: DataSource, private val other: DataSource) : DataSource {
        private var now: DataSource? = null

        override fun addTransferListener(transferListener: TransferListener) {
            drive.addTransferListener(transferListener)
            other.addTransferListener(transferListener)
        }

        override fun open(dataSpec: DataSpec): Long {
            val uri = dataSpec.uri
            val isFile = uri.scheme.isNullOrEmpty() || uri.scheme == ContentResolver.SCHEME_FILE
            val isOnDrive = uri.scheme == ContentResolver.SCHEME_CONTENT || isFile && !uri.path.orEmpty().startsWith("/android_asset/")
            return (if (isOnDrive) drive else other).also { now = it }.open(dataSpec)
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int) =
            (now ?: throw IOException("Not open")).read(buffer, offset, length)

        override fun getUri(): Uri? = now?.uri
        override fun getResponseHeaders(): Map<String, List<String>> = now?.responseHeaders.orEmpty()
        override fun close() {
            now?.close()
            now = null
        }
    }

    private companion object {
        const val CUT = "The drive is going out"
    }
}
