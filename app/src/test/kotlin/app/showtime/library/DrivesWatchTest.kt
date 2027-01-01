package app.showtime.library

import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.usb.UsbConfiguration
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.net.Uri
import android.os.Environment
import android.os.Looper
import android.os.Parcel
import android.os.Parcelable
import android.os.Process
import android.os.storage.StorageManager
import android.os.storage.StorageVolume
import androidx.test.core.app.ApplicationProvider
import app.showtime.core.device.DriveFiles
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.StorageVolumeBuilder
import org.robolectric.util.ReflectionHelpers
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

private const val USB = "1234-ABCD"
private const val ID = "1234-abcd"

/** Drives coming and going, on a clock the test moves. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [29, 30, 36])
class DrivesWatchTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val manager = app.getSystemService(StorageManager::class.java)
    private val left = CopyOnWriteArrayList<String>()
    private val files = DriveFiles()

    /** Runs while a look asks the drive how full it is. */
    private var onSpace: () -> Unit = {}

    private fun volume(state: String = Environment.MEDIA_MOUNTED, uuid: String = USB, name: String = "USB drive"): StorageVolume =
        StorageVolumeBuilder(uuid, File("/storage/$uuid"), name, Process.myUserHandle(), state)
            .setIsPrimary(false).setIsEmulated(false).setIsRemovable(true).setFsUuid(uuid).build()

    private fun listed(vararg volumes: StorageVolume) {
        shadowOf(manager).resetStorageVolumeList()
        volumes.forEach(shadowOf(manager)::addStorageVolume)
    }

    private fun send(intent: Intent) {
        app.sendBroadcast(intent)
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun media(action: String) = send(Intent(action, Uri.parse("file:///storage/$USB")))

    private fun TestScope.drives(): Drives {
        val io = StandardTestDispatcher(testScheduler)
        return Drives(app, backgroundScope, { currentTime }, { left += it }, io, { onSpace(); 0L to 0L }, files = files, signs = Looper.getMainLooper(), aside = Runnable::run)
            .also { it.start(); runCurrent() }
    }

    private val Drives.ids get() = mounted.value.orEmpty().map { it.id }

    @Test
    fun aDriveThatGoesWithoutAWordIsMissed() = runTest {
        listed(volume())
        val drives = drives()
        media(Intent.ACTION_MEDIA_SCANNER_FINISHED)
        runCurrent()
        assertEquals(listOf(ID), drives.ids)
        assertTrue(drives.systemHasRead(ID))
        listed()
        drives.refresh()
        runCurrent()
        assertEquals(emptyList<String>(), drives.ids)
        assertEquals("its files have to be shut", listOf(ID), left)
        assertEquals("the next time it is read anew", false, drives.systemHasRead(ID))
    }

    @Test
    fun aPlugIsFollowedByLooksUntilTheDriveIsThere() = runTest {
        listed()
        val drives = drives()
        send(Intent(UsbManager.ACTION_USB_DEVICE_ATTACHED))
        runCurrent()
        // Mounting takes its time, and nobody tells us when it is done.
        advanceTimeBy(6_000)
        listed(volume())
        advanceTimeBy(1_900)
        assertEquals(emptyList<String>(), drives.ids)
        advanceTimeBy(200)
        runCurrent()
        assertEquals(listOf(ID), drives.ids)

        listed()
        send(Intent(UsbManager.ACTION_USB_DEVICE_DETACHED))
        runCurrent()
        assertEquals(emptyList<String>(), drives.ids)
        assertEquals(listOf(ID), left)
    }

    @Test
    fun aDriveThatStayedAfterAllIsFoundAgain() = runTest {
        listed(volume())
        val drives = drives()
        media(Intent.ACTION_MEDIA_EJECT)
        runCurrent()
        assertEquals("let go at the first sign", listOf(ID), left)
        assertEquals(emptyList<String>(), drives.ids)
        // The list lags behind. It is not believed yet.
        advanceTimeBy(5_000)
        drives.refresh()
        runCurrent()
        assertEquals(emptyList<String>(), drives.ids)
        // Another stick in the meantime takes nothing away from this one.
        send(Intent(UsbManager.ACTION_USB_DEVICE_DETACHED))
        advanceTimeBy(4_000)
        runCurrent()
        assertEquals("nobody else said anything", listOf(ID), drives.ids)
    }

    @Test
    @Config(sdk = [30, 36])
    fun androidsOwnCallbackIsHeard() = runTest {
        listed()
        val drives = drives()
        fun callback(volume: StorageVolume) {
            val all = ReflectionHelpers.getField<List<Any>>(manager, "mDelegates")
            val ours = all.map { ReflectionHelpers.getField<StorageManager.StorageVolumeCallback?>(it, "mCallback") to it }
                .last { it.first?.javaClass?.name.orEmpty().startsWith("app.showtime") }
            ReflectionHelpers.getField<java.util.concurrent.Executor>(ours.second, "mExecutor").execute { ours.first!!.onStateChanged(volume) }
            shadowOf(Looper.getMainLooper()).idle()
            runCurrent()
        }
        listed(volume())
        callback(volume())
        assertEquals(listOf(ID), drives.ids)
        // The list still has it.
        callback(volume(Environment.MEDIA_EJECTING))
        assertEquals(emptyList<String>(), drives.ids)
        assertEquals(listOf(ID), left)
        callback(volume())
        assertEquals(listOf(ID), drives.ids)
    }

    /** A stick on its way out answers no question. That holds up neither the main thread nor the shutting of files. */
    @Test
    fun aDyingDriveHoldsUpNobody() {
        listed(volume())
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val asked = CountDownLatch(2)
        val answer = CountDownLatch(1)
        val shut = CountDownLatch(1)
        var hang = false
        val drives = Drives(app, scope, files = files, onLeaving = { shut.countDown() }, space = {
            asked.countDown()
            if (hang) answer.await()
            0L to 0L
        })
        try {
            drives.start()
            val end = System.nanoTime() + 5_000_000_000
            while (drives.mounted.value == null && System.nanoTime() < end) Thread.sleep(5)
            hang = true
            drives.refresh()
            assertTrue("a look that hangs", asked.await(5, TimeUnit.SECONDS))
            // On this thread, which is the main one here.
            val said = CountDownLatch(1)
            val guard = Thread { if (!said.await(3, TimeUnit.SECONDS)) answer.countDown() }.apply { start() }
            media(Intent.ACTION_MEDIA_MOUNTED)
            media(Intent.ACTION_MEDIA_EJECT)
            drives.systemIsReading(ID)
            val stillHanging = answer.count == 1L
            said.countDown()
            guard.join()
            assertTrue("the main thread was not held", stillHanging)
            assertTrue("files are shut at once", shut.await(2, TimeUnit.SECONDS))
            assertEquals(1, answer.count)
            assertEquals(emptyList<Drive>(), drives.mounted.value)
        } finally {
            answer.countDown()
            scope.cancel()
        }
    }

    // ---- Files first

    private fun opens(volume: String = ID) = try {
        files.open(volume) { Closeable { } }.close()
        true
    } catch (_: IOException) {
        false
    }

    private fun until(what: String, done: () -> Boolean) {
        val end = System.nanoTime() + 5_000_000_000
        while (!done()) {
            assertTrue("Waited in vain: $what", System.nanoTime() < end)
            Thread.sleep(2)
        }
    }

    /** With its own thread for signs, as in the app. */
    private fun real(
        io: CoroutineDispatcher = Dispatchers.IO, aside: Executor = Executor { Thread(it).start() }, space: () -> Unit = {},
        block: (Drives, CoroutineScope) -> Unit,
    ) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val drives = Drives(app, scope, onLeaving = { left += it }, io = io, space = { space(); 0L to 0L }, files = files, aside = aside)
            drives.start()
            until("the first look") { drives.mounted.value != null }
            block(drives, scope)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun filesAreShutWithTheMainThreadAndAllBackgroundWorkHeldUp() {
        listed(volume())
        val busy = Executors.newSingleThreadExecutor()
        val goOn = CountDownLatch(1)
        try {
            real(io = busy.asCoroutineDispatcher()) { drives, _ ->
                val shut = CountDownLatch(1)
                files.open(ID) { Closeable { shut.countDown() } }
                busy.execute { goOn.await() }
                // This is the main thread, and it does nothing but wait.
                app.sendBroadcast(Intent(Intent.ACTION_MEDIA_EJECT, Uri.parse("file:///storage/$USB")))
                assertTrue(shut.await(3, TimeUnit.SECONDS))
                until("off the list") { drives.ids.isEmpty() }
                assertEquals("nobody else has had a turn", emptyList<String>(), left)
                assertEquals(setOf(ID), files.going.value)
            }
        } finally {
            goOn.countDown()
            busy.shutdown()
        }
    }

    /** Whoever watches the list, such as the one who writes it down, hears of it when the files are shut. */
    private fun theListComesAfterTheFiles(second: (Drives) -> Unit, go: () -> Unit) {
        usbDevice(attached = true)
        real { drives, scope ->
            val open = AtomicInteger(4)
            val stillOpen = CopyOnWriteArrayList<Int>()
            scope.launch(Dispatchers.Unconfined) { drives.mounted.filterNotNull().collect { if (it.isEmpty()) stillOpen += open.get() } }
            repeat(4) { files.open(ID) { Closeable { Thread.sleep(100); open.decrementAndGet() } } }
            go()
            until("the sign") { files.going.value.isNotEmpty() }
            second(drives)
            until("off the list") { stillOpen.isNotEmpty() }
            assertEquals(listOf(0), stillOpen.distinct())
        }
    }

    @Test
    fun theListChangesOnlyWhenTheFilesAreShut() {
        listed(volume())
        theListComesAfterTheFiles({ it.refresh() }) { media(Intent.ACTION_MEDIA_EJECT) }
    }

    @Test
    fun alsoWhenTwoSignsComeOnTwoThreads() {
        listed(volume())
        theListComesAfterTheFiles({ repeat(3) { media(Intent.ACTION_MEDIA_UNMOUNTED) } }) {
            send(Intent(UsbManager.ACTION_USB_DEVICE_DETACHED).putExtra(UsbManager.EXTRA_DEVICE, usbDevice(attached = false)))
        }
    }

    @Test
    fun alsoWhenItWentWithoutAWord() {
        listed(volume())
        real { d, scope ->
            val shut = CountDownLatch(1)
            val seen = CopyOnWriteArrayList<Long>()
            scope.launch(Dispatchers.Unconfined) { d.mounted.filterNotNull().collect { if (it.isEmpty()) seen += shut.count } }
            files.open(ID) { Closeable { Thread.sleep(100); shut.countDown() } }
            listed()
            d.refresh()
            until("off the list") { seen.isNotEmpty() }
            assertEquals(listOf(0L), seen.distinct())
        }
    }

    @Test
    fun aFileThatHangsHoldsUpTheListForAMomentOnly() {
        listed(volume())
        val never = CountDownLatch(1)
        try {
            real { drives, _ ->
                files.open(ID) { Closeable { never.await() } }
                media(Intent.ACTION_MEDIA_EJECT)
                until("off the list") { drives.ids.isEmpty() }
            }
        } finally {
            never.countDown()
        }
    }

    @Test
    fun anOldListOpensNothingAgain() = runTest {
        listed(volume())
        val drives = drives()
        assertTrue(opens())
        // The sign comes while a look is under way, which still found the drive in.
        onSpace = {
            onSpace = {}
            media(Intent.ACTION_MEDIA_EJECT)
        }
        drives.refresh()
        runCurrent()
        assertEquals(emptyList<String>(), drives.ids)
        assertEquals(false, opens())
        // And Android's own list lags behind.
        advanceTimeBy(5_000)
        drives.refresh()
        runCurrent()
        assertEquals(false, opens())
        // It stayed after all.
        advanceTimeBy(4_000)
        runCurrent()
        assertEquals(listOf(ID), drives.ids)
        assertTrue(opens())
        assertEquals(emptySet<String>(), files.going.value)
    }

    @Test
    fun backInItOpensOnlyWhenALookHasFoundIt() = runTest {
        listed(volume())
        val drives = drives()
        media(Intent.ACTION_MEDIA_EJECT)
        listed()
        runCurrent()
        media(Intent.ACTION_MEDIA_MOUNTED)
        runCurrent()
        assertEquals("it is not listed yet", false, opens())
        listed(volume())
        drives.refresh()
        runCurrent()
        assertTrue(opens())
    }

    // ---- A plug that is pulled

    private fun usbDevice(attached: Boolean, name: String = "/dev/bus/usb/001/002", kind: Int = UsbConstants.USB_CLASS_MASS_STORAGE): UsbDevice {
        shadowOf(app.packageManager).setSystemFeature(PackageManager.FEATURE_USB_HOST, true)
        val part = make<UsbInterface>(kind)
        val whole = make<UsbConfiguration>(1)
        ReflectionHelpers.callInstanceMethod<Any>(whole, "setInterfaces", ReflectionHelpers.ClassParameter.from(Array<Parcelable>::class.java, arrayOf<Parcelable>(part)))
        val device = make<UsbDevice>(1, name, arrayOf(whole))
        val manager = shadowOf(app.getSystemService(UsbManager::class.java))
        if (attached) manager.addOrUpdateUsbDevice(device, false) else manager.removeUsbDevice(device)
        return device
    }

    /** They have no constructor we may call. Every number in them is [number]. */
    private inline fun <reified T> make(number: Int, name: String = "x", parts: Any? = null): T {
        val how = T::class.java.declaredConstructors.first { c -> c.parameterTypes.none { it == Parcel::class.java } && c.parameterCount > 2 }
        how.isAccessible = true
        return how.newInstance(*how.parameterTypes.map { type ->
            when {
                type == Int::class.java -> number
                type == Boolean::class.java -> false
                type == String::class.java -> name
                type.isArray -> parts
                type.isInterface -> java.lang.reflect.Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, _, _ -> null }
                else -> null
            }
        }.toTypedArray()) as T
    }

    private fun pulled(device: UsbDevice) = send(Intent(UsbManager.ACTION_USB_DEVICE_DETACHED).putExtra(UsbManager.EXTRA_DEVICE, device))

    @Test
    fun theLastStickThatIsUnpluggedTakesItsDriveWithIt() = runTest {
        // Android has not noticed yet.
        listed(volume(), volume(uuid = "9876-FEDC", name = "SD card"))
        val first = usbDevice(attached = true)
        val second = usbDevice(attached = true, name = "/dev/bus/usb/001/003")
        val mouse = usbDevice(attached = true, name = "/dev/bus/usb/001/004", kind = UsbConstants.USB_CLASS_HID)
        val drives = drives()
        val all = drives.ids
        assertEquals(2, all.size)
        usbDevice(attached = false, name = mouse.deviceName)
        pulled(mouse)
        runCurrent()
        assertEquals("a mouse", all, drives.ids)
        usbDevice(attached = false)
        pulled(first)
        runCurrent()
        assertEquals("another stick is still in, so only a look", all, drives.ids)
        assertTrue(opens())
        usbDevice(attached = false, name = second.deviceName)
        pulled(second)
        runCurrent()
        assertEquals(listOf("9876-fedc"), drives.ids)
        assertEquals(setOf(ID), files.going.value)
        assertTrue(opens("9876-fedc"))
    }

    @Test
    fun aCardThatIsTakenForUsbPlaysOnWhenTheStickIsUnplugged() = runTest {
        val stick = usbDevice(attached = true)
        listed(volume(), volume(uuid = "9876-FEDC", name = "FILMS"))
        val drives = drives()
        usbDevice(attached = false)
        pulled(stick)
        runCurrent()
        assertEquals(2, drives.ids.size)
        assertTrue(opens("9876-fedc"))
    }

    @Test
    fun aDriveThatIsBackOpensBeforeTheSizesAreKnown() {
        listed(volume())
        val answer = CountDownLatch(1)
        var hangs = false
        real(space = { if (hangs) answer.await() }) { drives, _ ->
            hangs = true
            files.mark(setOf(ID))
            drives.refresh()
            try {
                until("open again") { files.going.value.isEmpty() }
            } finally {
                answer.countDown()
            }
        }
    }

    @Test
    fun aQuestionAboutThePlugsHoldsUpNoOtherNews() {
        listed(volume())
        val asked = CopyOnWriteArrayList<Runnable>()
        real(aside = { asked += it }) { drives, _ ->
            pulled(usbDevice(attached = true))
            until("the question") { asked.isNotEmpty() }
            assertEquals(listOf(ID), drives.ids)
            media(Intent.ACTION_MEDIA_EJECT)
            until("the other news") { drives.ids.isEmpty() }
        }
    }
}
