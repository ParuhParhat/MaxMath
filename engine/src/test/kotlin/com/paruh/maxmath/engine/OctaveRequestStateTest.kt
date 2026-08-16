package com.paruh.maxmath.engine

import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OctaveRequestStateTest {

    @Test
    fun duplicateCancellationDoesNotBecomeAFirstEngineCancellationAgain() {
        val stored = String(charArrayOf('r', 'e', 'q', '-', '1'))
        val decodedAgain = String(charArrayOf('r', 'e', 'q', '-', '1'))

        assertEquals(
            OctaveCancellationDecision.FIRST,
            decideOctaveCancellation(stored, null, decodedAgain),
        )
        assertEquals(
            OctaveCancellationDecision.DUPLICATE,
            decideOctaveCancellation(stored, stored, decodedAgain),
        )
    }

    @Test
    fun clearedRequestIdCanBeReusedWithoutAStaleTombstone() {
        val firstInstance = String(charArrayOf('r', 'e', 'u', 's', 'e'))
        val equalDecodedInstance = String(charArrayOf('r', 'e', 'u', 's', 'e'))
        val marker = AtomicReference<String?>(firstInstance)

        marker.clearOctaveRequest(equalDecodedInstance)

        assertNull(marker.get())
        assertEquals(
            OctaveCancellationDecision.FIRST,
            decideOctaveCancellation(equalDecodedInstance, null, firstInstance),
        )
    }
}
