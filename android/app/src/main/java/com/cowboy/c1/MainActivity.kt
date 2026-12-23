package com.cowboy.c1

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

private val BgObsidian = Color(0xFF090B0E)
private val CardSurface = Color(0xFF12161D)
private val CardBorder = Color(0xFF222A36)
private val TextMuted = Color(0xFF8B98A9)
private val AccentEmerald = Color(0xFF4ADE80)
private val AccentAmber = Color(0xFFFBBF24)
private val AccentCoral = Color(0xFFF87171)

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        BikeController.init(applicationContext)

        setContent {
            var keepScreenOn by remember { mutableStateOf(true) }
            LaunchedEffect(keepScreenOn) {
                if (keepScreenOn) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            }

            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = AccentEmerald,
                    onPrimary = BgObsidian,
                    secondary = Color(0xFF38BDF8),
                    background = BgObsidian,
                    surface = CardSurface,
                    surfaceVariant = Color(0xFF1A202A),
                    outline = CardBorder,
                    error = AccentCoral,
                )
            ) {
                CowboyApp(
                    keepScreenOn = keepScreenOn,
                    onToggleKeepScreenOn = { keepScreenOn = it },
                )
            }
        }
    }
}

private enum class Tab(val label: String) {
    Ride("Ride"),
    Tune("Tune"),
    Bike("Bike"),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CowboyApp(
    keepScreenOn: Boolean,
    onToggleKeepScreenOn: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    val requiredPermissions = remember {
        buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(Manifest.permission.BLUETOOTH_SCAN)
                add(Manifest.permission.BLUETOOTH_CONNECT)
            }
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }.toTypedArray()
    }

    var hasBlePerms by remember { mutableStateOf(checkBlePermissions(context)) }
    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { hasBlePerms = checkBlePermissions(context) }

    var tab by remember { mutableStateOf(Tab.Ride) }
    var showInspector by remember { mutableStateOf(false) }
    val connState by BikeController.ble.state.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    fun notify(msg: String) = scope.launch { snackbar.showSnackbar(msg) }

    LaunchedEffect(hasBlePerms) {
        if (hasBlePerms && BikeController.autoConnect.value && BikeController.savedMac.value != null) {
            BikeForegroundService.startAndConnect(context, BikeController.savedMac.value)
        }
    }

    Scaffold(
        containerColor = BgObsidian,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = BgObsidian),
                title = {
                    if (showInspector) {
                        Text("Modbus Inspector", fontWeight = FontWeight.Bold)
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("OPEN COWBOY", fontWeight = FontWeight.Black, letterSpacing = 1.5.sp, fontSize = 17.sp)
                            StatusPill(connState)
                        }
                    }
                },
                navigationIcon = {
                    if (showInspector) {
                        TextButton(onClick = { showInspector = false }) { Text("← Back") }
                    }
                },
                actions = {
                    if (!showInspector) {
                        FilterChip(
                            selected = keepScreenOn,
                            onClick = { onToggleKeepScreenOn(!keepScreenOn) },
                            label = { Text("Awake", fontSize = 12.sp) },
                            modifier = Modifier.padding(end = 10.dp),
                        )
                    }
                }
            )
        },
        bottomBar = {
            if (!showInspector) {
                NavigationBar(
                    containerColor = Color(0xFF0E1217),
                    tonalElevation = 0.dp,
                ) {
                    Tab.entries.forEach { t ->
                        val selected = tab == t
                        NavigationBarItem(
                            selected = selected,
                            onClick = { tab = t },
                            icon = { TabIcon(t, selected) },
                            label = { Text(t.label, fontSize = 12.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = AccentEmerald,
                                selectedTextColor = AccentEmerald,
                                unselectedIconColor = TextMuted,
                                unselectedTextColor = TextMuted,
                                indicatorColor = AccentEmerald.copy(alpha = 0.14f),
                            )
                        )
                    }
                }
            }
        }
    ) { pad ->
        Box(modifier = Modifier.fillMaxSize().padding(pad)) {
            if (!hasBlePerms) {
                Column(
                    modifier = Modifier.fillMaxSize().padding(28.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text("Connect to your Cowboy bike", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Bluetooth and Location permissions are required to talk to your bike and record GPS rides.",
                        color = TextMuted,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Spacer(Modifier.height(20.dp))
                    Button(
                        onClick = { permLauncher.launch(requiredPermissions) },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.height(48.dp),
                    ) { Text("Grant Permissions", fontWeight = FontWeight.Bold) }
                }
            } else if (showInspector) {
                InspectScreen(onMessage = ::notify)
            } else {
                when (tab) {
                    Tab.Ride -> RideTab(onMessage = ::notify, onGoToBikeTab = { tab = Tab.Bike })
                    Tab.Tune -> TuneTab(onMessage = ::notify)
                    Tab.Bike -> BikeTab(onMessage = ::notify, onOpenInspector = { showInspector = true })
                }
            }
        }
    }
}

@Composable
private fun StatusPill(state: ConnectionState) {
    val pulse = rememberInfiniteTransition(label = "pulse")
    val alpha by pulse.animateFloat(
        initialValue = 0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse),
        label = "dotAlpha",
    )
    val (color, label) = when (state) {
        ConnectionState.Ready -> AccentEmerald to "Live"
        ConnectionState.Connecting -> AccentAmber to "Connecting"
        ConnectionState.Disconnected -> TextMuted to "Offline"
    }
    Surface(
        shape = RoundedCornerShape(50),
        color = color.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, color.copy(alpha = 0.35f)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(color.copy(alpha = if (state == ConnectionState.Ready) alpha else 1f))
            )
            Text(label, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = color)
        }
    }
}

