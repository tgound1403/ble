package com.example.ble

import android.Manifest
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.ble.ui.theme.MyApplicationTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MyApplicationTheme {
                Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
                    BleApp(modifier = Modifier.padding(innerPadding))
                }
            }
        }
    }
}

// Navigation state
sealed class Screen {
    object Scan : Screen()
    data class WifiConfig(val device: BleDevice) : Screen()
}

@Composable
fun BleApp(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val viewModel = remember { BleViewModel() }
    var currentScreen by remember { mutableStateOf<Screen>(Screen.Scan) }
    
    val bleState by viewModel.bleState.collectAsState()
    val filteredDevices by viewModel.filteredDevices.collectAsState()
    val showDuplicates by viewModel.showDuplicates.collectAsState()

    when (val screen = currentScreen) {
        is Screen.Scan -> {
            ScanScreen(
                modifier = modifier,
                viewModel = viewModel,
                bleState = bleState,
                filteredDevices = filteredDevices,
                showDuplicates = showDuplicates,
                onDeviceClick = { device ->
                    viewModel.selectDevice(device, context)
                    currentScreen = Screen.WifiConfig(device)
                }
            )
        }
        is Screen.WifiConfig -> {
            WifiConfigScreen(
                modifier = modifier,
                device = screen.device,
                bleState = bleState,
                viewModel = viewModel,
                onBack = { 
                    viewModel.disconnect()
                    currentScreen = Screen.Scan 
                }
            )
        }
    }
}

// ==================== SCAN SCREEN ====================
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScanScreen(
    modifier: Modifier = Modifier,
    viewModel: BleViewModel,
    bleState: BleState,
    filteredDevices: List<BleDevice>,
    showDuplicates: Boolean,
    onDeviceClick: (BleDevice) -> Unit
) {
    val context = LocalContext.current

    val permissions = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.ACCESS_FINE_LOCATION)
    } else {
        listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
    }

    val launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { perms ->
        when {
            perms.values.all { it } -> viewModel.startDiscovery(context)
            perms[Manifest.permission.BLUETOOTH_SCAN] == false -> Log.e("BLE_ACTIVITY", "Bluetooth Scan permission denied")
            perms[Manifest.permission.BLUETOOTH_CONNECT] == false -> Log.e("BLE_ACTIVITY", "Bluetooth Connect permission denied")
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("BLE Scanner") },
                actions = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Giống nhau", style = MaterialTheme.typography.bodySmall)
                        Switch(
                            checked = showDuplicates, 
                            onCheckedChange = { viewModel.toggleShowDuplicates() }
                        )
                    }
                }
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = { 
                    if (bleState is BleState.Scanning) {
                        viewModel.stopScanning()
                    } else {
                        launcher.launch(permissions.toTypedArray())
                    }
                },
                containerColor = if (bleState is BleState.Scanning) 
                    MaterialTheme.colorScheme.error 
                else 
                    MaterialTheme.colorScheme.primary
            ) {
                Text(if (bleState is BleState.Scanning) "⏹" else "🔍")
            }
        }
    ) { padding ->
        Column(
            modifier = modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Status Card
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = when (bleState) {
                        is BleState.Connected -> MaterialTheme.colorScheme.primaryContainer
                        is BleState.Connecting -> MaterialTheme.colorScheme.tertiaryContainer
                        is BleState.Error -> MaterialTheme.colorScheme.errorContainer
                        is BleState.Scanning -> MaterialTheme.colorScheme.secondaryContainer
                        else -> MaterialTheme.colorScheme.surfaceVariant
                    }
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text("Status:", style = MaterialTheme.typography.labelMedium)
                    Text(
                        when (bleState) {
                            is BleState.Idle -> "Idle - Tap 🔍 to scan"
                            is BleState.Scanning -> "Scanning..."
                            is BleState.Connecting -> "Connecting..."
                            is BleState.Connected -> "Connected ✓"
                            is BleState.Disconnected -> "Disconnected"
                            is BleState.Error -> "Error: ${(bleState as BleState.Error).message}"
                        },
                        style = MaterialTheme.typography.bodyLarge
                    )
                }
            }

            // Device Count
            Text("Found ${filteredDevices.size} devices", style = MaterialTheme.typography.titleMedium)

            // Device List
            if (filteredDevices.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("No devices found", style = MaterialTheme.typography.titleMedium)
                        Text("Tap 🔍 to start scanning", style = MaterialTheme.typography.bodyMedium)
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(filteredDevices) { device ->
                        DeviceListItem(
                            device = device,
                            onClick = { onDeviceClick(device) }
                        )
                    }
                }
            }
        }
    }
}

