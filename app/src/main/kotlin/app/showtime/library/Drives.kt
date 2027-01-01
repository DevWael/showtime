package app.showtime.library

import android.app.usage.StorageStatsManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.os.SystemClock
import android.os.storage.StorageManager
import android.os.storage.StorageVolume
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import app.showtime.core.model.VolumeKind
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException
import java.util.Locale

/** The unit's own storage, as MediaStore calls it. Every other drive goes by its lower case uuid. */
const val BUILT_IN = MediaStore.VOLUME_EXTERNAL_PRIMARY

/** A drive that is in right now. [since] is when this app first saw it in, on the clock since start-up. */
data class Drive(
    val id: String,
    val kind: VolumeKind,
    val storage: StorageVolume,
    val totalBytes: Long,
    val usedBytes: Long,
    val since: Long,
)

private val usbWords = Regex("usb|(^|[^a-z])otg|u盘|u盤|優盤|优盘|(flash|thumb|pen)[ _-]?drive", RegexOption.IGNORE_CASE)
private val sdWords = Regex("(^|[^a-z])(ext(ernal)?_?|micro|mini)?sd([^a-z]|card|hc|xc|$)|tf ?card|存储卡|記憶卡", RegexOption.IGNORE_CASE)

/**
 * USB or SD card? Android does not say, so this reads the signs, the surest first.
 *
 * @param description Android's own words, such as "SD card" or "SanDisk USB drive", or the name the owner gave it.
 * @param path where it is, such as /storage/usbotg. Often only a number.
 * @param usbStorageAttached a mass storage device hangs on a USB port. Null when the unit cannot tell.
 * @param before what it was taken for while it has been in. A guess must not change because another drive comes in.
 */
fun volumeKind(
    primary: Boolean,
    description: String?,
    path: String?,
    usbStorageAttached: Boolean?,
    before: VolumeKind? = null,
): VolumeKind {
    if (primary) return VolumeKind.TABLET
    for (sign in listOfNotNull(description, path)) {
        if (usbWords.containsMatchIn(sign)) return VolumeKind.USB
        if (sdWords.containsMatchIn(sign)) return VolumeKind.SD
    }
    // Head units have USB sockets more often than card slots.
    return before ?: if (usbStorageAttached == false) VolumeKind.SD else VolumeKind.USB
}

