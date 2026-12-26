package de.spritbuch.app

import android.Manifest
import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Place
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** Sucht zum Betankungsformular den Standort, die Tankstelle bzw. Ladesäule und die Adresse. */
@Stable
class StationFinder(private val ctx: Context, private val scope: CoroutineScope, private val form: RefuelForm) {
    var busy by mutableStateOf(false)
        private set
    var info by mutableStateOf<String?>(null)
    private val prefs get() = Prefs(ctx)

    private fun search(block: suspend () -> Unit) {
        scope.launch {
            busy = true
            try { block() } finally { busy = false }
        }
    }

    fun locate() = search {
        info = null
        val loc = LocationHelper.current(ctx)
        if (loc == null) { info = str(R.string.loc_no_gps); return@search }
        form.lat = loc.latitude
        form.lon = loc.longitude
        val st = if (prefs.useOverpass) LocationHelper.nearbyStation(loc.latitude, loc.longitude, charging = form.charging) else null
        // Der Bon steht für die tatsächliche Tankstelle (Kartendaten können veraltet sein):
        // Betreiber und Adresse vom Bon haben Vorrang, GPS füllt nur, was dort fehlt
        if (form.scanStation == null) st?.brand?.let { form.brand = it }
        if (form.scanAddress == null) (st?.address ?: address(loc.latitude, loc.longitude))?.let { form.address = it }
        info = str(
            when {
                !prefs.useOverpass -> R.string.loc_taken_no_search
                st != null -> R.string.loc_station_found
                else -> R.string.loc_no_station
            },
        )
    }

    /** Adresse zu den schon eingetragenen Koordinaten. */
    fun findAddress(lat: Double, lon: Double) = search {
        val found = address(lat, lon)
        if (found != null) form.address = found
        info = when {
            found != null -> null
            !prefs.useOverpass && !prefs.useGeocoder -> str(R.string.addr_search_off)
            else -> str(R.string.addr_not_found)
        }
    }

    private suspend fun address(lat: Double, lon: Double): String? =
        (if (prefs.useOverpass) LocationHelper.osmAddress(lat, lon) else null)
            ?: if (prefs.useGeocoder) LocationHelper.address(ctx, lat, lon) else null
}

/** Standort bestimmen, vorher bei Bedarf um die Berechtigung bitten. */
@Composable
fun rememberLocate(finder: StationFinder): () -> Unit {
    val ctx = LocalContext.current
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        if (res[Manifest.permission.ACCESS_FINE_LOCATION] == true) finder.locate()
        else finder.info = str(R.string.loc_need_precise)
    }
    return {
        if (LocationHelper.hasPermission(ctx)) finder.locate()
        else permission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
    }
}

/** Abschnitt „Tankstelle“ bzw. „Ladestation“: Position, Betreiber und Adresse. */
@Composable
fun StationFields(form: RefuelForm, brands: List<String>, finder: StationFinder, onLocate: () -> Unit) {
    val ctx = LocalContext.current
    val small = MaterialTheme.typography.bodySmall
    SectionTitle(str(if (form.charging) R.string.charging_station else R.string.station))
    Row(verticalAlignment = Alignment.CenterVertically) {
        Button(onClick = onLocate, enabled = !finder.busy) {
            Icon(Icons.Default.MyLocation, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text(str(R.string.current_position))
        }
        Spacer(Modifier.width(12.dp))
        if (finder.busy) CircularProgressIndicator(Modifier.size(24.dp))
    }
    finder.info?.let { Text(it, style = small) }
    SuggestField(
        str(if (form.charging) R.string.charge_network else R.string.operator), form.brand,
        if (form.charging) Options.chargeNetworks else brands,
    ) { form.brand = it }
    OutlinedTextField(form.address, { form.address = it }, label = { Text(str(R.string.address)) }, modifier = Modifier.fillMaxWidth())
    val lat = form.lat ?: return
    val lon = form.lon ?: return
    Text(String.format(Locale.GERMANY, "%.5f, %.5f", lat, lon), style = small)
    Row(verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = { finder.findAddress(lat, lon) }, enabled = !finder.busy) {
            Icon(Icons.Default.Place, contentDescription = null)
            Spacer(Modifier.width(4.dp))
            Text(str(R.string.address))
        }
        TextButton(onClick = { runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, "geo:$lat,$lon?q=$lat,$lon".toUri())) } }) {
            Icon(Icons.Default.Map, contentDescription = null)
            Spacer(Modifier.width(4.dp))
            Text(str(R.string.map))
        }
        TextButton(onClick = { form.lat = null; form.lon = null }) { Text(str(R.string.remove)) }
    }
}
