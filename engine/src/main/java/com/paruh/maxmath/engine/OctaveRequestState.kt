package com.paruh.maxmath.engine

import java.util.concurrent.atomic.AtomicReference

/** Pure cancellation transition used by the service before it touches the engine. */
internal enum class OctaveCancellationDecision {
    FIRST,
    DUPLICATE,
    NOT_ACTIVE,
}

internal fun decideOctaveCancellation(
    scheduledRequestId: String?,
    cancellingRequestId: String?,
    requestId: String,
): OctaveCancellationDecision = when {
    cancellingRequestId == requestId -> OctaveCancellationDecision.DUPLICATE
    scheduledRequestId == requestId -> OctaveCancellationDecision.FIRST
    else -> OctaveCancellationDecision.NOT_ACTIVE
}

/**
 * Clears a request marker by String value, while using the exact observed reference for CAS.
 * AtomicReference.compareAndSet compares object identity, so an equal String received through
 * another Binder/JSON decode cannot safely be passed directly as the expected reference.
 */
internal fun AtomicReference<String?>.clearOctaveRequest(requestId: String) {
    while (true) {
        val current = get()
        if (current != requestId) return
        if (compareAndSet(current, null)) return
    }
}
