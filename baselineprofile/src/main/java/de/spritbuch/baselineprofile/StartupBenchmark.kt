package de.spritbuch.baselineprofile

import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.StartupTimingMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Misst, wie lange ein Kaltstart dauert: bis zum ersten Bild und bis die Fahrzeuge zu sehen sind. */
@RunWith(AndroidJUnit4::class)
class StartupBenchmark {
    @get:Rule val rule = MacrobenchmarkRule()

    /** Wie frisch installiert, ohne vorab übersetzten Code. */
    @Test fun withoutProfile() = start(CompilationMode.None())

    /** So, wie Android die App mit ihrem Profil einrichtet. */
    @Test fun withProfile() = start(CompilationMode.Partial())

    private fun start(mode: CompilationMode) = rule.measureRepeated(
        packageName = APP, metrics = listOf(StartupTimingMetric()), compilationMode = mode,
        startupMode = StartupMode.COLD, iterations = 15,
        setupBlock = { prepare(); pressHome() },
    ) {
        startActivityAndWait()
        waitForList()
    }
}
