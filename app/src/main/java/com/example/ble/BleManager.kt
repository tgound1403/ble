package com.example.ble

import android.Manifest
import android.bluetooth.*
import android.content.Context
import android.content.pm.PackageManager
import android.util.Log
import androidx.core.app.ActivityCompat
import java.util.UUID

// Constants
object BleConstants {
    const val SERVICE_UUID = "000018AA-0000-1000-8000-00805F9B34FB"
    const val CHAR_UUID = "00002AAA-0000-1000-8000-00805F9B34FB"
    const val TAG_SCAN = 0x01
    const val TAG_SSID = 0x02
    const val TAG_PASSWORD = 0x03
    const val TAG_CSTATE = 0x05
}

// Connection state callback
interface BleConnectionCallback {
    fun onConnected()
    fun onDisconnected()
    fun onConnectionFailed(error: String)
    fun onServicesDiscovered()
}

class BleManager(val context: Context, private val device: BluetoothDevice) {
    private var gatt: BluetoothGatt? = null
    private var cachedService: BluetoothGattService? = null
    private var cachedCharacteristic: BluetoothGattCharacteristic? = null
    private var connectionCallback: BleConnectionCallback? = null
    
    // Connection state
    private var _isConnected = false
    val isConnected: Boolean get() = _isConnected

    fun setConnectionCallback(callback: BleConnectionCallback) {
        this.connectionCallback = callback
    }

    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            Log.d("BLE_MANAGER", "Connection state changed: status=$status, newState=$newState")
            
            when (newState) {
                BluetoothProfile.STATE_CONNECTED -> {
                    _isConnected = true
                    this@BleManager.gatt = gatt
                    
                    if (ActivityCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) 
                        == PackageManager.PERMISSION_GRANTED) {
                        Log.d("BLE_MANAGER", "Connected to ${device.name}, discovering services...")
                        gatt.discoverServices()
                        connectionCallback?.onConnected()
                    }
                }
                BluetoothProfile.STATE_DISCONNECTED -> {
                    _isConnected = false
                    Log.d("BLE_MANAGER", "Disconnected from ${device.name}")
                    connectionCallback?.onDisconnected()
                    cleanup()
                }
            }
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS) {
                Log.d("BLE_MANAGER", "Services discovered successfully")
                
                // Cache service và characteristic
                cachedService = gatt.getService(UUID.fromString(BleConstants.SERVICE_UUID))
                cachedCharacteristic = cachedService?.getCharacteristic(UUID.fromString(BleConstants.CHAR_UUID))
                
                if (cachedCharacteristic != null && 
                    ActivityCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT)
                    == PackageManager.PERMISSION_GRANTED) {
                    gatt.setCharacteristicNotification(cachedCharacteristic!!, true)
                    Log.d("BLE_MANAGER", "Characteristic notification enabled")
                }
                
                connectionCallback?.onServicesDiscovered()
            } else {
                Log.e("BLE_MANAGER", "Service discovery failed: status=$status")
            }
        }

        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            val data = characteristic.value
            Log.d("BLE_DATA", "Received: ${data.contentToString()}")
        }

        override fun onCharacteristicWrite(gatt: BluetoothGatt?, characteristic: BluetoothGattCharacteristic?, status: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS) {
                Log.d("BLE_MANAGER", "Characteristic write successful")
            } else {
                Log.e("BLE_MANAGER", "Characteristic write failed: status=$status")
            }
        }
    }

    fun connect() {
        if (ActivityCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) 
            != PackageManager.PERMISSION_GRANTED) {
            Log.e("BLE_MANAGER", "BLUETOOTH_CONNECT permission not granted")
            connectionCallback?.onConnectionFailed("BLUETOOTH_CONNECT permission not granted")
            return
        }
        
        if (_isConnected) {
            Log.w("BLE_MANAGER", "Already connected")
            connectionCallback?.onConnected()
            return
        }
        
        Log.d("BLE_MANAGER", "Connecting to ${device.name}...")
        device.connectGatt(context, false, gattCallback)
    }

    fun writeData(tagId: Int, content: String): Boolean {
        if (!_isConnected || cachedCharacteristic == null) {
            Log.e("BLE_MANAGER", "Not connected or characteristic not available")
            return false
        }

        val contentBytes = content.toByteArray()
        val packet = ByteArray(2 + contentBytes.size)
        packet[0] = tagId.toByte()
        packet[1] = ((contentBytes.size shl 1) or 0).toByte()
        System.arraycopy(contentBytes, 0, packet, 2, contentBytes.size)

        cachedCharacteristic?.value = packet
        
        if (ActivityCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) 
            == PackageManager.PERMISSION_GRANTED) {
            gatt?.writeCharacteristic(cachedCharacteristic)
            Log.d("BLE_MANAGER", "Sent: tag=$tagId, content=$content")
            return true
        }
        return false
    }

    fun writePacket(packet: ByteArray): Boolean {
        if (!_isConnected || cachedCharacteristic == null) {
            Log.e("BLE_MANAGER", "Not connected or characteristic not available")
            return false
        }

        cachedCharacteristic?.value = packet
        
        if (ActivityCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) 
            == PackageManager.PERMISSION_GRANTED) {
            gatt?.writeCharacteristic(cachedCharacteristic)
            return true
        }
        return false
    }

    fun sendData(data: ByteArray): Boolean {
        if (!_isConnected || cachedCharacteristic == null) {
            Log.e("BLE_MANAGER", "Not connected or characteristic not available")
            return false
        }

        cachedCharacteristic?.value = data
        
        if (ActivityCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) 
            == PackageManager.PERMISSION_GRANTED) {
            gatt?.writeCharacteristic(cachedCharacteristic)
            return true
        }
        return false
    }

    fun disconnect() {
        Log.d("BLE_MANAGER", "Disconnecting...")
        _isConnected = false
        gatt?.let {
            try {
                if (ActivityCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) 
                    == PackageManager.PERMISSION_GRANTED) {
                    it.disconnect()
                    it.close()
                }
            } catch (e: Exception) {
                Log.e("BLE_MANAGER", "Error disconnecting: ${e.message}")
            }
            gatt = null
        }
        cleanup()
    }

    private fun cleanup() {
        cachedService = null
        cachedCharacteristic = null
    }

    fun getCachedService(): BluetoothGattService? = cachedService
}