package com.pietro.aereiradar

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val locations by lazy { getSystemService(LocationManager::class.java) }
    private val prefs by lazy { getSharedPreferences("radar", MODE_PRIVATE) }
    private var me by mutableStateOf<Position?>(null)

    private val onLocation = LocationListener { l ->
        val p = Position(l.latitude, l.longitude)
        me = p
        receiver.setPosition(p)
        prefs.edit { putString("last", "${p.lat},${p.lon}") }
    }
    private val askLocation = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { startLocation() }

    private val receiver get() = sharedReceiver ?: Receiver(applicationContext).also { sharedReceiver = it }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(0), SystemBarStyle.dark(0))
        val last = prefs.getString("last", null)?.split(",")?.mapNotNull { it.toDoubleOrNull() }
            ?.takeIf { it.size == 2 }?.let { Position(it[0], it[1]) }
        // Not for the decoder: far from here it would throw away the position of every aircraft
        setContent { RadarScreen(receiver, me, last) }

        lifecycleScope.launch {
            receiver.state.map { it.status == Status.LISTENING }.distinctUntilChanged().collect { listening ->
                val flag = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                if (listening) window.addFlags(flag) else window.clearFlags(flag)
            }
        }
        if (!hasLocation()) askLocation.launch(LOCATION)
        handle(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    // USB_DEVICE_ATTACHED needs no handling of its own: onStart() and the receiver look for the dongle
    private fun handle(intent: Intent) {
        val again = intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0
        if (BuildConfig.DEBUG && !again) intent.getStringExtra("iq")?.let { receiver.playRecording(it) }
    }

    override fun onStart() {
        super.onStart()
        receiver.resume()
        startLocation()
    }

    override fun onStop() {
        super.onStop()
        receiver.pause()
        locations.removeUpdates(onLocation)
    }

    private fun hasLocation() = LOCATION.any { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    @SuppressLint("MissingPermission")
    private fun startLocation() {
        // With location off the request waits: the updates begin when it is turned on
        if (!hasLocation() || !locations.hasProvider(LocationManager.FUSED_PROVIDER)) return
        locations.getLastKnownLocation(LocationManager.FUSED_PROVIDER)?.let(onLocation::onLocationChanged)
        locations.requestLocationUpdates(LocationManager.FUSED_PROVIDER, 15_000, 50f, onLocation)
    }

    companion object {
        private val LOCATION = arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        // Holds only the application context; one per process so the dongle has a single owner
        @SuppressLint("StaticFieldLeak")
        private var sharedReceiver: Receiver? = null
    }
}
