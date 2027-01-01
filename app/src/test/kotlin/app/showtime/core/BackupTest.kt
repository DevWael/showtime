package app.showtime.core

import org.junit.Assert.assertEquals
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class BackupTest {
    @Test
    fun nothingLeavesTheUnit() {
        val rules = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(File("src/main/res/xml/no_backup.xml")).documentElement
        val all = setOf(
            "root", "file", "database", "sharedpref", "external",
            "device_root", "device_file", "device_database", "device_sharedpref",
        )
        for (part in listOf("cloud-backup", "device-transfer")) {
            val out = (rules.getElementsByTagName(part).item(0) as Element).getElementsByTagName("exclude")
            assertEquals(part, all, (0 until out.length).map { (out.item(it) as Element).getAttribute("domain") }.toSet())
        }
    }
}