/** Watches drives come and go. [onLeaving] is called at the first sign that one goes, on a background thread. */
class Drives(
    private val context: Context,
    private val scope: CoroutineScope,
    private val now: () -> Long = SystemClock::elapsedRealtime,
    private val onLeaving: (String) -> Unit = {},
    private val io: CoroutineDispatcher = Dispatchers.IO,
    /** How large a drive is and how much of it is used. Asks the drive itself, so it can take for ever. */
    private val space: (StorageVolume) -> Pair<Long, Long> = { context.spaceOn(it) },
    private val onSystemScan: (id: String?, finished: Boolean) -> Unit = { _, _ -> },
) {
    private val storage = context.getSystemService(StorageManager::class.java)
    private val usb = context.getSystemService(UsbManager::class.java)
    private val state = MutableStateFlow<List<Drive>?>(null)

    /** Null until the first look. */
    val mounted: StateFlow<List<Drive>?> = state

    /**
     * For the marks below only. Nothing that asks the system or a drive happens while it is held: a drive on its way
     * out can keep such a question waiting for a long time.
     */
    private val lock = Any()

    // Drives Android has told us to let go of, and until when to believe that over the list, which can lag behind.
    private val leaving = HashMap<String, Long>()
    private val systemScanned = HashSet<String>()
    private val systemScanning = HashSet<String>()
    private var changes = 0

    /** What Android tells us, in the order it came. */
    private val news = io.limitedParallelism(1)
    private val looks = Channel<Unit>(Channel.CONFLATED)

    /** True when Android has read this drive to the end since it came in. */
    fun systemHasRead(id: String) = synchronized(lock) { id in systemScanned }
    fun systemIsReading(id: String) = synchronized(lock) { id in systemScanning }

    /** Asks Android this moment, as the list can be a little old. */
    fun isInNow(id: String): Boolean = synchronized(lock) { id !in leaving } && try {
        storage.storageVolumes.any { it.volumeId == id && it.isIn }
    } catch (_: RuntimeException) {
        false
    }

    /** Nothing on it can be deleted. */
    fun isReadOnly(id: String): Boolean = try {
        storage.storageVolumes.any { it.volumeId == id && it.state == Environment.MEDIA_MOUNTED_READ_ONLY }
    } catch (_: RuntimeException) {
        false
    }

    fun start() {
        val comeAndGo = IntentFilter().apply {
            for (action in listOf(
                Intent.ACTION_MEDIA_MOUNTED, Intent.ACTION_MEDIA_UNMOUNTED, Intent.ACTION_MEDIA_EJECT,
                Intent.ACTION_MEDIA_REMOVED, Intent.ACTION_MEDIA_BAD_REMOVAL, Intent.ACTION_MEDIA_SHARED,
                Intent.ACTION_MEDIA_UNMOUNTABLE,
            )) addAction(action)
            addDataScheme("file")
        }
        val scanner = IntentFilter().apply {
            addAction(Intent.ACTION_MEDIA_SCANNER_STARTED)
            addAction(Intent.ACTION_MEDIA_SCANNER_FINISHED)
            addDataScheme("file")
        }
        // Android mounts some USB drives only for apps it trusts and then tells nobody. The plug itself is a sign.
        val plug = IntentFilter().apply {
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }
        // Open to other apps: the scanner's words come from the media provider, which is an app like any other, and some
        // units have a storage service of their own. Nobody else can send these, Android protects the names.
        for (filter in listOf(comeAndGo, scanner, plug)) {
            ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
        }
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                storage.registerStorageVolumeCallback({ scope.launch(news) { it.run() } }, Callback())
            } catch (_: RuntimeException) {
                // A unit without it still has the broadcasts.
            }
        }
        scope.launch(io) { for (x in looks) look() }
        refresh()
    }

    @androidx.annotation.RequiresApi(30)
    private inner class Callback : StorageManager.StorageVolumeCallback() {
        override fun onStateChanged(volume: StorageVolume) {
            val id = volume.volumeId
            if (id != null) if (volume.isIn) cameBack(id) else if (known(id)) letGo(id)
            refresh()
        }
    }

    /** On the main thread, which must not wait for anything here. */
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                UsbManager.ACTION_USB_DEVICE_ATTACHED -> lookFor(MOUNTING_TAKES_MS)
                UsbManager.ACTION_USB_DEVICE_DETACHED -> lookFor(listOf(0L, 1_000L))
                else -> scope.launch(news) { heard(intent.action, intent.volumeId()) }
            }
        }
    }

    private fun heard(action: String?, id: String?) {
        when (action) {
            Intent.ACTION_MEDIA_SCANNER_STARTED -> systemScan(id, finished = false)
            Intent.ACTION_MEDIA_SCANNER_FINISHED -> systemScan(id, finished = true)
            Intent.ACTION_MEDIA_MOUNTED -> if (id != null) cameBack(id)
            else -> if (id != null) letGo(id)
        }
        if (action != Intent.ACTION_MEDIA_SCANNER_STARTED && action != Intent.ACTION_MEDIA_SCANNER_FINISHED) refresh()
    }

    private fun systemScan(id: String?, finished: Boolean) {
        if (id != null) synchronized(lock) {
            if (finished) {
                systemScanning -= id
                systemScanned += id
            } else {
                systemScanning += id
            }
        }
        onSystemScan(id, finished)
    }

    private fun cameBack(id: String) = synchronized(lock) {
        leaving -= id
        changes++
    }

    private fun letGo(id: String) {
        if (id == BUILT_IN) return
        synchronized(lock) {
            leaving[id] = now() + BELIEVE_MS
            systemScanned -= id
            systemScanning -= id
            changes++
            state.value = state.value?.filter { it.id != id }
        }
        // Shutting files can take a while. Nothing else waits for it.
        scope.launch(io) { onLeaving(id) }
        // If it stayed after all, find it again.
        lookFor(listOf(BELIEVE_MS + 500))
    }

    private fun known(id: String) = state.value.orEmpty().any { it.id == id }

    private fun lookFor(afterMs: List<Long>) {
        for (ms in afterMs) scope.launch(io) {
            delay(ms)
            refresh()
        }
    }

    fun refresh() {
        looks.trySend(Unit)
    }

    private fun look() {
        val (then, away) = synchronized(lock) {
            leaving.entries.removeIf { it.value <= now() }
            changes to leaving.keys.toSet()
        }
        val before = state.value.orEmpty().associateBy { it.id }
        val found = try {
            storage.storageVolumes.filter { it.isIn && it.volumeId != null && it.volumeId !in away }.distinctBy { it.volumeId }
        } catch (_: RuntimeException) {
            return
        }
        // Some leave without a word.
        val gone = before.keys - found.mapNotNull { it.volumeId }.toSet()
        synchronized(lock) {
            systemScanned -= gone
            systemScanning -= gone
        }
        gone.forEach { scope.launch(io) { onLeaving(it) } }
        val attached by lazy { usbStorageAttached() }
        val drives = found.map { v ->
            val id = v.volumeId!!
            val (total, used) = space(v)
            Drive(
                id, volumeKind(v.isPrimary, v.getDescription(context), v.root()?.path, attached, before[id]?.kind),
                v, total, used, before[id]?.since ?: now(),
            )
        }
        // While we were asking, something came or went. Then this is old already.
        synchronized(lock) { if (then == changes) state.value = drives else refresh() }
    }

    private fun usbStorageAttached(): Boolean? = try {
        if (!context.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_USB_HOST)) null else {
            usb?.deviceList?.values?.any { device ->
                (0 until device.interfaceCount)
                    .any { device.getInterface(it).interfaceClass == UsbConstants.USB_CLASS_MASS_STORAGE }
            }
        }
    } catch (_: RuntimeException) {
        null
    }

    private companion object {
        const val BELIEVE_MS = 8_000L
        val MOUNTING_TAKES_MS = listOf(1_500L, 4_000L, 8_000L, 15_000L)
    }
}

