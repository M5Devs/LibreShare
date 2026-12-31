package com.m5devs.libreshare.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppNamingTest {

    @Test
    fun buildsReadableApkName() {
        assertEquals("My_App_1.2.3.apk", AppNaming.apkFileName("My App", "1.2.3"))
    }

    @Test
    fun sanitizesUnsafeCharactersAndPaths() {
        assertEquals("evil_1_2.apk", AppNaming.apkFileName("../../evil", "1/2"))
    }

    @Test
    fun collapsesRepeatedSeparators() {
        assertEquals("My_App_1.0_42.apk", AppNaming.apkFileName("My   App", "1.0 (42)"))
    }

    @Test
    fun fallsBackForBlankValues() {
        assertEquals("app_unknown.apk", AppNaming.apkFileName("   ", ""))
    }

    @Test
    fun truncatesLongNames() {
        val name = AppNaming.apkFileName("A".repeat(400), "1.0")

        assertTrue(name.length <= 104)
        assertTrue(name.endsWith(".apk"))
    }
}
