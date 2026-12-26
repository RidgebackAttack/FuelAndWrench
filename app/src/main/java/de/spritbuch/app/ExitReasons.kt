package de.spritbuch.app

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.core.content.edit

/** Warum Android die App zuletzt beendet hat – Android merkt sich das ab Version 11. */
@SuppressLint("InlinedApi")   // Neuere Gründe sind nur Zahlen, die ältere Android-Versionen nie melden
object ExitReasons {
    /** [wanted]: vom Nutzer oder durch ein Update, also kein Zeichen für ein Problem; [failed]: Fehler der App selbst. */
    class Exit(val at: Long, val text: String, val wanted: Boolean, val failed: Boolean)

    /** Letztes Ende der App, das nicht vom Nutzer oder einem Update kam; null = keins bekannt. */
    fun last(ctx: Context): Exit? = recent(ctx).firstOrNull { !it.wanted }

    /** Seit dem letzten Aufruf dazugekommene ins Protokoll schreiben. */
    fun log(ctx: Context) {
        val prefs = ctx.getSharedPreferences("exits", Context.MODE_PRIVATE)
        val seen = prefs.getLong("seen", 0L)
        val new = recent(ctx).filter { it.at > seen }
        if (new.isEmpty()) return
        new.sortedBy { it.at }.forEach { DebugLog.info("App beendet am ${it.at.dateTime()}: ${it.text}") }
        prefs.edit { putLong("seen", new.maxOf { it.at }) }
    }

    private fun recent(ctx: Context): List<Exit> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return emptyList()
        return runCatching {
            ctx.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(null, 0, 10).map { Exit(it.timestamp, text(it), it.reason in WANTED, it.reason in FAILED) }
        }.getOrDefault(emptyList())
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun text(e: ApplicationExitInfo): String {
        val why = when (e.reason) {
            ApplicationExitInfo.REASON_ANR -> str(R.string.exit_anr)
            ApplicationExitInfo.REASON_CRASH, ApplicationExitInfo.REASON_CRASH_NATIVE -> str(R.string.exit_crash)
            ApplicationExitInfo.REASON_LOW_MEMORY -> str(R.string.exit_memory)
            ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> str(R.string.exit_usage)
            ApplicationExitInfo.REASON_SIGNALED -> str(R.string.exit_system, e.status)
            ApplicationExitInfo.REASON_USER_REQUESTED, ApplicationExitInfo.REASON_USER_STOPPED -> str(R.string.exit_user)
            ApplicationExitInfo.REASON_PERMISSION_CHANGE -> str(R.string.exit_permission)
            ApplicationExitInfo.REASON_FREEZER -> str(R.string.exit_frozen)
            ApplicationExitInfo.REASON_PACKAGE_UPDATED, ApplicationExitInfo.REASON_PACKAGE_STATE_CHANGE -> str(R.string.exit_update)
            ApplicationExitInfo.REASON_EXIT_SELF -> str(R.string.exit_self)
            else -> str(R.string.exit_other, e.reason)
        }
        return why + e.description?.let { " – $it" }.orEmpty()
    }

    private val WANTED = setOf(
        ApplicationExitInfo.REASON_USER_REQUESTED, ApplicationExitInfo.REASON_USER_STOPPED, ApplicationExitInfo.REASON_PERMISSION_CHANGE,
        ApplicationExitInfo.REASON_PACKAGE_UPDATED, ApplicationExitInfo.REASON_PACKAGE_STATE_CHANGE, ApplicationExitInfo.REASON_EXIT_SELF,
    )
    private val FAILED = setOf(ApplicationExitInfo.REASON_CRASH, ApplicationExitInfo.REASON_CRASH_NATIVE, ApplicationExitInfo.REASON_ANR)
}
