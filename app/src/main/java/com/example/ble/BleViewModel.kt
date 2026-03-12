package com.example.ble

import android.Manifest
import android.bluetooth.BluetoothDevice
import android.content.Context
import android.content.pm.PackageManager
import android.util.Log
import androidx.annotation.RequiresPermission
import androidx.core.app.ActivityCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed class BleState {
    object Idle : BleState()
    object Scanning : BleState()
    object Connecting : BleState()
    object Connected : BleState()
    object Disconnected : BleState()
    data class Error(val message: String) : BleState()
}

data class BleDevice(
    val bluetoothDevice: BluetoothDevice,
    val rssi: Int,
    val name: String,
    val address: String,
    val scanDate: Long = System.currentTimeMillis()
)

class BleViewModel : ViewModel() {
    private var bleManager: BleManager? = null
    private var bleScanner: BleScanner? = null

    // State for UI
    private val _bleState = MutableStateFlow<BleState>(BleState.Idle)
    val bleState: StateFlow<BleState> = _bleState.asStateFlow()

    // Discovered devices state
    private val _discoveredDevices = MutableStateFlow<List<BleDevice>>(emptyList())
    val discoveredDevices: StateFlow<List<BleDevice>> = _discoveredDevices.asStateFlow()

    // Selected device
    private val _selectedDevice = MutableStateFlow<BleDevice?>(null)
    val selectedDevice: StateFlow<BleDevice?> = _selectedDevice.asStateFlow()

    // Device filter state
    private val _showDuplicates = MutableStateFlow(false)
    val showDuplicates: StateFlow<Boolean> = _showDuplicates.asStateFlow()

    // Filtered devices - computed from discoveredDevices and showDuplicates
    private val _filteredDevices = MutableStateFlow<List<BleDevice>>(emptyList())
    val filteredDevices: StateFlow<List<BleDevice>> = _filteredDevices.asStateFlow()
    
    init {
        viewModelScope.launch {
            _discoveredDevices.collect { devices ->
                updateFilteredDevices(devices, _showDuplicates.value)
            }
        }
        viewModelScope.launch {
            _showDuplicates.collect { showDup ->
                updateFilteredDevices(_discoveredDevices.value, showDup)
            }
        }
    }
    
    private fun updateFilteredDevices(devices: List<BleDevice>, showDuplicates: Boolean) {
        _filteredDevices.value = if (showDuplicates) {
            devices
        } else {
            devices.groupBy { it.address }
                .values
                .map { group -> group.maxByOrNull { it.rssi }!! }
                .sortedByDescending { it.rssi }
        }
    }
    
    // Connection callback for BleManager
    private val connectionCallback = object : BleConnectionCallback {
        override fun onConnected() {
            viewModelScope.launch {
                _bleState.value = BleState.Connected
                Log.d("BLE_VIEWMODEL", "✅ Connected successfully")
            }
        }

        override fun onDisconnected() {
            viewModelScope.launch {
                _bleState.value = BleState.Disconnected
                _selectedDevice.value = null
                Log.d("BLE_VIEWMODEL", "Disconnected")
            }
        }

        override fun onConnectionFailed(error: String) {
            viewModelScope.launch {
                _bleState.value = BleState.Error(error)
                _selectedDevice.value = null
                Log.e("BLE_VIEWMODEL", "Connection failed: $error")
            }
        }

        override fun onServicesDiscovered() {
            Log.d("BLE_VIEWMODEL", "Services discovered - ready to communicate")
        }
    }