@Composable
private fun TabIcon(tab: Tab, selected: Boolean) {
    val tint = if (selected) AccentEmerald else TextMuted
    Canvas(modifier = Modifier.size(22.dp)) {
        val stroke = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
        when (tab) {
            Tab.Ride -> {
                drawArc(tint, 150f, 240f, false, style = stroke)
                drawLine(tint, center, Offset(center.x + size.width * 0.25f, center.y - size.height * 0.22f), 2.dp.toPx(), StrokeCap.Round)
            }
            Tab.Tune -> {
                val ys = listOf(0.25f, 0.5f, 0.75f)
                val xs = listOf(0.35f, 0.7f, 0.45f)
                ys.forEachIndexed { idx, y ->
                    drawLine(tint, Offset(0f, size.height * y), Offset(size.width, size.height * y), 1.8.dp.toPx(), StrokeCap.Round)
                    drawCircle(tint, radius = 2.8.dp.toPx(), center = Offset(size.width * xs[idx], size.height * y))
                }
            }
            Tab.Bike -> {
                val r = size.height * 0.24f
                drawCircle(tint, r, Offset(size.width * 0.24f, size.height * 0.68f), style = stroke)
                drawCircle(tint, r, Offset(size.width * 0.76f, size.height * 0.68f), style = stroke)
                drawLine(tint, Offset(size.width * 0.24f, size.height * 0.68f), Offset(size.width * 0.48f, size.height * 0.34f), 1.8.dp.toPx(), StrokeCap.Round)
                drawLine(tint, Offset(size.width * 0.48f, size.height * 0.34f), Offset(size.width * 0.76f, size.height * 0.68f), 1.8.dp.toPx(), StrokeCap.Round)
            }
        }
    }
}

@Composable
private fun CockpitCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        color = CardSurface,
        border = BorderStroke(1.dp, CardBorder),
    ) {
        Column(modifier = Modifier.padding(16.dp), content = content)
    }
}

