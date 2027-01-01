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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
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
    private val onSystemScan: (finished: Boolean) -> Unit = {},
) {
    private val storage = context.getSystemService(StorageManager::class.java)
    private val usb = context.getSystemService(UsbManager::class.java)
    private val state = MutableStateFlow<List<Drive>?>(null)

    /** Null until the first look. */
    val mounted: StateFlow<List<Drive>?> = state

    // Drives Android has told us to let go of, and until when to believe that over the list, which can lag behind.
    private val leaving = HashMap<String, Long>()
    private val systemScanned = HashSet<String>()
    private val systemScanning = HashSet<String>()
    private var later: Job? = null

    /** True when Android has read this drive to the end since it came in. */
    fun systemHasRead(id: String) = synchronized(this) { id in systemScanned }
    fun systemIsReading(id: String) = synchronized(this) { id in systemScanning }

    fun start() {
        val comeAndGo = IntentFilter().apply {
            for (action in listOf(
                Intent.ACTION_MEDIA_MOUNTED, Intent.ACTION_MEDIA_UNMOUNTED, Intent.ACTION_MEDIA_EJECT,
                Intent.ACTION_MEDIA_REMOVED, Intent.ACTION_MEDIA_BAD_REMOVAL, Intent.ACTION_MEDIA_SHARED,
                Intent.ACTION_MEDIA_UNMOUNTABLE,
            )) addAction(action)
            addDataScheme("file")
        }
        ContextCompat.registerReceiver(context, receiver, comeAndGo, ContextCompat.RECEIVER_NOT_EXPORTED)
        // These come from the media provider, which is an app like any other, so the receiver has to be open to apps.
        // Nobody else can send them: Android protects the names.
        val scanner = IntentFilter().apply {
            addAction(Intent.ACTION_MEDIA_SCANNER_STARTED)
            addAction(Intent.ACTION_MEDIA_SCANNER_FINISHED)
            addDataScheme("file")
        }
        ContextCompat.registerReceiver(context, receiver, scanner, ContextCompat.RECEIVER_EXPORTED)
        // Android mounts some USB drives only for apps it trusts and then tells nobody. The plug itself is a sign.
        val plug = IntentFilter().apply {
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }
        ContextCompat.registerReceiver(context, receiver, plug, ContextCompat.RECEIVER_NOT_EXPORTED)
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                storage.registerStorageVolumeCallback({ scope.launch(Dispatchers.IO) { it.run() } }, Callback())
            } catch (_: RuntimeException) {
                // A unit without it still has the broadcasts.
            }
        }
        refresh()
    }

    @androidx.annotation.RequiresApi(30)
    private inner class Callback : StorageManager.StorageVolumeCallback() {
        override fun onStateChanged(volume: StorageVolume) {
            val id = volume.volumeId
            if (id != null) if (volume.isIn) synchronized(this@Drives) { leaving -= id } else if (known(id)) letGo(id)
            look()
        }
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val id = intent.volumeId()
            when (intent.action) {
                Intent.ACTION_MEDIA_SCANNER_STARTED -> systemScan(id, finished = false)
                Intent.ACTION_MEDIA_SCANNER_FINISHED -> systemScan(id, finished = true)
                Intent.ACTION_MEDIA_MOUNTED -> {
                    if (id != null) synchronized(this@Drives) { leaving -= id }
                    refresh()
                }
                UsbManager.ACTION_USB_DEVICE_ATTACHED -> lookFor(MOUNTING_TAKES_MS)
                UsbManager.ACTION_USB_DEVICE_DETACHED -> lookFor(listOf(0L, 1_000L))
                else -> scope.launch(Dispatchers.IO) {
                    if (id != null) letGo(id)
                    look()
                }
            }
        }
    }

    private fun systemScan(id: String?, finished: Boolean) {
        if (id != null) synchronized(this) {
            if (finished) {
                systemScanning -= id
                systemScanned += id
            } else {
                systemScanning += id
            }
        }
        onSystemScan(finished)
    }

    private fun letGo(id: String) {
        if (id == BUILT_IN) return
        synchronized(this) {
            leaving[id] = now() + BELIEVE_MS
            systemScanned -= id
            systemScanning -= id
        }
        onLeaving(id)
        // If it stayed after all, find it again.
        lookFor(listOf(BELIEVE_MS + 500))
    }

    private fun known(id: String) = state.value.orEmpty().any { it.id == id }

    private fun lookFor(afterMs: List<Long>) {
        later?.cancel()
        later = scope.launch(Dispatchers.IO) {
            var waited = 0L
            for (at in afterMs) {
                delay(at - waited)
                waited = at
                look()
            }
        }
    }

    fun refresh() {
        scope.launch(Dispatchers.IO) { look() }
    }

    @Synchronized
    private fun look() {
        val before = state.value.orEmpty().associateBy { it.id }
        leaving.entries.removeIf { it.value <= now() }
        val attached by lazy { usbStorageAttached() }
        val found = try {
            storage.storageVolumes
        } catch (_: RuntimeException) {
            return
        }
        val drives = found.filter { it.isIn }.mapNotNull { v ->
            val id = v.volumeId ?: return@mapNotNull null
            if (id in leaving) return@mapNotNull null
            val root = v.root()
            val (total, used) = space(v, root)
            Drive(
                id, volumeKind(v.isPrimary, v.getDescription(context), root?.path, attached, before[id]?.kind),
                v, total, used, before[id]?.since ?: now(),
            )
        }.distinctBy { it.id }
        // Some leave without a word.
        (before.keys - drives.map { it.id }.toSet()).forEach { id ->
            systemScanned -= id
            systemScanning -= id
            onLeaving(id)
        }
        state.value = drives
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

    private fun space(v: StorageVolume, root: File?): Pair<Long, Long> {
        val stats = context.getSystemService(StorageStatsManager::class.java)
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
            StatFs((root ?: return 0L to 0L).path).let { it.totalBytes to it.totalBytes - it.availableBytes }
        } catch (_: RuntimeException) {
            0L to 0L
        }
    }

    private companion object {
        const val BELIEVE_MS = 8_000L
        val MOUNTING_TAKES_MS = listOf(1_500L, 4_000L, 8_000L, 15_000L)
    }
}

internal val StorageVolume.isIn: Boolean
    get() = state == Environment.MEDIA_MOUNTED || state == Environment.MEDIA_MOUNTED_READ_ONLY

internal val StorageVolume.volumeId: String? get() = if (isPrimary) BUILT_IN else uuid?.lowercase(Locale.US)

private fun StorageVolume.root(): File? = when {
    Build.VERSION.SDK_INT >= 30 -> directory
    isPrimary -> @Suppress("DEPRECATION") Environment.getExternalStorageDirectory()
    else -> uuid?.let { File("/storage/$it") }
}

/** Which drive a broadcast is about: from the drive it carries, or from its path, "/storage/1234-ABCD". */
private fun Intent.volumeId(): String? {
    IntentCompat.getParcelableExtra(this, StorageVolume.EXTRA_STORAGE_VOLUME, StorageVolume::class.java)
        ?.let { return it.volumeId }
    val path = data?.path?.trimEnd('/') ?: return null
    return if (path.startsWith("/storage/emulated")) BUILT_IN else path.substringAfterLast('/').lowercase(Locale.US)
}
