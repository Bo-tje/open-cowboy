package com.cowboy.c1

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.LocationManager
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * Process-wide controller shared by [MainActivity] and [BikeForegroundService].
 */
object BikeController {
    lateinit var ble: CowboyBleClient
        private set
    lateinit var tracker: RideTracker
        private set

    private val _telemetry = MutableStateFlow(BikeTelemetry())
    val telemetry: StateFlow<BikeTelemetry> = _telemetry

    private val _autoConnect = MutableStateFlow(false)
    val autoConnect: StateFlow<Boolean> = _autoConnect

    private val _savedMac = MutableStateFlow<String?>(null)
    val savedMac: StateFlow<String?> = _savedMac

    private val _parkedLocation = MutableStateFlow<ParkedLocation?>(null)
    val parkedLocation: StateFlow<ParkedLocation?> = _parkedLocation

    private val _rideHistory = MutableStateFlow<List<RideRecord>>(emptyList())
    val rideHistory: StateFlow<List<RideRecord>> = _rideHistory

    private val _rollingWhPerKm = MutableStateFlow(BikeStorage.DEFAULT_WH_PER_KM)
    val rollingWhPerKm: StateFlow<Double> = _rollingWhPerKm

    private val _alerts = MutableStateFlow<List<String>>(emptyList())
    val alerts: StateFlow<List<String>> = _alerts

    private var appContext: Context? = null

    fun init(context: Context) {
        if (appContext != null) return
        val app = context.applicationContext
        appContext = app
        ble = CowboyBleClient(app)
        tracker = RideTracker(app)
        _savedMac.value = BikeStorage.loadSavedMac(app)
        _autoConnect.value = BikeStorage.loadAutoConnect(app)
        _telemetry.value = BikeStorage.loadLastBattery(app)
        _parkedLocation.value = BikeStorage.loadParkedLocation(app)
        _rideHistory.value = BikeStorage.loadRideHistory(app)
        _rollingWhPerKm.value = BikeStorage.loadRollingWhPerKm(app)
    }

    fun setSavedMac(mac: String?) {
        _savedMac.value = mac
        appContext?.let { BikeStorage.saveMac(it, mac) }
    }

    fun setAutoConnect(enabled: Boolean) {
        _autoConnect.value = enabled
        appContext?.let { BikeStorage.saveAutoConnect(it, enabled) }
    }

    fun refreshSurfaces() {
        val app = appContext ?: return
        CowboyWidgetProvider.updateAll(app)
        CowboyQuickTile.requestUpdate(app)
    }

    internal fun clearLiveTelemetryOnDisconnect() {
        val prev = _telemetry.value
        _telemetry.value = BikeTelemetry(
            batteryRelSoc = prev.batteryRelSoc,
            batteryAbsSoc = prev.batteryAbsSoc,
            batteryVoltage = prev.batteryVoltage,
            batteryCycles = prev.batteryCycles,
        )
        _alerts.value = emptyList()
        refreshSurfaces()
    }

    internal fun updateTelemetry(t: BikeTelemetry) {
        _telemetry.value = t
        _alerts.value = BikeStorage.evaluateAlerts(t)
        tracker.onTelemetryTick(t)
        val app = appContext ?: return
        BikeStorage.saveLastBattery(app, t)
        refreshSurfaces()
    }

    @SuppressLint("MissingPermission")
    fun captureParkedLocation() {
        val app = appContext ?: return
        val hasLoc = ContextCompat.checkSelfPermission(
            app, Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasLoc) return
        val lm = app.getSystemService(LocationManager::class.java) ?: return
        val loc = runCatching {
            lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)
                ?: lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
        }.getOrNull() ?: return
        val parked = ParkedLocation(loc.latitude, loc.longitude, System.currentTimeMillis())
        _parkedLocation.value = parked
        BikeStorage.saveParkedLocation(app, parked)
    }

    fun stopAndSaveRide(): RideRecord? {
        val rec = tracker.stop() ?: return null
        val app = appContext ?: return rec
        val updated = listOf(rec) + _rideHistory.value
        _rideHistory.value = updated
        BikeStorage.saveRideHistory(app, updated)
        if (rec.whPerKm > 0.0) {
            _rollingWhPerKm.value = BikeStorage.updateRollingWhPerKm(app, rec.whPerKm)
        }
        CowboyWidgetProvider.updateAll(app)
        return rec
    }

    fun deleteRide(id: String) {
        val app = appContext ?: return
        val updated = _rideHistory.value.filterNot { it.id == id }
        _rideHistory.value = updated
        BikeStorage.saveRideHistory(app, updated)
    }
}

