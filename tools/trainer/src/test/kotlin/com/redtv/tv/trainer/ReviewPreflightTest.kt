package com.redtv.tv.trainer

import org.junit.Assert.assertNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 预检（spec §6.1）：拉库前的四道门，任何一道不过就退出，绝不退回旧库或 asset 库 */
class ReviewPreflightTest {

    private val oneDevice = "List of devices attached\nemulator-5554\tdevice\n\n"
    private val twoDevices = "List of devices attached\nemulator-5554\tdevice\n127.0.0.1:5555\tdevice\n\n"

    @Test
    fun `localProperties 的反斜杠转义要还原`() {
        val map = ReviewPreflight.parseLocalProperties("sdk.dir=C\\:\\\\Users\\\\Administrator\\\\Sdk\n")
        assertEquals("C:\\Users\\Administrator\\Sdk", map["sdk.dir"])
    }

    @Test
    fun `注释与空行不算配置`() {
        val map = ReviewPreflight.parseLocalProperties("# 说明\n\nsdk.dir=/tmp/sdk\n")
        assertEquals(1, map.size)
        assertEquals("/tmp/sdk", map["sdk.dir"])
    }

    @Test
    fun `adb 候选路径按平台分叉`() {
        assertEquals(
            "C:\\Sdk\\platform-tools\\adb.exe",
            ReviewPreflight.adbCandidatePath("C:\\Sdk", isWindows = true)
        )
        assertEquals("/Sdk/platform-tools/adb", ReviewPreflight.adbCandidatePath("/Sdk", isWindows = false))
        assertEquals("adb", ReviewPreflight.adbCandidatePath(null, isWindows = true))
    }

    @Test
    fun `devices 输出只认 device 状态且吃掉 CRLF`() {
        assertEquals(
            listOf("emulator-5554"),
            ReviewPreflight.serials("List of devices attached\r\nemulator-5554\tdevice\r\n\r\n")
        )
        assertTrue(ReviewPreflight.serials("offline:1234\tdevice\n").isEmpty())
        assertEquals(emptyList<String>(), ReviewPreflight.serials("no serial number\n"))
    }

    @Test
    fun `root 判据只认 uid=0`() {
        assertTrue(ReviewPreflight.hasRoot("uid=0(root) gid=0(root) groups=0(root)"))
        assertFalse(ReviewPreflight.hasRoot("uid=2000(shell) gid=2000(shell)"))
        assertFalse(ReviewPreflight.hasRoot(""))
    }

    @Test
    fun `包存在判据`() {
        assertTrue(ReviewPreflight.hasPackage("package:/data/app/com.redtv.tv-1/base.apk"))
        assertFalse(ReviewPreflight.hasPackage("Error: package not found"))
    }

    @Test
    fun `一台设备都没有要拦`() {
        val blocks = ReviewPreflight.assess("List of devices attached\n\n", "uid=0(root)", "package:/x")
        assertEquals(1, blocks.size)
        assertTrue(blocks.first().contains("没有"))
    }

    @Test
    fun `多台设备且没点名 serial 要拦`() {
        val blocks = ReviewPreflight.assess(twoDevices, "uid=0(root)", "package:/x", envSerial = null)
        assertTrue(blocks.any { it.contains("ANDROID_SERIAL") })
    }

    @Test
    fun `多台设备但 ANDROID_SERIAL 点名了放行`() {
        val blocks = ReviewPreflight.assess(twoDevices, "uid=0(root)", "package:/x", envSerial = "emulator-5554")
        assertTrue("应该放行，实际拦条：$blocks", blocks.isEmpty())
    }

    @Test
    fun `没开 root 要拦`() {
        val blocks = ReviewPreflight.assess(oneDevice, "uid=2000(shell)", "package:/x")
        assertTrue(blocks.any { it.contains("root") })
    }

    @Test
    fun `设备上没装我们的包要拦`() {
        val blocks = ReviewPreflight.assess(oneDevice, "uid=0(root)", "Error: package not found")
        assertTrue(blocks.any { it.contains(ReviewPreflight.PACKAGE) })
    }

    @Test
    fun `非 device 状态的设备不会被选中`() {
        val text = "List of devices attached\nemulator-5554\toffline\nemulator-5556\tunauthorized\n\n"
        assertTrue(ReviewPreflight.serials(text).isEmpty())
    }

    @Test
    fun `禁止实例即使被点名和包名检查通过也不准接触`() {
        val blocked = "127.0.0.1:5555"
        for (name in listOf(null, blocked)) {
            val issues = ReviewPreflight.assess("$blocked\tdevice\n", "uid=0(root)", "package:/x", name)
            assertTrue(issues.any { it.contains("禁止") })
        }
    }

    @Test
    fun `点名的 serial 不在设备表里要拦`() {
        val blocks = ReviewPreflight.assess(oneDevice, "uid=0(root)", "package:/x", envSerial = "emulator-9999")
        assertTrue(blocks.any { it.contains("emulator-9999") })
    }

    @Test
    fun `预检把能一并报的问题全报出来`() {
        val blocks = ReviewPreflight.assess(oneDevice, "uid=2000(shell)", "Error: package not found")
        assertEquals(2, blocks.size)
    }

    private class FakeCommands(
        val devices: String,
        val failAt: Int = -1
    ) {
        val calls = mutableListOf<List<String>>()

        fun exec(cmd: List<String>): LibrarySource.Exec {
            calls += cmd
            val out = when {
                cmd == listOf("mock", "devices") -> devices
                "id" in cmd -> "uid=0(root)"
                "path" in cmd -> "package:/x"
                else -> error("未知指令")
            }
            return LibrarySource.Exec(if (calls.size == failAt) 1 else 0, out, "")
        }
    }

    @Test fun noShellBeforeSelectionEvenWhenTheForbiddenDeviceIsNamed() {
        val blocked = "127.0.0.1:5555"
        for ((devices, requested) in listOf(
            "$blocked\tdevice\n" to null, twoDevices to blocked, twoDevices to null,
            oneDevice to "missing", "offline\toffline\n" to null,
            "alpha\tdevice\nbeta\tdevice\n" to null
        )) {
            val fake = FakeCommands(devices)
            assertNull(ReviewPreflight.check("mock", requested, fake::exec).serial)
            assertEquals(listOf(listOf("mock", "devices")), fake.calls)
        }
    }

    @Test fun everyProbeUsesOnlyTheChosenSerial() {
        val fake = FakeCommands(twoDevices)
        val check = ReviewPreflight.check("mock", "emulator-5554", fake::exec)
        assertEquals("emulator-5554", check.serial)
        assertEquals(listOf(
            listOf("mock", "devices"),
            listOf("mock", "-s", "emulator-5554", "shell", "su", "-c", "id"),
            listOf("mock", "-s", "emulator-5554", "shell", "pm", "path", "com.redtv.tv")
        ), fake.calls)
    }

    @Test fun disconnectAlwaysStopsEvenIfTheCommandReturnedOldOutput() {
        for (step in 1..3) {
            val fake = FakeCommands(oneDevice, failAt = step)
            val check = ReviewPreflight.check("mock", null, fake::exec)
            assertNull(check.serial)
            assertTrue(check.problems.isNotEmpty())
            assertEquals(step, fake.calls.size)
        }
    }
}
