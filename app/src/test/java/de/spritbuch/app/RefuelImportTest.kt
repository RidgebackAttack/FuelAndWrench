package de.spritbuch.app

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Fragen beim Import von Betankungen: Codes, Wechselkurs und Verbraucher landen in den Einträgen. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "de-w411dp-h4000dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RefuelImportTest {
    @get:Rule(order = 0) val activity = EmptyActivity()
    @get:Rule(order = 1) val rule = createComposeRule()
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val car = Vehicle(id = "auto", name = "Kombi", defaultFuelType = "Diesel")
    private val csv = """
        Datum;Km-Stand;Spritmenge;Kosten;Währung;Tankart;Reifen;Strecken;Fahrweise;Kraftstoff;Bemerkung
        01.10.2026;100000,00;50,00;85,00;EUR;1;1;1;1;1;
        15.10.2026;100700,00;50,00;745,00;DKK;1;2;1;1;1;Test
    """.trimIndent()

    @Test fun answersEndUpInTheRefuels() {
        val imp = CsvImport.parse(csv, car, ImportText)
        val answers = RefuelImportAnswers(car, imp)
        rule.setContent { Column { ImportQuestions(car, imp, answers) } }
        val suggested = answers.refuels().map { it.tireType }

        // Reifen „2“ anders zuordnen, als die App vorschlägt
        val other = Options.tireTypes.first { it != suggested[1] }
        val code = imp.codes.getValue(CodeField.TIRES).first { it.raw == "2" }
        answers.setMeaning(CodeField.TIRES, code, other)
        rule.onNode(hasSetTextAction() and hasText("DKK", substring = true)).performTextReplacement("7,45")
        rule.onAllNodes(hasText("Anhänger") and hasClickAction()).onFirst().performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()

        val refuels = answers.refuels().sortedBy { it.odometer }
        assertEquals(listOf(85.0, 100.0), refuels.map { it.totalPrice })
        assertEquals(listOf(suggested[0], other), refuels.map { it.tireType })
        assertEquals(listOf("Anhänger", "Anhänger"), refuels.map { it.extras })
        rule.onAllNodes(hasText(ctx.getString(R.string.import_code, "2", 1))).onFirst().assertExists()
    }
}