class BikeForegroundService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var pollJob: Job? = null
    private var autoConnectJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        BikeController.init(applicationContext)
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_TOGGLE_LOCK -> {
                scope.launch {
                    val targetLock = !(BikeController.ble.locked.value ?: false)
                    if (BikeController.ble.setLocked(targetLock) && targetLock) {
                        BikeController.captureParkedLocation()
                    }
                    BikeController.refreshSurfaces()
                    updateNotification()
                }
            }
            ACTION_TOGGLE_LIGHTS -> {
                scope.launch {
                    val currentlyOn = BikeController.telemetry.value.lightsOn ?: false
                    if (BikeController.ble.setLights(!currentlyOn)) {
                        BikeController.updateTelemetry(
                            BikeController.telemetry.value.copy(lightsOn = !currentlyOn)
                        )
                        updateNotification()
                    }
                }
            }
            ACTION_STOP -> {
                BikeController.tracker.stop()
                BikeController.ble.disconnect()
                BikeController.clearLiveTelemetryOnDisconnect()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            else -> {
                startInForeground()
                startLoops()
                intent?.getStringExtra(EXTRA_MAC)?.let { mac ->
                    BikeController.setSavedMac(mac)
                    connectToMac(mac)
                }
            }
        }
        return START_STICKY
    }

    private fun startInForeground() {
        val hasLocation = ContextCompat.checkSelfPermission(
            this, Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            var t = ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            if (hasLocation) t = t or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            t
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIF_ID, buildNotification(), type)
    }

    private fun startLoops() {
        if (pollJob == null) {
            pollJob = scope.launch {
                var tick = 0
                var wasReady = false
                while (true) {
                    if (BikeController.ble.state.value == ConnectionState.Ready) {
                        wasReady = true
                        val slow = (tick % 5 == 0)
                        val t = BikeController.ble.readTelemetry(
                            includeSlowBms = slow,
                            prev = BikeController.telemetry.value,
                        )
                        BikeController.updateTelemetry(t)
                        updateNotification()
                        tick++
                        delay(1000L)
                    } else {
                        if (wasReady) {
                            wasReady = false
                            BikeController.captureParkedLocation()
                            BikeController.clearLiveTelemetryOnDisconnect()
                        }
                        tick = 0
                        updateNotification()
                        delay(1500L)
                    }
                }
            }
        }

        if (autoConnectJob == null) {
            autoConnectJob = scope.launch {
                while (true) {
                    val mac = BikeController.savedMac.value
                    if (BikeController.autoConnect.value &&
                        mac != null &&
                        BikeController.ble.state.value == ConnectionState.Disconnected
                    ) {
                        connectToMac(mac)
                    }
                    delay(8000L)
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun connectToMac(mac: String) {
        val bt = getSystemService(BluetoothManager::class.java)?.adapter ?: return
        val device = bt.bondedDevices?.firstOrNull { it.address.equals(mac, ignoreCase = true) } ?: return
        BikeController.ble.connect(device)
    }

    private fun ensureChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Open Cowboy Connection", NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    private fun updateNotification() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(NOTIF_ID, buildNotification())
    }

    private fun buildNotification(): Notification {
        val state = BikeController.ble.state.value
        val t = BikeController.telemetry.value
        val locked = BikeController.ble.locked.value
        val lightsOn = t.lightsOn == true

        val title = when (state) {
            ConnectionState.Ready -> "Open Cowboy Connected"
            ConnectionState.Connecting -> "Connecting to Cowboy…"
            ConnectionState.Disconnected -> if (BikeController.autoConnect.value) "Waiting for Cowboy…" else "Open Cowboy Disconnected"
        }
        val text = if (state == ConnectionState.Ready) {
            val spd = t.speedKmh?.let { "%.1f km/h".format(it) } ?: "— km/h"
            val bat = t.batteryRelSoc?.let { "${it.toInt()}%" } ?: "—%"
            val lk = when (locked) { true -> "Locked"; false -> "Unlocked"; null -> "" }
            val lt = if (lightsOn) "Lights ON" else "Lights OFF"
            listOf(spd, bat, lk, lt).filter { it.isNotEmpty() }.joinToString(" · ")
        } else {
            "Tap to open dashboard"
        }

        val openIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val lockIntent = PendingIntent.getService(
            this, 1,
            Intent(this, BikeForegroundService::class.java).setAction(ACTION_TOGGLE_LOCK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val lightsIntent = PendingIntent.getService(
            this, 2,
            Intent(this, BikeForegroundService::class.java).setAction(ACTION_TOGGLE_LIGHTS),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setSilent(true)

        if (state == ConnectionState.Ready) {
            builder.addAction(0, if (locked == true) "Unlock" else "Lock", lockIntent)
            builder.addAction(0, if (lightsOn) "Lights OFF" else "Lights ON", lightsIntent)
        }
        return builder.build()
    }

    override fun onDestroy() {
        pollJob?.cancel()
        autoConnectJob?.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val CHANNEL_ID = "cowboy_c1_channel"
        private const val NOTIF_ID = 1001
        const val EXTRA_MAC = "mac"
        const val ACTION_TOGGLE_LOCK = "com.cowboy.c1.TOGGLE_LOCK"
        const val ACTION_TOGGLE_LIGHTS = "com.cowboy.c1.TOGGLE_LIGHTS"
        const val ACTION_STOP = "com.cowboy.c1.STOP"

        fun startAndConnect(context: Context, mac: String? = null) {
            val intent = Intent(context, BikeForegroundService::class.java).apply {
                if (mac != null) putExtra(EXTRA_MAC, mac)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            context.startService(
                Intent(context, BikeForegroundService::class.java).setAction(ACTION_STOP)
            )
        }
    }
}
