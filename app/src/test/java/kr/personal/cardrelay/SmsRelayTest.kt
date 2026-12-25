package kr.personal.cardrelay

import android.app.Activity
import android.telephony.SmsManager
import org.junit.Assert.*
import org.junit.Test

class SmsRelayTest {
    private val selected = Config("01000000000", "15880000", sim = 42, enabled = true)
    private val dual = listOf(Sim(8, "SIM 1"), Sim(42, "SIM 2"))

    @Test fun deniedPermissionPreventsModemCall() {
        assertEquals("실패 · 권한 필요", dispatch(selected.recipient, selected.sim, false, dual) { fail("발송 시도") })
    }

    @Test fun dualSimUsesSelectedSubscriptionAfterOrderChange() {
        for (sims in listOf(dual, dual.reversed())) {
            val calls = mutableListOf<Int>()
            assertNull(dispatch(selected.recipient, selected.sim, true, sims) { calls.add(it) })
            assertEquals(listOf(42), calls)
        }
    }

    @Test fun removedSimNeverFallsBackToDefault() {
        assertEquals("실패 · 선택한 SIM 없음",
            dispatch(selected.recipient, selected.sim, true, dual.take(1)) { fail("다른 SIM 사용") })
    }

    @Test fun modemAndPermissionExceptionsAreFailures() {
        assertEquals("실패 · SMS 발송 요청 오류", dispatch(selected.recipient, selected.sim, true, dual) { throw IllegalStateException() })
        assertEquals("실패 · 권한 또는 기기 정책", dispatch(selected.recipient, selected.sim, true, dual) { throw SecurityException() })
    }

    @Test fun systemResultDeterminesSuccess() {
        assertEquals("발송 성공", sentState(Activity.RESULT_OK))
        assertEquals("실패 · 서비스 없음", sentState(SmsManager.RESULT_ERROR_NO_SERVICE))
        assertEquals("실패 · 무선 통신 꺼짐", sentState(SmsManager.RESULT_ERROR_RADIO_OFF))
        assertTrue(sentState(SmsManager.RESULT_ERROR_GENERIC_FAILURE).startsWith("실패"))
    }

    @Test fun crossSourceDuplicateUsesOnlyRecentMarksFromTheOppositePath() {
        val now = 200_000L
        assertTrue(isRecentOtherSource(now - 1000, false, now))
        assertTrue(isRecentOtherSource(-(now - 1000), true, now))
        assertFalse(isRecentOtherSource(now - 1000, true, now))
        assertFalse(isRecentOtherSource(-(now - 1000), false, now))
        assertFalse(isRecentOtherSource(now - NOTIFICATION_WINDOW - 1, false, now))
        assertFalse(isRecentOtherSource(0, true, now))
    }
}
