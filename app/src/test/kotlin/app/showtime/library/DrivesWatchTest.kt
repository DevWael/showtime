package app.showtime.library

import android.app.Application
import android.content.Intent
import android.hardware.usb.UsbManager
import android.net.Uri
import android.os.Environment
import android.os.Looper
import android.os.Process
import android.os.storage.StorageManager
import android.os.storage.StorageVolume
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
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
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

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

    private fun volume(state: String = Environment.MEDIA_MOUNTED): StorageVolume =
        StorageVolumeBuilder(USB, File("/storage/$USB"), "USB drive", Process.myUserHandle(), state)
            .setIsPrimary(false).setIsEmulated(false).setIsRemovable(true).setFsUuid(USB).build()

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
        return Drives(app, backgroundScope, { currentTime }, { left += it }, io, { 0L to 0L })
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
        val drives = Drives(app, scope, onLeaving = { shut.countDown() }, space = {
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
}
