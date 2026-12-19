package com.halunhaku.tingyu.ui.screens.sources

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Guards the Quark app handoff package preference and mobile login URL. */
class QuarkAppLoginTest {

    @Test
    fun prefersQuarkCloudDriveWhenBothPackagesInstalled() {
        val installed = listOf(QuarkAppPackages.BROWSER, QuarkAppPackages.CLOUD_DRIVE)
        assertEquals(QuarkAppPackages.CLOUD_DRIVE, QuarkAppPackages.preferred(installed))
    }

    @Test
    fun fallsBackToQuarkBrowserWhenCloudDriveAbsent() {
        assertEquals(
            QuarkAppPackages.BROWSER,
            QuarkAppPackages.preferred(listOf("com.example.other", QuarkAppPackages.BROWSER)),
        )
    }

    @Test
    fun returnsNullWhenNoQuarkPackageInstalled() {
        assertNull(QuarkAppPackages.preferred(emptyList()))
        assertNull(QuarkAppPackages.preferred(listOf("com.quark.other")))
    }

    @Test
    fun packageCandidatesKeepCloudDriveFirst() {
        assertEquals(
            listOf("com.quark.clouddrive", "com.quark.browser"),
            QuarkAppPackages.CANDIDATES,
        )
    }

    @Test
    fun quarkWebLoginUsesMobileSmsLoginPage() {
        assertTrue(QUARK_LOGIN_URL.startsWith("https://uop.quark.cn/cas/custom/login?"))
        assertTrue(QUARK_LOGIN_URL.contains("custom_login_type=mobile"))
        assertTrue(QUARK_LOGIN_URL.contains("client_id=532"))
        assertTrue(QUARK_LOGIN_URL.contains("display=pc"))
    }
}
