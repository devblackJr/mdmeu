package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.PinAuthManager
import com.example.core.PinVerifyResult
import com.example.core.PolicyManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @Test
    fun `read app name from context`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("mdmeu", appName)
    }

    @Test
    fun `pin auth configures and verifies correctly`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val pinAuth = PinAuthManager(context)
        pinAuth.clearPin()
        assertFalse(pinAuth.isPinConfigured())
        assertTrue(pinAuth.configurePin("1234"))
        assertTrue(pinAuth.isPinConfigured())
        assertEquals(PinVerifyResult.Success, pinAuth.verifyPin("1234"))
        assertTrue(pinAuth.verifyPin("9999") is PinVerifyResult.Invalid)
    }

    @Test
    fun `policy manager builds valid adb device owner command`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val policy = PolicyManager(context)
        val cmd = policy.adbProvisionCommand()
        assertTrue(cmd.contains("dpm set-device-owner"))
        assertTrue(cmd.contains("mdmeuDeviceAdminReceiver"))
    }
}
