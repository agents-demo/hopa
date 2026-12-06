package com.hopa.feature.car

/**
 * The narrow seam between the car screen and the phone side.
 *
 * The snapshot is loaded off the main thread: the first template shows a
 * branded loading state, then [refresh] calls back so the screen can invalidate.
 * A production build uses [LiveCarGateway]; [DemoCarGateway] stays for tests and
 * local previews only.
 */
interface CarGateway {
    val snapshot: CarSnapshot

    /** Start a background load. Calling it while a load is running coalesces. */
    fun refresh(onDone: () -> Unit = {})

    /** Create a phone handoff for a task the car must not execute itself. */
    fun handOff(task: String, place: CarPlace? = null): CarHandoff
}
