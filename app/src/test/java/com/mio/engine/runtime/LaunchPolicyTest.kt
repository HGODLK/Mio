package com.mio.engine

import com.mio.engine.phone.PhoneControl
import com.mio.engine.phone.PhoneGuest
import com.mio.engine.runtime.GuestSetup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LaunchPolicyTest {
    @Test fun deskOneLaunchDisablesPhoneStorageVisualRepliesAndPhoneControl() {
        assertEquals(false, EngineLaunchOptions.PHONE_STORAGE)
        assertEquals(false, EngineLaunchOptions.VISUAL_REPLIES)
        assertEquals(false, EngineLaunchOptions.PHONE_CONTROL)
        assertNull(PhoneGuest.launchArg("/usr/local/bin/dummy"))
        assertNull(PhoneControl.peek())
    }

    @Test fun guestSetupHasNoInstructionFileWriter() {
        val names = GuestSetup::class.java.declaredMethods.map { it.name }
        assertFalse(names.any { it.contains("Agents", ignoreCase = true) })
        assertTrue(names.any { it == "writeResolvConf" })
        assertTrue(names.any { it == "writeDiagnostics" })
    }
}