    @RequiresPermission(Manifest.permission.BLUETOOTH_SCAN)
    fun startDiscovery(context: Context) {
        if (ActivityCompat.checkSelfPermission(
                context, 
                Manifest.permission.BLUETOOTH_SCAN
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            _bleState.value = BleState.Error("Bluetooth Scan permission not granted")
            return
        }

        viewModelScope.launch {
            _discoveredDevices.value = emptyList()
            _bleState.value = BleState.Scanning
            
            bleScanner = BleScanner(context, 
                { device, rssi -> addDevice(device, rssi) }, 
                { current, max -> Log.d("BLE_VIEWMODEL", "Scan progress: $current/$max retries") }
            )
            bleScanner?.startScanning()
        }
    }

    private fun addDevice(device: BluetoothDevice, rssi: Int) {
        val deviceName = device.name ?: device.address

        val bleDevice = BleDevice(
            bluetoothDevice = device,
            rssi = rssi,
            name = deviceName,
            address = device.address,
            scanDate = System.currentTimeMillis()
        )

        viewModelScope.launch {
            _discoveredDevices.value = _discoveredDevices.value + bleDevice
            Log.d("BLE_VIEWMODEL", "Added device: $deviceName (RSSI: $rssi)")
        }
    }

    fun selectDevice(device: BleDevice, context: Context) {
        if (ActivityCompat.checkSelfPermission(
                context, 
                Manifest.permission.BLUETOOTH_CONNECT
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            _bleState.value = BleState.Error("Bluetooth Connect permission not granted")
            return
        }

        viewModelScope.launch {
            // Cancel previous connection if any
            bleManager?.disconnect()
            
            // Set states
            _selectedDevice.value = device
            _bleState.value = BleState.Connecting
            
            // Create new BleManager and set callback
            bleManager = BleManager(context, device.bluetoothDevice).apply {
                setConnectionCallback(connectionCallback)
            }
            
            Log.d("BLE_VIEWMODEL", "Connecting to ${device.name}...")
            
            // Start connection (async - will update state via callback)
            bleManager?.connect()
        }
    }

    fun stopScanning() {
        bleScanner?.stopScanning()
        Log.d("BLE_VIEWMODEL", "Stop scanning requested")
        _bleState.value = BleState.Idle
    }

    fun sendWifiConfig(ssid: String, pass: String) {
        val currentManager = bleManager ?: run {
            Log.e("BLE_VIEWMODEL", "No BLE manager available")
            _bleState.value = BleState.Error("No device connected")
            return
        }

        if (!currentManager.isConnected) {
            _bleState.value = BleState.Error("Device not connected")
            return
        }

        viewModelScope.launch {
            // 1. Đóng gói SSID (Tag: 0x02)
            val ssidBytes = ssid.toByteArray()
            val ssidPacket = createPacket(BleConstants.TAG_SSID, ssidBytes)
            val ssidSent = currentManager.sendData(ssidPacket)
            
            // Small delay between packets
            kotlinx.coroutines.delay(100)
            
            // 2. Đóng gói Password (Tag: 0x03)
            val passBytes = pass.toByteArray()
            val passPacket = createPacket(BleConstants.TAG_PASSWORD, passBytes)
            val passSent = currentManager.sendData(passPacket)

            if (ssidSent && passSent) {
                Log.d("BLE_VIEWMODEL", "✅ Sent WiFi config: SSID=$ssid, PASS=<hidden>")
            } else {
                Log.e("BLE_VIEWMODEL", "Failed to send WiFi config")
                _bleState.value = BleState.Error("Failed to send WiFi config")
            }
        }
    }

    fun sendScanCommand() {
        val currentManager = bleManager ?: run {
            Log.e("BLE_VIEWMODEL", "No BLE manager available")
            _bleState.value = BleState.Error("No device connected")
            return
        }

        if (!currentManager.isConnected) {
            _bleState.value = BleState.Error("Device not connected")
            return
        }

        val content = "scan".toByteArray()
        val packet = createPacket(BleConstants.TAG_SCAN, content)
        val sent = currentManager.writePacket(packet)
        
        if (sent) {
            Log.d("BLE_VIEWMODEL", "✅ Sent scan command")
        } else {
            Log.e("BLE_VIEWMODEL", "Failed to send scan command")
        }
    }

    fun sendCommand(tagId: Int, content: String) {
        val currentManager = bleManager ?: run {
            Log.e("BLE_VIEWMODEL", "No BLE manager available")
            return
        }

        if (!currentManager.isConnected) {
            _bleState.value = BleState.Error("Device not connected")
            return
        }

        val contentBytes = content.toByteArray()
        val packet = createPacket(tagId, contentBytes)
        currentManager.writePacket(packet)
        Log.d("BLE_VIEWMODEL", "Sent command tag=$tagId, content=$content")
    }

    private fun createPacket(tag: Int, content: ByteArray): ByteArray {
        val packet = ByteArray(2 + content.size)
        packet[0] = tag.toByte()
        packet[1] = ((content.size shl 1) or 0).toByte()
        System.arraycopy(content, 0, packet, 2, content.size)
        return packet
    }

    fun checkConnection(): Boolean = bleManager?.isConnected == true

    fun disconnect() {
        bleManager?.disconnect()
        bleManager = null
        _selectedDevice.value = null
        _bleState.value = BleState.Disconnected
        Log.d("BLE_VIEWMODEL", "Disconnected from device")
    }

    fun toggleShowDuplicates() {
        viewModelScope.launch {
            _showDuplicates.value = !_showDuplicates.value
        }
    }

    override fun onCleared() {
        super.onCleared()
        bleManager?.disconnect()
        bleScanner?.stopScanning()
    }
}