// ==================== WIFI CONFIG SCREEN ====================
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WifiConfigScreen(
    modifier: Modifier = Modifier,
    device: BleDevice,
    bleState: BleState,
    viewModel: BleViewModel,
    onBack: () -> Unit
) {
    var ssidInput by remember { mutableStateOf("") }
    var passwordInput by remember { mutableStateOf("") }
    var sendStatus by remember { mutableStateOf<String?>(null) }
    val focusManager = LocalFocusManager.current

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Config WiFi") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Device Info Card
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text("Connected Device", style = MaterialTheme.typography.labelMedium)
                    Text(device.name, style = MaterialTheme.typography.titleLarge)
                    Text(device.address, style = MaterialTheme.typography.bodySmall)
                    Text("RSSI: ${device.rssi} dBm", style = MaterialTheme.typography.bodySmall)
                }
            }

            // Connection Status
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = if (bleState is BleState.Connected) 
                        MaterialTheme.colorScheme.primaryContainer 
                    else 
                        MaterialTheme.colorScheme.errorContainer
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text(
                        if (bleState is BleState.Connected) "✓ Connected" else "⚠ Not Connected",
                        style = MaterialTheme.typography.bodyLarge
                    )
                }
            }

            HorizontalDivider()

            // WiFi Form
            Text("WiFi Configuration", style = MaterialTheme.typography.titleMedium)

            OutlinedTextField(
                value = ssidInput,
                onValueChange = { ssidInput = it },
                label = { Text("SSID (Tên WiFi)") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                placeholder = { Text("VD: MyHomeWiFi") },
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Text,
                    imeAction = ImeAction.Next
                )
            )

            OutlinedTextField(
                value = passwordInput,
                onValueChange = { passwordInput = it },
                label = { Text("Password") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                placeholder = { Text("Nhập mật khẩu WiFi") },
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Password,
                    imeAction = ImeAction.Done
                ),
                keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() })
            )

            // Send Status
            sendStatus?.let { status ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(status, modifier = Modifier.padding(12.dp))
                }
            }

            Spacer(modifier = Modifier.weight(1f))

            // Action Buttons
            Button(
                onClick = {
                    if (ssidInput.isBlank()) {
                        sendStatus = "❌ Vui lòng nhập SSID"
                        return@Button
                    }
                    if (passwordInput.isBlank()) {
                        sendStatus = "❌ Vui lòng nhập Password"
                        return@Button
                    }
                    
                    viewModel.sendWifiConfig(ssidInput, passwordInput)
                    sendStatus = "✓ Đã gửi WiFi config đến ${device.name}"
                    
                    // Clear form after short delay
                    ssidInput = ""
                    passwordInput = ""
                    Log.d("BLE_WIFI", "Sent WiFi config to ${device.name}")
                },
                enabled = bleState is BleState.Connected,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Gửi WiFi Config")
            }

            Button(
                onClick = {
                    viewModel.sendScanCommand()
                    sendStatus = "✓ Đã gửi lệnh Scan"
                },
                enabled = bleState is BleState.Connected,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Gửi Scan Command")
            }

            if (bleState !is BleState.Connected) {
                Text(
                    "⚠ Thiết bị chưa kết nối. Quay lại và kết nối lại.",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
    }
}

// ==================== DEVICE ITEM ====================
@Composable
fun DeviceListItem(device: BleDevice, onClick: () -> Unit) {
    fun rssiToColor(rssi: Int): Color {
        return when {
            rssi > -60 -> Color(0xFF4CAF50)  // Green
            rssi > -70 -> Color(0xFFFFEB3B)  // Yellow
            rssi > -80 -> Color(0xFFFF9800)  // Orange
            else -> Color(0xFFF44336)        // Red
        }
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        onClick = onClick,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    device.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = rssiToColor(device.rssi)
                )
                Text(
                    device.address,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                // Signal strength bar
                Surface(
                    color = rssiToColor(device.rssi),
                    modifier = Modifier
                        .width(60.dp)
                        .height(4.dp)
                ) { }

                Text(
                    "Signal: ${device.rssi} dBm",
                    style = MaterialTheme.typography.bodySmall
                )
            }

            // Arrow indicator
            Text("→", style = MaterialTheme.typography.titleLarge)
        }
    }
}

fun timeAgo(timestamp: Long): String {
    val diff = System.currentTimeMillis() - timestamp
    return when {
        diff < 1000 -> "<1s"
        diff < 60000 -> "${diff / 1000}s"
        diff < 3600000 -> "${diff / 60000}m"
        else -> "${diff / 3600000}h"
    }
}