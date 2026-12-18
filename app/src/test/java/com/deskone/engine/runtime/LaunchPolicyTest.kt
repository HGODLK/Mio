package com.deskone.engine

import com.deskone.engine.phone.PhoneControl
import com.deskone.engine.phone.PhoneGuest
import com.deskone.engine.runtime.GuestSetup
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
        assertNull(PhoneGuest.launchArg("/usr/local/bin/dsh web"))
        assertNull(PhoneControl.peek())
    }

    @Test fun guestSetupHasNoInstructionFileWriter() {
        val names = GuestSetup::class.java.declaredMethods.map { it.name }
        assertFalse(names.any { it.contains("Agents", ignoreCase = true) })
        assertTrue(names.any { it == "writeResolvConf" })
        assertTrue(names.any { it == "writeDiagnostics" })
    }
}
