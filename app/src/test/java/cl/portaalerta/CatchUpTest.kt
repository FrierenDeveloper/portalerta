package cl.portaalerta

import cl.portaalerta.data.Followup
import cl.portaalerta.data.FollowupStatus
import cl.portaalerta.data.FollowupType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime

class CatchUpTest {
    private val today = LocalDate.of(2026, 12, 1)
    private fun f(id: Long, due: LocalDate, lead: Int = 0, status: FollowupStatus = FollowupStatus.OPEN) = Followup(
        id = id, clientId = 1, type = FollowupType.PORTABILITY, baseDate = 0, months = 4,
        dueDate = due.toEpochDay(), leadDays = lead, status = status,
    )

    private fun pending(list: List<Followup>, now: LocalTime, hour: Int = 9, done: Set<Pair<Long, Long>> = emptySet()) =
        CatchUp.pending(list, today, now, hour) { id, day -> (id to day) in done }.map { it.id }

    @Test
    fun dueTodayAfterTheAlarmHourIsRecovered() {
        assertEquals(listOf(1L), pending(listOf(f(1, today)), LocalTime.of(15, 0)))
    }

    @Test
    fun leadNoticeOfTodayIsRecoveredToo() {
        assertEquals(listOf(2L), pending(listOf(f(2, today.plusDays(7), lead = 7)), LocalTime.of(10, 0)))
    }

    @Test
    fun nothingIsRecoveredBeforeTheAlarmHourOrInsideTheGraceMinutes() {
        assertTrue(pending(listOf(f(1, today)), LocalTime.of(8, 59)).isEmpty())
        assertTrue(pending(listOf(f(1, today)), LocalTime.of(9, 1)).isEmpty())
        assertEquals(listOf(1L), pending(listOf(f(1, today)), LocalTime.of(9, 3)))
    }

    @Test
    fun alreadyNotifiedTodayIsNotRepeated() {
        val done = setOf(1L to today.toEpochDay())
        assertTrue(pending(listOf(f(1, today)), LocalTime.of(15, 0), done = done).isEmpty())
    }

    @Test
    fun onlyTodayCountsAndOnlyOpenOnes() {
        val list = listOf(
            f(1, today.minusDays(1)),                       // ayer: lo cubre el resumen de atrasados
            f(2, today.plusDays(1)),                        // mañana
            f(3, today, status = FollowupStatus.DONE),      // ya cerrado
            f(4, today.plusDays(3), lead = 7),              // el aviso previo fue hace días
        )
        assertTrue(pending(list, LocalTime.of(15, 0)).isEmpty())
    }
}
