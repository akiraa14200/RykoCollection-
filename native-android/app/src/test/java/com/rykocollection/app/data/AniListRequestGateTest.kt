package com.rykocollection.app.data

import org.junit.Assert.assertEquals
import org.junit.Test

class AniListRequestGateTest {
    @Test
    fun degradedThirtyRequestLimitUsesSafeSpacing() {
        assertEquals(2_100L, AniListRequestGate.intervalForLimit(30))
    }

    @Test
    fun normalNinetyRequestLimitKeepsBurstSafetyFloor() {
        assertEquals(1_000L, AniListRequestGate.intervalForLimit(90))
    }

    @Test
    fun missingLimitKeepsConservativeFallback() {
        assertEquals(2_100L, AniListRequestGate.intervalForLimit(null))
    }
}
