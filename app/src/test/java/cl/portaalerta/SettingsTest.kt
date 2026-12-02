package cl.portaalerta

import androidx.test.core.app.ApplicationProvider
import cl.portaalerta.data.AppSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SettingsTest {
    private fun settings() = AppSettings(ApplicationProvider.getApplicationContext())

    @Test
    fun quietDaysAreStoredAndReadBack() {
        val s = settings()
        s.quietDays = setOf(6, 7, 3, 9, 0) // 9 y 0 no son días válidos
        assertEquals(setOf(3, 6, 7), s.quietDays)
    }

    @Test
    fun quietModeOnlyAppliesOnChosenDaysAndWhenEnabled() {
        val s = settings()
        val saturday = LocalDate.of(2026, 12, 5)
        val monday = LocalDate.of(2026, 12, 7)
        s.quietDays = setOf(6, 7)
        s.quietEnabled = false
        assertFalse(s.isQuietToday(saturday))
        s.quietEnabled = true
        assertTrue(s.isQuietToday(saturday))
        assertFalse(s.isQuietToday(monday))
    }

    @Test
    fun settingsRoundTripThroughJsonButNotTheLock() {
        val a = settings()
        a.quietEnabled = true
        a.quietDays = setOf(1, 7)
        a.responsibleName = "Tienda Demo"
        a.responsibleContact = "contacto@demo.cl"
        a.lockEnabled = true
        val json = a.toJson()
        assertFalse(json.has("lock"))
        a.quietEnabled = false
        a.quietDays = emptySet()
        a.responsibleName = ""
        a.applyJson(json)
        assertTrue(a.quietEnabled)
        assertEquals(setOf(1, 7), a.quietDays)
        assertEquals("Tienda Demo", a.responsibleName)
        assertEquals("contacto@demo.cl", a.responsibleContact)
    }

    @Test
    fun oldRemovedSettingsKeysAreIgnoredWhenRestoring() {
        val s = settings()
        val json = org.json.JSONObject().put("lead_INSURANCE", 3).put("months_INSURANCE", 1).put("tpl_INSURANCE", "x").put("goal", 20)
        s.applyJson(json)
        assertEquals(20, s.monthlyGoal)
    }
}
