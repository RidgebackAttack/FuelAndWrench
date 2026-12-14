package de.spritbuch.app

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * F-Droid-Fassung: Updates kommen über F-Droid. Kein Update-Code, keine Anfrage an GitHub,
 * keine Berechtigung zum Installieren – nur dieselbe Schnittstelle, damit der übrige Code gleich bleibt.
 */
object UpdateChecker {
    val available = MutableStateFlow<UpdateInfo?>(null)
    fun isDirectInstall(ctx: Context): Boolean = false
    suspend fun check(ctx: Context, force: Boolean = false): UpdateInfo? = null
    fun open(ctx: Context, info: UpdateInfo) {}
}

object UpdateInstaller {
    sealed interface State {
        data object Idle : State
        data class Loading(val info: UpdateInfo, val done: Long, val total: Long) : State
        data class Ready(val info: UpdateInfo) : State
        data class Failed(val info: UpdateInfo, val message: String) : State
    }

    val state = MutableStateFlow<State>(State.Idle)
    fun start(ctx: Context, info: UpdateInfo) {}
    fun cancel() {}
    fun install(ctx: Context) {}
    fun cleanup(ctx: Context) {}
}
