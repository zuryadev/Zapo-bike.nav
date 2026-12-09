package com.bikenav.app

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material.icons.rounded.Navigation
import androidx.compose.material.icons.rounded.North
import androidx.compose.material.icons.rounded.Place
import androidx.compose.material.icons.rounded.Route
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Switch
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.bikenav.app.data.Destination
import com.bikenav.app.data.DestinationStore
import com.bikenav.app.data.LinkStatus
import com.bikenav.app.data.NavMath
import com.bikenav.app.data.NavState
import com.bikenav.app.data.PlaceResult
import com.bikenav.app.data.PlaceSearch
import com.bikenav.app.data.RouteResult
import com.bikenav.app.data.RoutingService
import com.bikenav.app.service.NavForegroundService
import kotlinx.coroutines.launch
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline
import org.osmdroid.tileprovider.cachemanager.CacheManager

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Configuration.getInstance().load(applicationContext, getSharedPreferences("osmdroid", MODE_PRIVATE))
        Configuration.getInstance().userAgentValue = packageName
        setContent { BikeNavApp() }
    }
}

private val Bg = Color(0xFF091412)
private val Panel = Color(0xFF142B26)
private val Panel2 = Color(0xFF1A3630)
private val Accent = Color(0xFF7CFFB2)
private val Accent2 = Color(0xFF59D9FF)
private val Warn = Color(0xFFFFC86B)
private val Danger = Color(0xFFFF7D7D)
private val Muted = Color(0xFF9AB5AD)

private val scheme = darkColorScheme(primary = Accent, secondary = Accent2, background = Bg, surface = Panel, onPrimary = Color(0xFF062016), onBackground = Color(0xFFEAF7F2), onSurface = Color(0xFFEAF7F2))