@Composable
private fun SpeedGauge(speedKmh: Double?, watts: Double?, cadenceRpm: Double?, currentA: Double?) {
    val speed = (speedKmh ?: 0.0).toFloat().coerceIn(0f, 40f)
    val power = (watts ?: 0.0).toFloat().coerceAtLeast(0f)
    val animSpeed by animateFloatAsState(targetValue = speed / 35f, animationSpec = tween(350), label = "spd")
    val animPower by animateFloatAsState(targetValue = (power / 350f).coerceIn(0f, 1f), animationSpec = tween(350), label = "pwr")
    val arcColor = when {
        power >= 280f -> AccentCoral
        power >= 160f -> AccentAmber
        else -> AccentEmerald
    }

    CockpitCard {
        Box(
            modifier = Modifier.fillMaxWidth().height(215.dp),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(modifier = Modifier.size(210.dp)) {
                val outerStroke = 14.dp.toPx()
                val innerStroke = 5.dp.toPx()
                val pad = outerStroke / 2f
                val arcSize = Size(size.width - outerStroke, size.height - outerStroke)
                // Speed background track
                drawArc(
                    color = Color(0xFF1E2530),
                    startAngle = 150f,
                    sweepAngle = 240f,
                    useCenter = false,
                    topLeft = Offset(pad, pad),
                    size = arcSize,
                    style = Stroke(outerStroke, cap = StrokeCap.Round),
                )
                // Speed active arc
                if (animSpeed > 0.005f) {
                    drawArc(
                        color = arcColor,
                        startAngle = 150f,
                        sweepAngle = 240f * animSpeed.coerceAtMost(1f),
                        useCenter = false,
                        topLeft = Offset(pad, pad),
                        size = arcSize,
                        style = Stroke(outerStroke, cap = StrokeCap.Round),
                    )
                }
                // Inner subtle power ring
                val innerPad = outerStroke + 10.dp.toPx()
                val innerSize = Size(size.width - innerPad * 2, size.height - innerPad * 2)
                drawArc(
                    color = Color(0xFF1A202A),
                    startAngle = 150f,
                    sweepAngle = 240f,
                    useCenter = false,
                    topLeft = Offset(innerPad, innerPad),
                    size = innerSize,
                    style = Stroke(innerStroke, cap = StrokeCap.Round),
                )
                if (animPower > 0.01f) {
                    drawArc(
                        color = arcColor.copy(alpha = 0.7f),
                        startAngle = 150f,
                        sweepAngle = 240f * animPower,
                        useCenter = false,
                        topLeft = Offset(innerPad, innerPad),
                        size = innerSize,
                        style = Stroke(innerStroke, cap = StrokeCap.Round),
                    )
                }
            }

            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(top = 12.dp)) {
                Text(
                    text = speedKmh?.let { "%.1f".format(Locale.US, it) } ?: "0.0",
                    style = TextStyle(
                        fontSize = 62.sp,
                        fontWeight = FontWeight.Black,
                        fontFeatureSettings = "tnum",
                        color = Color.White,
                    ),
                )
                Text("km/h", color = TextMuted, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            }
        }

        HorizontalDivider(color = CardBorder)
        Spacer(Modifier.height(12.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            MetricCol("POWER", fmt(watts, "W", 0))
            MetricCol("CADENCE", fmt(cadenceRpm, "rpm", 0))
            MetricCol("CURRENT", fmt(currentA, "A", 1))
        }
    }
}

@Composable
private fun RideTab(onMessage: (String) -> Unit, onGoToBikeTab: () -> Unit) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val connState by BikeController.ble.state.collectAsState()
    val locked by BikeController.ble.locked.collectAsState()
    val t by BikeController.telemetry.collectAsState()
    val ride by BikeController.tracker.stats.collectAsState()
    val alerts by BikeController.alerts.collectAsState()
    val parked by BikeController.parkedLocation.collectAsState()
    val history by BikeController.rideHistory.collectAsState()
    val rollingWhKm by BikeController.rollingWhPerKm.collectAsState()
    val estRangeKm = BikeStorage.estimateRangeKm(t.batteryRelSoc, rollingWhKm)
    var showHistory by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (alerts.isNotEmpty()) {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = AccentCoral.copy(alpha = 0.16f),
                border = BorderStroke(1.dp, AccentCoral.copy(alpha = 0.5f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Bike Alert", fontWeight = FontWeight.Bold, color = AccentCoral)
                    alerts.forEach { msg -> Text("• $msg", style = MaterialTheme.typography.bodySmall, color = Color.White) }
                }
            }
        }

        if (connState != ConnectionState.Ready) {
            CockpitCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text("Not connected", fontWeight = FontWeight.SemiBold)
                        Text("Tap to pair or connect your bike", style = MaterialTheme.typography.bodySmall, color = TextMuted)
                    }
                    Button(onClick = onGoToBikeTab, shape = RoundedCornerShape(12.dp)) { Text("Connect") }
                }
            }
        }

        // Radial Speedometer & Power Cockpit
        SpeedGauge(t.speedKmh, t.powerWatts, t.cadenceRpm, t.batteryCurrentA)

        // Tactile Lock & Lights Toggle Cards
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
            val isUnlocked = connState == ConnectionState.Ready && locked == false
            Surface(
                onClick = {
                    if (connState != ConnectionState.Ready) return@Surface
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    scope.launch {
                        val targetLock = isUnlocked
                        if (BikeController.ble.setLocked(targetLock) && targetLock) {
                            BikeController.captureParkedLocation()
                        }
                        BikeController.refreshSurfaces()
                    }
                },
                shape = RoundedCornerShape(20.dp),
                color = if (isUnlocked) AccentEmerald else CardSurface,
                border = BorderStroke(1.dp, if (isUnlocked) AccentEmerald else CardBorder),
                modifier = Modifier.weight(1f).height(66.dp),
            ) {
                Column(
                    modifier = Modifier.fillMaxSize().padding(horizontal = 14.dp),
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(
                        if (isUnlocked) "Unlocked" else "Locked",
                        fontWeight = FontWeight.Bold,
                        color = if (isUnlocked) BgObsidian else Color.White,
                    )
                    Text(
                        when {
                            connState != ConnectionState.Ready -> "Offline"
                            isUnlocked -> "Tap to lock"
                            else -> "Tap to unlock"
                        },
                        fontSize = 11.sp,
                        color = if (isUnlocked) BgObsidian.copy(alpha = 0.7f) else TextMuted,
                    )
                }
            }

            val lightsOn = t.lightsOn == true
            Surface(
                onClick = {
                    if (connState != ConnectionState.Ready) return@Surface
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    scope.launch {
                        if (BikeController.ble.setLights(!lightsOn)) {
                            BikeController.updateTelemetry(t.copy(lightsOn = !lightsOn))
                        }
                    }
                },
                shape = RoundedCornerShape(20.dp),
                color = if (lightsOn) AccentAmber else CardSurface,
                border = BorderStroke(1.dp, if (lightsOn) AccentAmber else CardBorder),
                modifier = Modifier.weight(1f).height(66.dp),
            ) {
                Column(
                    modifier = Modifier.fillMaxSize().padding(horizontal = 14.dp),
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(
                        if (lightsOn) "Lights ON" else "Lights OFF",
                        fontWeight = FontWeight.Bold,
                        color = if (lightsOn) BgObsidian else Color.White,
                    )
                    Text(
                        if (connState == ConnectionState.Ready) "Tap to toggle" else "Offline",
                        fontSize = 11.sp,
                        color = if (lightsOn) BgObsidian.copy(alpha = 0.7f) else TextMuted,
                    )
                }
            }
        }

        // Battery & Range Card
        CockpitCard {
            val soc = (t.batteryRelSoc ?: 0.0).toFloat().coerceIn(0f, 100f)
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Bottom) {
                Column {
                    Text(
                        if (connState == ConnectionState.Ready) "BATTERY" else "BATTERY · LAST CONNECTED",
                        fontSize = 11.sp,
                        letterSpacing = 1.sp,
                        color = TextMuted,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            fmt(t.batteryRelSoc, "%", 0),
                            style = TextStyle(fontSize = 28.sp, fontWeight = FontWeight.Black, fontFeatureSettings = "tnum", color = Color.White),
                        )
                        Text(
                            estRangeKm?.let { "~${it.roundToInt()} km" } ?: "— km",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            color = AccentEmerald,
                            modifier = Modifier.padding(bottom = 3.dp),
                        )
                    }
                }
                Text(fmt(t.batteryVoltage, "V", 1), fontWeight = FontWeight.SemiBold, color = TextMuted)
            }
            Spacer(Modifier.height(10.dp))
            LinearProgressIndicator(
                progress = { soc / 100f },
                modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)),
                color = when {
                    soc <= 15f -> AccentCoral
                    soc <= 30f -> AccentAmber
                    else -> AccentEmerald
                },
                trackColor = Color(0xFF1E2530),
            )
            Spacer(Modifier.height(10.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Health ${fmt(t.batteryAbsSoc, "%", 0)} · Cycles ${fmt(t.batteryCycles, "", 0)}", fontSize = 12.sp, color = TextMuted)
                Text("Motor ${fmt(t.motorTempC, "°C", 0)} · Ctrl ${fmt(t.controllerTempC, "°C", 0)}", fontSize = 12.sp, color = TextMuted)
            }
        }

        // Parked Location ("Find My Bike")
        CockpitCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("LAST PARKED", fontSize = 11.sp, letterSpacing = 1.sp, color = TextMuted, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(2.dp))
                    val sub = parked?.let {
                        "${DATE_FMT.format(Instant.ofEpochMilli(it.savedAtMs))} · ${"%.4f, %.4f".format(Locale.US, it.lat, it.lon)}"
                    } ?: "Auto-saved when locked or disconnected"
                    Text(sub, style = MaterialTheme.typography.bodySmall, color = Color.White)
                }
                if (parked != null) {
                    FilledTonalButton(
                        shape = RoundedCornerShape(12.dp),
                        onClick = {
                            val p = parked!!
                            val uri = Uri.parse("geo:${p.lat},${p.lon}?q=${p.lat},${p.lon}(Cowboy+C1+)")
                            context.startActivity(Intent(Intent.ACTION_VIEW, uri))
                        }
                    ) { Text("Maps") }
                } else {
                    OutlinedButton(
                        shape = RoundedCornerShape(12.dp),
                        onClick = {
                            BikeController.captureParkedLocation()
                            onMessage("Parked pin updated")
                        }
                    ) { Text("Pin") }
                }
            }
        }

        // Ride Tracker Card
        CockpitCard {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("TRIP RECORDER", fontSize = 11.sp, letterSpacing = 1.sp, color = TextMuted, fontWeight = FontWeight.SemiBold)
                Text(
                    formatDuration(ride.elapsedSec),
                    style = TextStyle(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, color = if (ride.recording) AccentEmerald else Color.White),
                )
            }
            Spacer(Modifier.height(10.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                MetricCol("DIST", "%.2f km".format(Locale.US, ride.distanceKm))
                MetricCol("AVG", "%.1f km/h".format(Locale.US, ride.avgSpeedKmh))
                MetricCol("EFF", "%.1f Wh/km".format(Locale.US, ride.whPerKm))
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Button(
                    shape = RoundedCornerShape(14.dp),
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        if (ride.recording) {
                            val saved = BikeController.stopAndSaveRide()
                            onMessage(if (saved != null) "Saved ride (${"%.2f".format(Locale.US, saved.distanceKm)} km)" else "Ride stopped")
                        } else {
                            BikeForegroundService.startAndConnect(context)
                            BikeController.tracker.start()
                            onMessage("Ride recording started")
                        }
                    },
                    modifier = Modifier.weight(1f),
                ) { Text(if (ride.recording) "Stop & Save" else "Start Ride", fontWeight = FontWeight.Bold) }
                OutlinedButton(
                    shape = RoundedCornerShape(14.dp),
                    enabled = !ride.recording && ride.pointsCount > 0,
                    onClick = {
                        val uri = BikeController.tracker.exportGpxFile()
                        if (uri != null) shareGpx(context, uri) else onMessage("No GPS points to export")
                    },
                    modifier = Modifier.weight(1f),
                ) { Text("Share GPX") }
            }

            if (history.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                TextButton(
                    onClick = { showHistory = !showHistory },
                    contentPadding = PaddingValues(0.dp),
                ) {
                    Text(if (showHistory) "Hide Past Rides (${history.size})" else "Show Past Rides (${history.size})", color = TextMuted)
                }
                if (showHistory) {
                    history.take(10).forEach { r ->
                        val ts = DATE_FMT.format(Instant.ofEpochMilli(r.startedAtMs))
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("$ts · ${"%.2f km".format(Locale.US, r.distanceKm)}", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                Text(
                                    "${formatDuration(r.elapsedSec)} · ${"%.1f".format(Locale.US, r.avgSpeedKmh)} km/h · ${"%.1f".format(Locale.US, r.whPerKm)} Wh/km",
                                    fontSize = 11.sp,
                                    color = TextMuted,
                                )
                            }
                            Row {
                                if (r.gpxFileName != null) {
                                    TextButton(onClick = {
                                        val uri = RideTracker.gpxUriForFileName(context, r.gpxFileName)
                                        if (uri != null) shareGpx(context, uri) else onMessage("GPX expired from cache")
                                    }) { Text("GPX") }
                                }
                                TextButton(onClick = { BikeController.deleteRide(r.id) }) { Text("Del", color = TextMuted) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TuneTab(onMessage: (String) -> Unit) {
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val connState by BikeController.ble.state.collectAsState()
    val ready = connState == ConnectionState.Ready
    var saveToFlash by remember { mutableStateOf(false) }
    var activePresetId by remember { mutableStateOf<String?>(null) }
    var customSpeed by remember { mutableFloatStateOf(25f) }
    var customFw by remember { mutableFloatStateOf(0f) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        CockpitCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Persist to Motor Flash", fontWeight = FontWeight.SemiBold)
                    Text("Off = temporary until battery is removed", fontSize = 12.sp, color = TextMuted)
                }
                Switch(checked = saveToFlash, onCheckedChange = { saveToFlash = it })
            }
        }

        C1Registers.PRESETS.forEach { preset ->
            val selected = activePresetId == preset.id
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = if (selected) AccentEmerald.copy(alpha = 0.12f) else CardSurface,
                border = BorderStroke(1.dp, if (selected) AccentEmerald else CardBorder),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(preset.name, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        Text(preset.subtitle, fontSize = 12.sp, color = TextMuted)
                    }
                    Button(
                        enabled = ready,
                        shape = RoundedCornerShape(12.dp),
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            scope.launch {
                                val ok = BikeController.ble.applyPreset(preset, saveToFlash)
                                if (ok) activePresetId = preset.id
                                onMessage(if (ok) "Applied ${preset.name}" else "Failed to apply ${preset.name}")
                            }
                        }
                    ) { Text("Apply") }
                }
            }
        }

        CockpitCard {
            Text("CUSTOM MOTOR TUNING", fontSize = 11.sp, letterSpacing = 1.sp, color = TextMuted, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(10.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Speed Limit")
                Text("${customSpeed.toInt()} km/h", fontWeight = FontWeight.Bold, color = AccentEmerald)
            }
            Slider(value = customSpeed, onValueChange = { customSpeed = it }, valueRange = 15f..45f, steps = 29)
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Field Weakening")
                Text("${customFw.toInt()}%", fontWeight = FontWeight.Bold, color = AccentEmerald)
            }
            Slider(value = customFw, onValueChange = { customFw = it }, valueRange = 0f..20f, steps = 19)
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    enabled = ready,
                    shape = RoundedCornerShape(12.dp),
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        scope.launch {
                            val ok1 = BikeController.ble.writeRegister(C1Registers.MOTOR_SPEED_LIMIT, customSpeed.toDouble(), logFrames = true)
                            val ok2 = BikeController.ble.writeRegister(C1Registers.MOTOR_FIELD_WEAKENING, customFw.toDouble(), logFrames = true)
                            onMessage(if (ok1 && ok2) "Custom tuning applied" else "Write failed")
                        }
                    },
                    modifier = Modifier.weight(1f),
                ) { Text("Apply Custom") }
                OutlinedButton(
                    enabled = ready,
                    shape = RoundedCornerShape(12.dp),
                    onClick = {
                        scope.launch {
                            val ok = BikeController.ble.storeMotorFlash()
                            onMessage(if (ok) "Saved to motor flash" else "Flash save failed")
                        }
                    }
                ) { Text("Save Flash") }
            }
        }
    }
}

