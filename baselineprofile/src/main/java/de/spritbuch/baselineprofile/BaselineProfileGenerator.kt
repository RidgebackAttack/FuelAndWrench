package de.spritbuch.baselineprofile

import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Benutzt die App wie im Alltag und zeichnet auf, welcher Code dabei läuft. Android übersetzt diesen Code nach der
 * Installation vorab, dadurch startet die App schneller und ruckelt weniger.
 */
@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {
    @get:Rule val rule = BaselineProfileRule()

    @Test
    fun everyday() = rule.collect(APP) {
        prepare()
        lookAround()
    }
}
