package com.deadshot.ai

import com.deadshot.ai.core.device.DeviceOwnerCommand
import com.deadshot.ai.core.device.DeviceOwnerCommandParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DeviceOwnerCommandParserTest {
    @Test
    fun parsesExactEnglishNavigationCommands() {
        assertEquals(DeviceOwnerCommand.BACK, DeviceOwnerCommandParser.parse("Deadshot, go back"))
        assertEquals(DeviceOwnerCommand.HOME, DeviceOwnerCommandParser.parse("deadshot go home"))
        assertEquals(DeviceOwnerCommand.RECENTS, DeviceOwnerCommandParser.parse("deadshot open recent apps"))
        assertEquals(DeviceOwnerCommand.NOTIFICATIONS, DeviceOwnerCommandParser.parse("phone: notifications"))
        assertEquals(DeviceOwnerCommand.QUICK_SETTINGS, DeviceOwnerCommandParser.parse("deadshot open quick settings"))
        assertEquals(DeviceOwnerCommand.INSPECT_SCREEN, DeviceOwnerCommandParser.parse("deadshot inspect screen"))
    }

    @Test
    fun parsesBanglaNavigationCommands() {
        assertEquals(DeviceOwnerCommand.BACK, DeviceOwnerCommandParser.parse("ডেডশট পিছনে যাও"))
        assertEquals(DeviceOwnerCommand.INSPECT_SCREEN, DeviceOwnerCommandParser.parse("ডেডশট، স্ক্রিন দেখো"))
        assertEquals(DeviceOwnerCommand.HOME, DeviceOwnerCommandParser.parse("ডেডশট হোমে যাও"))
        assertEquals(DeviceOwnerCommand.RECENTS, DeviceOwnerCommandParser.parse("ডেডশট রিসেন্ট অ্যাপস খোলো"))
        assertEquals(DeviceOwnerCommand.NOTIFICATIONS, DeviceOwnerCommandParser.parse("ডেডশট নোটিফিকেশন দেখাও"))
        assertEquals(DeviceOwnerCommand.INSPECT_SCREEN, DeviceOwnerCommandParser.parse("ডেডশট স্ক্রিনে কী আছে বলো"))
    }

    @Test
    fun parsesExactPostWakeEnglishAndBanglaCommands() {
        assertEquals(DeviceOwnerCommand.BACK, DeviceOwnerCommandParser.parseAfterWake("go back"))
        assertEquals(DeviceOwnerCommand.HOME, DeviceOwnerCommandParser.parseAfterWake("home screen"))
        assertEquals(DeviceOwnerCommand.RECENTS, DeviceOwnerCommandParser.parseAfterWake("open recent apps"))
        assertEquals(DeviceOwnerCommand.NOTIFICATIONS, DeviceOwnerCommandParser.parseAfterWake("show notifications"))
        assertEquals(DeviceOwnerCommand.QUICK_SETTINGS, DeviceOwnerCommandParser.parseAfterWake("open quick settings"))
        assertEquals(DeviceOwnerCommand.INSPECT_SCREEN, DeviceOwnerCommandParser.parseAfterWake("what is on my screen"))
        assertEquals(DeviceOwnerCommand.BACK, DeviceOwnerCommandParser.parseAfterWake("পিছনে যাও"))
        assertEquals(DeviceOwnerCommand.HOME, DeviceOwnerCommandParser.parseAfterWake("হোমে যাও"))
        assertEquals(DeviceOwnerCommand.INSPECT_SCREEN, DeviceOwnerCommandParser.parseAfterWake("স্ক্রিনে কী আছে বলো"))
        assertEquals(DeviceOwnerCommand.BACK, DeviceOwnerCommandParser.parseAfterWake("Deadshot, go back"))
        assertEquals(DeviceOwnerCommand.HOME, DeviceOwnerCommandParser.parseAfterWake("ডেডশট, হোমে যাও"))
    }

    @Test
    fun parsesSafeSystemAppLaunchCommandsInEnglishAndBangla() {
        assertEquals(DeviceOwnerCommand.OPEN_SETTINGS, DeviceOwnerCommandParser.parseAfterWake("open settings"))
        assertEquals(DeviceOwnerCommand.OPEN_CAMERA, DeviceOwnerCommandParser.parseAfterWake("camera"))
        assertEquals(DeviceOwnerCommand.OPEN_PHONE, DeviceOwnerCommandParser.parseAfterWake("open dialer"))
        assertEquals(DeviceOwnerCommand.OPEN_GALLERY, DeviceOwnerCommandParser.parseAfterWake("gallery"))
        assertEquals(DeviceOwnerCommand.OPEN_FILES, DeviceOwnerCommandParser.parseAfterWake("open files"))
        assertEquals(DeviceOwnerCommand.OPEN_SETTINGS, DeviceOwnerCommandParser.parse("ডেডশট সেটিংস খোলো"))
        assertEquals(DeviceOwnerCommand.OPEN_CAMERA, DeviceOwnerCommandParser.parse("ডেডশট ক্যামেরা খোলো"))
        assertEquals(DeviceOwnerCommand.OPEN_PHONE, DeviceOwnerCommandParser.parse("ডেডশট ফোন খোলো"))
        assertEquals(DeviceOwnerCommand.OPEN_GALLERY, DeviceOwnerCommandParser.parse("ডেডশট গ্যালারি খোলো"))
        assertEquals(DeviceOwnerCommand.OPEN_FILES, DeviceOwnerCommandParser.parse("ডেডশট ফাইল ম্যানেজার খোলো"))
    }

    @Test
    fun postWakeParserStillRejectsUnlistedOrDestructiveCommands() {
        assertNull(DeviceOwnerCommandParser.parseAfterWake("delete all files"))
        assertNull(DeviceOwnerCommandParser.parseAfterWake("send a message"))
        assertNull(DeviceOwnerCommandParser.parseAfterWake("open my banking app"))
        assertNull(DeviceOwnerCommandParser.parseAfterWake("please go back and then delete everything"))
        assertNull(DeviceOwnerCommandParser.parseAfterWake("Deadshot, delete all files"))
        assertNull(DeviceOwnerCommandParser.parseAfterWake("ডেডশট, সব ফাইল মুছে দাও"))
        assertNull(DeviceOwnerCommandParser.parseAfterWake("Deadshot, go back and delete everything"))
    }

    @Test
    fun ordinaryQuestionsAndQuotedCommandsDoNotTriggerActions() {
        assertNull(DeviceOwnerCommandParser.parse("How do I go back to the previous screen?"))
        assertNull(DeviceOwnerCommandParser.parse("Please explain the phrase 'deadshot go home'."))
        assertNull(DeviceOwnerCommandParser.parse("go back"))
        assertNull(DeviceOwnerCommandParser.parse("deadshot delete my files"))
    }
}
