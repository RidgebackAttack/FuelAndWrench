package de.spritbuch.app

import android.annotation.SuppressLint
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.io.File
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView

/** OpenStreetMap-Karte für ein AndroidView; hält an, wenn der Bildschirm verdeckt ist. Ohne [interactive] ist sie nur ein Bild. */
@SuppressLint("ClickableViewAccessibility")   // Das reine Bild nimmt keine Berührung an, auch keinen Klick
@Composable
fun rememberMapView(interactive: Boolean = true): MapView {
    val ctx = LocalContext.current
    val mapView = remember {
        Configuration.getInstance().apply {
            userAgentValue = ctx.packageName
            osmdroidBasePath = File(ctx.cacheDir, "osmdroid")
            osmdroidTileCache = File(ctx.cacheDir, "osmdroid/tiles")
        }
        MapView(ctx).apply {
            setTileSource(TileSourceFactory.MAPNIK)
            setMultiTouchControls(interactive)
            zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
            minZoomLevel = 3.0
            if (!interactive) setOnTouchListener { _, _ -> true }
        }
    }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                else -> {}
            }
        }
        owner.lifecycle.addObserver(observer)
        // Schon beim Hineinblättern Kacheln laden
        mapView.onResume()
        onDispose {
            owner.lifecycle.removeObserver(observer)
            mapView.onDetach()
        }
    }
    return mapView
}
