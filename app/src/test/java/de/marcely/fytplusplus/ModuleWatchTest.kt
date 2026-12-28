package de.marcely.fytplusplus

import de.marcely.fytplusplus.speedfusion.ModuleState
import de.marcely.fytplusplus.speedfusion.ModuleWatch
import org.junit.Assert.assertEquals
import org.junit.Test

class ModuleWatchTest {
    private val watch = ModuleWatch()

    @Test
    fun lostAnswersDontFlicker() {
        for (second in 0 until 60) {
            val now = second * 1000L
            watch.onAsked(now)
            // Only every third answer arrives.
            if (second % 3 == 0) watch.onAnswer()
            assertEquals("second $second", ModuleState.ACTIVE, watch.state(now + 900))
        }
    }

    @Test
    fun withoutAnswersItIsMissingAfterTheTimeoutAndStaysSo() {
        for (second in 0 until 60) {
            val now = second * 1000L
            watch.onAsked(now)
            assertEquals("second $second", if (second < 5) ModuleState.CHECKING else ModuleState.MISSING, watch.state(now))
        }
        watch.onAnswer()
        assertEquals(ModuleState.ACTIVE, watch.state(60_000))
    }

    @Test
    fun aModuleThatDisappearsIsNoticed() {
        watch.onAsked(0)
        watch.onAnswer()
        watch.onAsked(1000)
        assertEquals(ModuleState.ACTIVE, watch.state(5999))
        assertEquals(ModuleState.MISSING, watch.state(6000))
    }

    @Test
    fun aPauseWithoutQuestionsSaysNothing() {
        watch.onAsked(0)
        watch.onAnswer()
        assertEquals(ModuleState.ACTIVE, watch.state(1_000_000))
        watch.onAsked(1_000_000)
        assertEquals(ModuleState.ACTIVE, watch.state(1_000_000))
        watch.reset()
        assertEquals(ModuleState.CHECKING, watch.state(1_000_000))
    }
}