@Composable
fun BikeNavApp() {
    MaterialTheme(colorScheme = scheme) {
        Surface(modifier = Modifier.fillMaxSize(), color = Bg) { NavRoot() }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NavRoot() {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val scope = rememberCoroutineScope()
    val store = remember { DestinationStore(context) }
    val searcher = remember { PlaceSearch(context) }
    val router = remember { RoutingService(context) }

    var host by rememberSaveable { mutableStateOf(store.getHost()) }
    var showSettings by remember { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    var results by remember { mutableStateOf<List<PlaceResult>>(emptyList()) }
    var route by remember { mutableStateOf<RouteResult?>(null) }
    var routing by remember { mutableStateOf(false) }
    var follow by rememberSaveable { mutableStateOf(true) }
    var recents by remember { mutableStateOf(store.load()) }
    var selectedDest by remember { mutableStateOf<Destination?>(null) }
    var displayMode by rememberSaveable { mutableStateOf("map") } // dir | map (default)
    var offlineMap by rememberSaveable { mutableStateOf(store.getOffline()) }

    val nav by NavForegroundService.navState.collectAsState()
    val link by NavForegroundService.linkStatus.collectAsState()
    val running by NavForegroundService.running.collectAsState()
    val statusText by NavForegroundService.statusText.collectAsState()

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { }
    fun requestPerms() {
        val perms = mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) perms.add(Manifest.permission.POST_NOTIFICATIONS)
        permissionLauncher.launch(perms.toTypedArray())
    }

    // observe GPS for map even before service start
    val tracker = remember { NavForegroundService.ensureTracker(context) }
    val localNav by tracker.state.collectAsState()
    val mapNav = if (running) nav else localNav

    DisposableEffect(lifecycle) {
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME && hasLocationPermission(context)) tracker.start()
            if (e == Lifecycle.Event.ON_PAUSE && !running) tracker.stop()
        }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs); if (!running) tracker.stop() }
    }

    fun applyDestination(dest: Destination) {
        selectedDest = dest
        store.add(dest)
        searcher.rememberPlace(PlaceResult(dest.name, dest.name, dest.lat, dest.lon))
        recents = store.load()
        query = dest.name
        results = emptyList()
        tracker.setDestination(dest)
        NavForegroundService.setDestination(context, dest)
        route = null
        routing = true
        scope.launch {
            val fromLat = mapNav.lat; val fromLon = mapNav.lon
            val r = router.getRoute(if (fromLat!=0.0||fromLon!=0.0) fromLat else dest.lat, if (fromLat!=0.0||fromLon!=0.0) fromLon else dest.lon, dest.lat, dest.lon)
            route = r
            NavForegroundService.setRoute(r)
            tracker.setRoute(r)
            val pts = tracker.guidance.mapPoints(fromLat, fromLon, mapNav.headingDeg, dest)
            NavForegroundService.sendMapPoints(pts)
            routing = false
        }
    }

    fun clearDestination() {
        selectedDest = null
        route = null
        tracker.setDestination(null)
        NavForegroundService.setDestination(context, null)
        NavForegroundService.setRoute(null)
    }

    Scaffold(
        containerColor = Bg,
        topBar = {
            TopAppBar(
                title = { Column { Text("BikeNav", fontWeight = FontWeight.Bold); Text("Map navigation to display", style = MaterialTheme.typography.labelSmall, color = Muted) } },
                actions = { IconButton(onClick = { showSettings = true }) { Icon(Icons.Rounded.Settings, contentDescription = "Settings", tint = Muted) } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent, titleContentColor = Color.White)
            )
        }
    ) { pad ->
        Column(modifier = Modifier.fillMaxSize().padding(pad).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            // Search row
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                placeholder = { Text("Search place (free OSM search)") },
                leadingIcon = { Icon(Icons.Rounded.Search, null, tint = Muted) },
                trailingIcon = {
                    Row {
                        if (query.isNotBlank()) IconButton(onClick = { query = ""; results = emptyList() }) { Icon(Icons.Rounded.Close, null, tint = Muted) }
                        TextButton(onClick = {
                            if (!hasLocationPermission(context)) { requestPerms(); return@TextButton }
                            searching = true
                            scope.launch { results = try { searcher.search(query) } catch (_: Exception) { emptyList() }; searching = false }
                        }) { Text("Go") }
                    }
                },
                colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Accent, unfocusedBorderColor = Color(0xFF3D6660), focusedTextColor = Color.White, unfocusedTextColor = Color.White, cursorColor = Accent, focusedContainerColor = Panel, unfocusedContainerColor = Panel)
            )

            if (searching) { LinearStatus("Searching...") }
            if (results.isNotEmpty()) {
                Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(16.dp)) {
                    LazyColumn(modifier = Modifier.fillMaxWidth().height(180.dp)) {
                        items(results) { r ->
                            Column(modifier = Modifier.fillMaxWidth().clickable { applyDestination(Destination(r.name, r.lat, r.lon)) }.padding(12.dp)) {
                                Text(r.name, color = Color.White, fontWeight = FontWeight.SemiBold)
                                Text(r.displayName, color = Muted, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }

            // Map
            Card(modifier = Modifier.fillMaxWidth().weight(1f), shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = Color(0xFF0F1C1A))) {
                Box(Modifier.fillMaxSize()) {
                    OsmdroidMap(
                        nav = mapNav,
                        destination = selectedDest,
                        route = route,
                        follow = follow,
                        offline = offlineMap,
                        onMapTap = { lat, lon -> applyDestination(Destination("Pinned place", lat, lon)) }
                    )
                    Column(modifier = Modifier.align(Alignment.TopEnd).padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        MiniFab(icon = { Icon(Icons.Rounded.MyLocation, null) }, onClick = { follow = true })
                        MiniFab(icon = { Icon(if (follow) Icons.Rounded.Navigation else Icons.Rounded.North, null) }, onClick = { follow = !follow })
                    }
                    if (routing) {
                        Card(modifier = Modifier.align(Alignment.TopStart).padding(10.dp), colors = CardDefaults.cardColors(containerColor = Panel)) {
                            Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(modifier = Modifier.size(16.dp), color = Accent, strokeWidth = 2.dp); Spacer(Modifier.width(8.dp)); Text("Getting route...", color = Color.White, style = MaterialTheme.typography.bodySmall) }
                        }
                    }
                    // offline toggle
                    Card(modifier = Modifier.align(Alignment.BottomStart).padding(10.dp), colors = CardDefaults.cardColors(containerColor = Panel.copy(alpha=0.92f))) {
                        Row(Modifier.padding(horizontal=10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(if (offlineMap) "Offline (cached)" else "Online map", color = Color.White, style = MaterialTheme.typography.labelSmall)
                            Spacer(Modifier.width(6.dp))
                            Switch(checked = offlineMap, onCheckedChange = { offlineMap = it; store.setOffline(it) }, modifier = Modifier.height(24.dp))
                        }
                    }
                }
            }

            // Nav instruction card
            Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Route, null, tint = Accent)
                        Spacer(Modifier.width(8.dp))
                        Text(if (selectedDest != null) NavMath.turnLabel(mapNav.turn) else "No destination", fontWeight = FontWeight.Bold, color = Color.White)
                        Spacer(Modifier.weight(1f))
                        val statusColor = when { !running -> Muted; link == LinkStatus.CONNECTED && mapNav.hasFix -> Accent; link == LinkStatus.CONNECTED || mapNav.hasFix -> Warn; else -> Danger }
                        Box(Modifier.size(8.dp).clip(CircleShape).background(statusColor))
                        Spacer(Modifier.width(6.dp))
                        Text(if (running) "LIVE" else "IDLE", color = statusColor, style = MaterialTheme.typography.labelSmall)
                    }
                    Text(mapNav.instruction, color = Color.White, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(
                        if (selectedDest != null) "Next ${NavMath.formatDistance(mapNav.distNextM)}  |  Left ${NavMath.formatDistance(mapNav.distanceM)}  |  ${mapNav.speedKmh.toInt()} km/h"
                        else "Tap map or search a place to start.",
                        color = Muted, style = MaterialTheme.typography.bodySmall
                    )
                }
            }

            // Recent + actions
            if (recents.isNotEmpty() && results.isEmpty()) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    recents.take(3).forEach { d ->
                        TextButton(onClick = { applyDestination(d) }) { Icon(Icons.Rounded.Place, null, tint = Accent2, modifier = Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)); Text(d.name, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = {
                        if (!hasLocationPermission(context) || !hasNotifPermission(context)) { requestPerms(); return@Button }
                        store.setHost(host)
                        NavForegroundService.start(context, host)
                        NavForegroundService.setDestination(context, selectedDest)
                        NavForegroundService.setRoute(route)
                        NavForegroundService.sendMode(displayMode)
                        val pts = tracker.guidance.mapPoints(mapNav.lat, mapNav.lon, mapNav.headingDeg, selectedDest)
                        NavForegroundService.sendMapPoints(pts)
                    },
                    enabled = !running,
                    modifier = Modifier.weight(1f).height(52.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Color(0xFF062016), disabledContainerColor = Color(0xFF29423B))
                ) { Icon(Icons.Rounded.PlayArrow, null); Spacer(Modifier.width(6.dp)); Text("START") }
                Button(
                    onClick = { NavForegroundService.stop(context) },
                    enabled = running,
                    modifier = Modifier.weight(1f).height(52.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF3A1E1E), contentColor = Danger, disabledContainerColor = Color(0xFF231818))
                ) { Icon(Icons.Rounded.Stop, null); Spacer(Modifier.width(6.dp)); Text("STOP") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
                Button(
                    onClick = { displayMode = "dir"; NavForegroundService.sendMode("dir") },
                    modifier = Modifier.weight(1f).height(46.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = if (displayMode=="dir") Accent2 else Panel2, contentColor = if (displayMode=="dir") Color(0xFF062016) else Color.White)
                ) { Text("Direction view") }
                Button(
                    onClick = {
                        displayMode = "map"; NavForegroundService.sendMode("map")
                        val pts = tracker.guidance.mapPoints(mapNav.lat, mapNav.lon, mapNav.headingDeg, selectedDest)
                        NavForegroundService.sendMapPoints(pts)
                    },
                    modifier = Modifier.weight(1f).height(46.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = if (displayMode=="map") Accent2 else Panel2, contentColor = if (displayMode=="map") Color(0xFF062016) else Color.White)
                ) { Text("Map view") }
            }
        }
    }

    if (showSettings) {
        SettingsDialog(host = host, onHostChange = { host = it }, onDismiss = { store.setHost(host); showSettings = false })
    }
}

