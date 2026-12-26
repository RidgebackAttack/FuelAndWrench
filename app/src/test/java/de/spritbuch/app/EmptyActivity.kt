package de.spritbuch.app

import android.content.Context
import android.content.pm.ActivityInfo
import androidx.activity.ComponentActivity
import androidx.test.core.app.ApplicationProvider
import org.junit.rules.ExternalResource
import org.robolectric.Shadows.shadowOf

/** Leere Activity, um einzelne Teile der Oberfläche zu testen; im Manifest der App steht sie nicht. Muss vor der Compose-Regel laufen. */
class EmptyActivity : ExternalResource() {
    override fun before() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val info = ActivityInfo().apply { name = ComponentActivity::class.java.name; packageName = ctx.packageName }
        shadowOf(ctx.packageManager).addOrUpdateActivity(info)
    }
}
