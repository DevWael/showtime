package app.showtime.library

import app.showtime.core.model.VolumeKind
import org.junit.Assert.assertEquals
import org.junit.Test

class DrivesTest {
    private fun kind(description: String?, path: String? = "/storage/1234-ABCD", usb: Boolean? = null, before: VolumeKind? = null) =
        volumeKind(false, description, path, usb, before)

    @Test
    fun wordsSayItBest() {
        assertEquals(VolumeKind.TABLET, volumeKind(true, "USB", null, true))
        for (words in listOf("USB drive", "SanDisk USB drive", "USB-Speichergerät", "Kingston flash drive", "U盘", "usb_otg")) {
            assertEquals(words, VolumeKind.USB, kind(words, usb = false))
        }
        for (words in listOf("SD card", "SanDisk SD card", "SD-Karte", "microSD", "SDCARD", "TF card", "Carte SD", "存储卡")) {
            assertEquals(words, VolumeKind.SD, kind(words, usb = true))
        }
        assertEquals("the path helps", VolumeKind.USB, kind("FILMS", "/storage/usbotg", usb = false))
        assertEquals(VolumeKind.SD, kind("FILMS", "/storage/external_sd", usb = true))
    }

    @Test
    fun withoutWordsThePortDecides() {
        assertEquals(VolumeKind.USB, kind("FILMS", usb = true))
        assertEquals(VolumeKind.SD, kind("FILMS", usb = false))
        assertEquals("a unit that cannot tell", VolumeKind.USB, kind(null, null, usb = null))
        assertEquals("SanDisk says nothing", VolumeKind.USB, kind("SanDisk", usb = true))
        // A card does not become a USB drive because one is plugged in next to it.
        assertEquals(VolumeKind.SD, kind("FILMS", usb = true, before = VolumeKind.SD))
    }
}
