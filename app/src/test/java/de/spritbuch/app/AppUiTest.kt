package de.spritbuch.app

import android.content.Context
import android.content.Intent
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule

/** Grundlage für Tests in der echten App: Daten anlegen, Bildschirm öffnen, Felder füllen, speichern. */
abstract class AppUiTest {
    @get:Rule val rule = createEmptyComposeRule()
    protected val ctx: Context = ApplicationProvider.getApplicationContext()
    protected val db get() = ctx.repo.db
    protected lateinit var scenario: ActivityScenario<MainActivity>

    /** Daten vor dem Start der App. */
    protected abstract suspend fun seed()

    @Before fun launch() {
        runBlocking { seed() }
        Prefs(ctx).wizardSeen = true
        scenario = ActivityScenario.launch(Intent(ctx, MainActivity::class.java))
        waitFor(runBlocking { db.vehicles().getAllRaw() }.first { !it.archived }.name)
    }

    @After fun close() = scenario.close()

    protected fun s(id: Int, vararg args: Any): String = ctx.getString(id, *args)
    protected fun waitFor(text: String) = rule.waitUntil(10_000) { rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }
    protected fun waitUntil(condition: suspend () -> Boolean) = rule.waitUntil(10_000) { runBlocking { condition() } }

    /** [n]: das wievielte Feld mit dieser Beschriftung. */
    protected fun field(label: String, n: Int = 0) = rule.onAllNodes(hasSetTextAction() and hasText(label))[n]
    protected fun value(label: String, n: Int = 0) = field(label, n).fetchSemanticsNode().config[SemanticsProperties.EditableText].text
    protected fun tap(text: String) = rule.onAllNodes(hasText(text) and hasClickAction()).onFirst().performSemanticsAction(SemanticsActions.OnClick)
    protected fun save() = rule.onNodeWithContentDescription(s(R.string.save)).performClick()

    /** Bildschirm öffnen und auf [text] darin warten. */
    protected fun open(route: String, text: String) {
        rule.runOnUiThread { NavHook.get()!!.navigate(route) }
        waitFor(text)
        rule.waitForIdle()
    }

    /** Löschen und die Rückfrage [question] bestätigen. */
    protected fun delete(question: String) {
        rule.onNodeWithContentDescription(s(R.string.delete)).performClick()
        waitFor(question)
        rule.onAllNodes(hasText(s(R.string.delete)) and hasClickAction()).onLast().performClick()
    }
}
