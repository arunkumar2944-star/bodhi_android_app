package com.prodigit.bodhiattendance.core.monitoring

import com.prodigit.bodhiattendance.ui.onboarding.OnboardingUiState
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BatteryOptimizationHelperTest {

    @Test
    fun detectsAggressiveBackgroundOemsAcrossManufacturersAndBrands() {
        assertTrue(BatteryOptimizationHelper.isAggressiveBackgroundOem(manufacturer = "vivo", brand = "vivo"))
        assertTrue(BatteryOptimizationHelper.isAggressiveBackgroundOem(manufacturer = "VIVO", brand = "iQOO"))
        assertTrue(BatteryOptimizationHelper.isAggressiveBackgroundOem(manufacturer = "Xiaomi", brand = "Redmi"))
        assertTrue(BatteryOptimizationHelper.isAggressiveBackgroundOem(manufacturer = "Xiaomi", brand = "POCO"))
        assertTrue(BatteryOptimizationHelper.isAggressiveBackgroundOem(manufacturer = "OPPO", brand = "OPPO"))
        assertTrue(BatteryOptimizationHelper.isAggressiveBackgroundOem(manufacturer = "realme", brand = "realme"))
        assertTrue(BatteryOptimizationHelper.isAggressiveBackgroundOem(manufacturer = "OnePlus", brand = "OnePlus"))

        assertFalse(BatteryOptimizationHelper.isAggressiveBackgroundOem(manufacturer = "Google", brand = "google"))
        assertFalse(BatteryOptimizationHelper.isAggressiveBackgroundOem(manufacturer = "samsung", brand = "samsung"))
        assertFalse(BatteryOptimizationHelper.isAggressiveBackgroundOem(manufacturer = "motorola", brand = "motorola"))
    }

    @Test
    fun providesAccurateOemGuidanceNotesOnlyForAggressiveOems() {
        val vivoNote = BatteryOptimizationHelper.oemGuidanceNote(manufacturer = "vivo", brand = "vivo")
        assertNotNull(vivoNote)
        assertTrue(vivoNote!!.contains("Autostart"))
        assertTrue(vivoNote.contains("High background power consumption"))

        val xiaomiNote = BatteryOptimizationHelper.oemGuidanceNote(manufacturer = "Xiaomi", brand = "Redmi")
        assertNotNull(xiaomiNote)
        assertTrue(xiaomiNote!!.contains("Autostart"))

        val oppoNote = BatteryOptimizationHelper.oemGuidanceNote(manufacturer = "OPPO", brand = "realme")
        assertNotNull(oppoNote)
        assertTrue(oppoNote!!.contains("Autostart"))

        assertNull(BatteryOptimizationHelper.oemGuidanceNote(manufacturer = "Google", brand = "google"))
    }

    @Test
    fun onboardingCanContinueRequiresUnrestrictedBatteryOptimization() {
        val restrictedState = OnboardingUiState(
            locationPermissionGranted = true,
            locationServiceEnabled = true,
            bluetoothPermissionGranted = true,
            bluetoothEnabled = true,
            notificationPermissionGranted = true,
            batteryOptimizationIgnored = false,
            offlineStorageReady = true,
            deviceRegistered = true
        )
        assertFalse(restrictedState.canContinue)

        val unrestrictedState = restrictedState.copy(batteryOptimizationIgnored = true)
        assertTrue(unrestrictedState.canContinue)

        val revokedState = unrestrictedState.copy(batteryOptimizationIgnored = false)
        assertFalse(revokedState.canContinue)
    }

    @Test
    fun formatsAndroidVersionSpecificBatteryInstructions() {
        val android15 = BatteryOptimizationHelper.batteryStepInstruction(sdkInt = 35)
        assertTrue(android15.contains("Allow background usage"))
        assertTrue(android15.contains("Unrestricted"))

        val android14 = BatteryOptimizationHelper.batteryStepInstruction(sdkInt = 34)
        assertTrue(android14.contains("Battery → Unrestricted"))
    }

    @Test
    fun formatsBatteryDiagnosticSummaryAndSanitizesDelimiters() {
        val summary = BatteryOptimizationHelper.formatBatteryDiagnosticSummary(
            unrestricted = false,
            backgroundRestricted = true,
            powerSaveMode = false,
            manufacturer = "vivo;inc",
            model = "V2231\npro",
        )

        assertTrue(summary.contains("batteryUnrestricted=false"))
        assertTrue(summary.contains("backgroundRestricted=true"))
        assertTrue(summary.contains("powerSaveMode=false"))
        assertTrue(summary.contains("deviceOem=vivo,inc/V2231 pro"))
    }
}