internal val StorageVolume.isIn: Boolean
    get() = state == Environment.MEDIA_MOUNTED || state == Environment.MEDIA_MOUNTED_READ_ONLY

internal val StorageVolume.volumeId: String? get() = if (isPrimary) BUILT_IN else uuid?.lowercase(Locale.US)

internal fun StorageVolume.root(): File? = when {
    Build.VERSION.SDK_INT >= 30 -> directory
    isPrimary -> @Suppress("DEPRECATION") Environment.getExternalStorageDirectory()
    else -> uuid?.let { File("/storage/$it") }
}

private fun Context.spaceOn(v: StorageVolume): Pair<Long, Long> {
    val stats = getSystemService(StorageStatsManager::class.java)
    val uuid = when {
        v.isPrimary && v.isEmulated -> StorageManager.UUID_DEFAULT
        Build.VERSION.SDK_INT >= 31 -> v.storageUuid
        else -> null
    }
    if (uuid != null && stats != null) {
        try {
            val total = stats.getTotalBytes(uuid)
            return total to (total - stats.getFreeBytes(uuid)).coerceAtLeast(0)
        } catch (_: IOException) {
            // Not for this drive.
        } catch (_: RuntimeException) {
        }
    }
    return try {
        StatFs((v.root() ?: return 0L to 0L).path).let { it.totalBytes to it.totalBytes - it.availableBytes }
    } catch (_: RuntimeException) {
        0L to 0L
    }
}

/** Which drive a broadcast is about: from the drive it carries, or from its path, "/storage/1234-ABCD". */
private fun Intent.volumeId(): String? {
    IntentCompat.getParcelableExtra(this, StorageVolume.EXTRA_STORAGE_VOLUME, StorageVolume::class.java)
        ?.let { return it.volumeId }
    val path = data?.path?.trimEnd('/') ?: return null
    return if (path.startsWith("/storage/emulated")) BUILT_IN else path.substringAfterLast('/').lowercase(Locale.US)
}
