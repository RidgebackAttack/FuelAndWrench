package de.spritbuch.baselineprofile

import android.widget.EditText
import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until

const val APP = "io.github.ridgebackattack.fuelandwrench"

/** Zwei Fahrzeuge, denn ein einzelnes öffnet die App ohne Umweg über die Liste. */
private val VEHICLES = listOf("Car", "Bike")

private fun MacrobenchmarkScope.find(what: BySelector): UiObject2 =
    checkNotNull(device.wait(Until.findObject(what), 15_000)) { "Nicht gefunden: $what" }

private fun MacrobenchmarkScope.tap(what: BySelector) {
    find(what).click()
    device.waitForIdle()
}

private fun MacrobenchmarkScope.back() {
    device.pressBack()
    device.waitForIdle()
}

/** Das allererste Fahrzeug öffnet sich noch einmal von selbst; dann führt erst das zweite Zurück zur Liste. */
private fun MacrobenchmarkScope.backToList() = repeat(2) {
    if (!device.wait(Until.hasObject(By.desc("Settings")), 3_000)) back()
}

/** Beim ersten Mal wie ein neuer Nutzer: Assistent überspringen und Fahrzeuge anlegen (der Emulator spricht Englisch). */
fun MacrobenchmarkScope.prepare() {
    device.executeShellCommand("pm grant $APP android.permission.POST_NOTIFICATIONS")
    startActivityAndWait()
    if (device.wait(Until.hasObject(By.text("Skip")), 3_000)) {
        tap(By.textStartsWith("Do not show automatically"))
        tap(By.text("Skip"))
    }
    for (name in VEHICLES) if (!device.wait(Until.hasObject(By.text(name)), 1_000)) {
        tap(By.desc("Vehicle"))
        find(By.clazz(EditText::class.java)).text = name
        tap(By.desc("Save"))
        find(By.text("Overview"))
        backToList()
    }
    waitForList()
}

/** Die Liste steht mit allen Fahrzeugen da. */
fun MacrobenchmarkScope.waitForList() = VEHICLES.forEach { find(By.text(it)) }

/** Ein Fahrzeug öffnen und wieder schließen, danach die Einstellungen. */
fun MacrobenchmarkScope.lookAround() {
    tap(By.text(VEHICLES.first()))
    find(By.text("Overview"))
    back()
    waitForList()
    tap(By.desc("Settings"))
    back()
    waitForList()
}