@Composable
fun LinearStatus(text: String) {
    Text(text, color = Muted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 4.dp))
}

@Composable
fun MiniFab(icon: @Composable () -> Unit, onClick: () -> Unit) {
    Surface(onClick = onClick, shape = CircleShape, color = Panel, tonalElevation = 2.dp) {
        Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) { icon() }
    }
}

@Composable
fun OsmdroidMap(nav: NavState, destination: Destination?, route: RouteResult?, follow: Boolean, offline: Boolean, onMapTap: (Double, Double) -> Unit) {
    val context = LocalContext.current
    var cacheMsg by remember { mutableStateOf<String?>(null) }
    val mapView = remember {
        MapView(context).apply {
            setTileSource(TileSourceFactory.MAPNIK)
            setMultiTouchControls(true)
            controller.setZoom(16.0)
            controller.setCenter(GeoPoint(20.5937, 78.9629))
        }
    }

    DisposableEffect(Unit) {
        mapView.onResume()
        onDispose { mapView.onPause() }
    }

    AndroidView(factory = { mapView }, modifier = Modifier.fillMaxSize(), update = { map ->
        map.setUseDataConnection(!offline)
        // tap handler
        map.overlays.removeAll { it is org.osmdroid.views.overlay.MapEventsOverlay }
        val receiver = object : org.osmdroid.events.MapEventsReceiver {
            override fun singleTapConfirmedHelper(p: GeoPoint): Boolean { onMapTap(p.latitude, p.longitude); return true }
            override fun longPressHelper(p: GeoPoint): Boolean = false
        }
        map.overlays.add(0, org.osmdroid.views.overlay.MapEventsOverlay(receiver))

        // clear old markers/polylines except events overlay
        map.overlays.removeAll { it is Marker || it is Polyline }

        val hasFix = nav.lat != 0.0 || nav.lon != 0.0
        val myPoint = if (hasFix) GeoPoint(nav.lat, nav.lon) else null
        if (myPoint != null) {
            val me = Marker(map).apply {
                position = myPoint
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                title = "You"
                icon = ContextCompat.getDrawable(context, R.drawable.ic_nav)
            }
            map.overlays.add(me)
            if (follow) {
                map.controller.animateTo(myPoint)
                map.controller.setZoom(17.0)
            }
        }
        if (destination != null) {
            val destPoint = GeoPoint(destination.lat, destination.lon)
            val dm = Marker(map).apply {
                position = destPoint
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                title = destination.name
            }
            map.overlays.add(dm)
        }
        if (route != null && route.geometry.isNotEmpty()) {
            val line = Polyline().apply {
                outlinePaint.color = android.graphics.Color.parseColor("#59D9FF")
                outlinePaint.strokeWidth = 10f
                setPoints(route.geometry.map { GeoPoint(it.first, it.second) })
            }
            map.overlays.add(line)
        } else if (myPoint != null && destination != null) {
            val line = Polyline().apply {
                outlinePaint.color = android.graphics.Color.parseColor("#7CFFB2")
                outlinePaint.strokeWidth = 6f
                setPoints(listOf(myPoint, GeoPoint(destination.lat, destination.lon)))
            }
            map.overlays.add(line)
        }
        map.invalidate()
    })
}

@Composable
fun SettingsDialog(host: String, onHostChange: (String) -> Unit, onDismiss: () -> Unit) {
    var value by rememberSaveable { mutableStateOf(host) }
    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = Accent, unfocusedBorderColor = Color(0xFF3D6660),
        focusedLabelColor = Accent, unfocusedLabelColor = Muted,
        focusedTextColor = Color.White, unfocusedTextColor = Color.White, cursorColor = Accent
    )
    androidx.compose.material3.AlertDialog(
        onDismissRequest = { onHostChange(value); onDismiss() },
        containerColor = Panel,
        title = { Text("Display settings", color = Color.White) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(value = value, onValueChange = { value = it }, label = { Text("ESP8266 host/IP") }, singleLine = true, colors = fieldColors)
                Text("Default: 192.168.4.1:81 (ESP8266 AP). App sends nav JSON over ws://HOST/ws every second.", color = Muted, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(onClick = { onHostChange(value); onDismiss() }) { Text("Done", color = Accent) } }
    )
}

fun hasLocationPermission(context: Context): Boolean {
    val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
    return fine || coarse
}

fun hasNotifPermission(context: Context): Boolean {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    } else true
}