@SuppressLint("MissingPermission")
@Composable
private fun BikeTab(onMessage: (String) -> Unit, onOpenInspector: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val connState by BikeController.ble.state.collectAsState()
    val autoConnect by BikeController.autoConnect.collectAsState()
    val savedMac by BikeController.savedMac.collectAsState()
    var confirmReset by remember { mutableStateOf(false) }

    var ledBrightness by remember { mutableFloatStateOf(80f) }
    var autoOffMin by remember { mutableFloatStateOf(15f) }
    var brakeSens by remember { mutableFloatStateOf(10f) }
    var brakeOnLed by remember { mutableStateOf(true) }

    val btManager = context.getSystemService(BluetoothManager::class.java)
    val bonded: List<BluetoothDevice> = remember {
        btManager?.adapter?.bondedDevices?.sortedByDescending {
            it.name?.contains("cowboy", ignoreCase = true) == true
        }.orEmpty()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        CockpitCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Auto-Connect & Background Service", fontWeight = FontWeight.SemiBold)
                    Text(
                        "Persistent notification & auto-reconnect to ${savedMac ?: "saved bike"}",
                        fontSize = 12.sp,
                        color = TextMuted,
                    )
                }
                Switch(
                    checked = autoConnect,
                    onCheckedChange = { enabled ->
                        BikeController.setAutoConnect(enabled)
                        if (enabled) BikeForegroundService.startAndConnect(context, savedMac)
                    }
                )
            }
            if (connState != ConnectionState.Disconnected) {
                Spacer(Modifier.height(10.dp))
                OutlinedButton(
                    shape = RoundedCornerShape(12.dp),
                    onClick = {
                        BikeController.setAutoConnect(false)
                        BikeForegroundService.stop(context)
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Disconnect & Stop Service") }
            }
        }

        CockpitCard {
            Text("PAIRED DEVICES", fontSize = 11.sp, letterSpacing = 1.sp, color = TextMuted, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            bonded.forEach { device ->
                val isSaved = device.address.equals(savedMac, ignoreCase = true)
                OutlinedButton(
                    shape = RoundedCornerShape(12.dp),
                    onClick = {
                        BikeController.setSavedMac(device.address)
                        BikeForegroundService.startAndConnect(context, device.address)
                        onMessage("Connecting to ${device.name ?: device.address}…")
                    },
                    modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                ) {
                    Text("${device.name ?: "Unknown"} (${device.address})${if (isSaved) " ★" else ""}")
                }
            }
        }

        CockpitCard {
            Text("TOP-TUBE LED & BRAKE LIGHT", fontSize = 11.sp, letterSpacing = 1.sp, color = TextMuted, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            Text("LED Brightness: ${ledBrightness.toInt()}%", fontSize = 13.sp)
            Slider(value = ledBrightness, onValueChange = { ledBrightness = it }, valueRange = 0f..100f)
            Text("Auto-Off Timer: ${if (autoOffMin.toInt() == 0) "Off" else "${autoOffMin.toInt()} min"}", fontSize = 13.sp)
            Slider(value = autoOffMin, onValueChange = { autoOffMin = it }, valueRange = 0f..60f)
            Text("Brake Sensitivity: ${brakeSens.toInt()} / 16g", fontSize = 13.sp)
            Slider(value = brakeSens, onValueChange = { brakeSens = it }, valueRange = 1f..32f)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Mirror Brake on Top-Tube LEDs", fontSize = 13.sp)
                Switch(checked = brakeOnLed, onCheckedChange = { brakeOnLed = it })
            }
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    enabled = connState == ConnectionState.Ready,
                    shape = RoundedCornerShape(12.dp),
                    onClick = {
                        scope.launch {
                            BikeController.ble.readRaw(C1Registers.PCB_TUBE_LED_BRIGHTNESS)?.let { ledBrightness = it.toFloat().coerceIn(0f, 100f) }
                            BikeController.ble.readRaw(C1Registers.PCB_AUTO_OFF_MINUTES)?.let { autoOffMin = it.toFloat().coerceIn(0f, 60f) }
                            BikeController.ble.readRaw(C1Registers.PCB_BRAKE_SENS)?.let { brakeSens = it.toFloat().coerceIn(1f, 32f) }
                            BikeController.ble.readRaw(C1Registers.PCB_BRAKE_ON_LED)?.let { brakeOnLed = it != 0 }
                            onMessage("Loaded PCB settings")
                        }
                    }
                ) { Text("Read") }
                Button(
                    enabled = connState == ConnectionState.Ready,
                    shape = RoundedCornerShape(12.dp),
                    onClick = {
                        scope.launch {
                            val ok1 = BikeController.ble.writeRaw(C1Registers.PCB_TUBE_LED_BRIGHTNESS, ledBrightness.toInt(), logFrames = true)
                            val ok2 = BikeController.ble.writeRaw(C1Registers.PCB_AUTO_OFF_MINUTES, autoOffMin.toInt(), logFrames = true)
                            val ok3 = BikeController.ble.writeRaw(C1Registers.PCB_BRAKE_SENS, brakeSens.toInt(), logFrames = true)
                            val ok4 = BikeController.ble.writeRaw(C1Registers.PCB_BRAKE_ON_LED, if (brakeOnLed) 1 else 0, logFrames = true)
                            onMessage(if (ok1 && ok2 && ok3 && ok4) "PCB settings applied" else "Some PCB writes failed")
                        }
                    },
                    modifier = Modifier.weight(1f),
                ) { Text("Apply PCB") }
            }
        }

        // Developer Tools (tucked cleanly out of daily navigation)
        CockpitCard {
            Text("DEVELOPER TOOLS", fontSize = 11.sp, letterSpacing = 1.sp, color = TextMuted, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            OutlinedButton(
                shape = RoundedCornerShape(12.dp),
                onClick = onOpenInspector,
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Open Modbus Register Inspector →") }
            Spacer(Modifier.height(6.dp))
            OutlinedButton(
                enabled = connState == ConnectionState.Ready,
                shape = RoundedCornerShape(12.dp),
                onClick = { confirmReset = true },
                colors = ButtonDefaults.outlinedButtonColors(contentColor = AccentCoral),
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Reset Cowboy PCB") }
        }
    }

    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            title = { Text("Reset Cowboy PCB?") },
            text = { Text("This reboots the bike's main PCB and disconnects Bluetooth.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmReset = false
                    scope.launch {
                        BikeController.ble.resetPcb()
                        onMessage("Reset PCB command sent")
                    }
                }) { Text("Reset", color = AccentCoral) }
            },
            dismissButton = { TextButton(onClick = { confirmReset = false }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun InspectScreen(onMessage: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    val connState by BikeController.ble.state.collectAsState()
    val ready = connState == ConnectionState.Ready
    val logLines by BikeController.ble.txRxLog.collectAsState()

    var selectedSlave by remember { mutableIntStateOf(C1Registers.SLAVE_MOTOR) }
    val regsForSlave = remember(selectedSlave) { C1Registers.ALL_REGISTERS.filter { it.slave == selectedSlave } }
    var selectedReg by remember(selectedSlave) { mutableStateOf(regsForSlave.firstOrNull()) }
    var addrText by remember(selectedReg) { mutableStateOf(selectedReg?.address?.toString() ?: "") }
    var scaleText by remember(selectedReg) { mutableStateOf(selectedReg?.scale?.toString() ?: "1.0") }
    var writeText by remember { mutableStateOf("") }
    var lastResult by remember { mutableStateOf("—") }
    var regMenuOpen by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            C1Registers.SLAVE_NAMES.forEach { (id, label) ->
                FilterChip(
                    selected = selectedSlave == id,
                    onClick = { selectedSlave = id },
                    label = { Text(label.substringBefore(" (")) },
                )
            }
        }

        Box {
            OutlinedButton(onClick = { regMenuOpen = true }, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                val label = selectedReg?.let { "%04d (0x%04X) · %s".format(it.address, it.address, it.name) } ?: "Select register"
                Text(label)
            }
            DropdownMenu(expanded = regMenuOpen, onDismissRequest = { regMenuOpen = false }) {
                regsForSlave.forEach { r ->
                    DropdownMenuItem(
                        text = { Text("%04d (0x%04X) %s%s".format(r.address, r.address, r.name, if (r.readOnly) " [RO]" else "")) },
                        onClick = { selectedReg = r; regMenuOpen = false }
                    )
                }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(value = addrText, onValueChange = { addrText = it }, label = { Text("Addr (dec / 0x)") }, singleLine = true, modifier = Modifier.weight(1f))
            OutlinedTextField(value = scaleText, onValueChange = { scaleText = it }, label = { Text("Scale") }, singleLine = true, modifier = Modifier.weight(1f))
        }

        Button(
            enabled = ready,
            shape = RoundedCornerShape(12.dp),
            onClick = {
                val addr = parseAddress(addrText)
                val scale = scaleText.toDoubleOrNull() ?: 1.0
                if (addr == null) { onMessage("Invalid address"); return@Button }
                scope.launch {
                    val raw = BikeController.ble.readRaw(selectedSlave, addr, logFrames = true)
                    lastResult = if (raw != null) {
                        val scaled = Modbus.decode(raw, scale, selectedReg?.signed == true)
                        "Raw: $raw (0x%04X)  |  Scaled: %.2f %s".format(Locale.US, raw, scaled, selectedReg?.unit.orEmpty())
                    } else "Read failed / timeout"
                }
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Read Holding Register (0x03)") }

        Text(lastResult, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyMedium)

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(value = writeText, onValueChange = { writeText = it }, label = { Text("Write value (scaled)") }, singleLine = true, modifier = Modifier.weight(1f))
            Button(
                enabled = ready && writeText.isNotBlank(),
                shape = RoundedCornerShape(12.dp),
                onClick = {
                    val addr = parseAddress(addrText)
                    val scale = scaleText.toDoubleOrNull() ?: 1.0
                    val phys = writeText.replace(',', '.').toDoubleOrNull()
                    if (addr == null || phys == null) { onMessage("Invalid address or value"); return@Button }
                    val raw = Modbus.encode(phys, scale)
                    scope.launch {
                        val ok = BikeController.ble.writeRaw(selectedSlave, addr, raw, logFrames = true)
                        onMessage(if (ok) "Wrote $raw (0x%04X) to reg $addr".format(raw) else "Write failed")
                    }
                }
            ) { Text("Write") }
        }

        HorizontalDivider(color = CardBorder)
        Text("TX / RX LOG", fontSize = 11.sp, letterSpacing = 1.sp, color = TextMuted, fontWeight = FontWeight.SemiBold)
        CockpitCard {
            if (logLines.isEmpty()) {
                Text("No frames yet.", fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = TextMuted)
            } else {
                logLines.asReversed().forEach { line ->
                    Text(line, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                }
            }
        }
    }
}

@Composable
private fun MetricCol(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            value,
            style = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum", color = Color.White),
        )
        Text(label, fontSize = 10.sp, letterSpacing = 0.8.sp, color = TextMuted)
    }
}

private fun shareGpx(context: Context, uri: Uri) {
    val share = Intent(Intent.ACTION_SEND).apply {
        type = "application/gpx+xml"
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(share, "Export Cowboy Ride GPX"))
}

private fun checkBlePermissions(context: Context): Boolean {
    val perms = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
    } else {
        listOf(Manifest.permission.ACCESS_FINE_LOCATION)
    }
    return perms.all { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }
}

private fun parseAddress(input: String): Int? {
    val s = input.trim()
    return if (s.startsWith("0x", ignoreCase = true)) s.drop(2).toIntOrNull(16) else s.toIntOrNull(10)
}

private val DATE_FMT: DateTimeFormatter =
    DateTimeFormatter.ofPattern("MMM d, HH:mm", Locale.US).withZone(ZoneId.systemDefault())

private fun fmt(value: Double?, unit: String, decimals: Int = 1): String =
    if (value == null) "—" else "%.${decimals}f%s".format(Locale.US, value, if (unit.isEmpty()) "" else " $unit")

private fun formatDuration(sec: Long): String {
    val h = sec / 3600
    val m = (sec % 3600) / 60
    val s = sec % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
}
