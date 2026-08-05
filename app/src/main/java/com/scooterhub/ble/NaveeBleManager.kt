package com.scooterhub.ble

import android.bluetooth.*
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.util.Log
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*

enum class ConnectionState { DISCONNECTED, SCANNING, CONNECTING, CONNECTED }

class NaveeBleManager(private val context: Context) {

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val prefs = context.getSharedPreferences("navee_ble", Context.MODE_PRIVATE)

    private var bluetoothGatt: BluetoothGatt? = null
    private var writeChar: BluetoothGattCharacteristic? = null
    private var notifyChar: BluetoothGattCharacteristic? = null
    private var writeJob: Job? = null

    private val writeQueue = Channel<ByteArray>(32)
    private val writeComplete = Channel<Unit>(1)

    private val _connectionState = MutableStateFlow(ConnectionState.DISCONNECTED)
    val connectionState: StateFlow<ConnectionState> = _connectionState

    private val _macAddress = MutableStateFlow<String?>(null)
    val macAddress: StateFlow<String?> = _macAddress

    private val _pid = MutableStateFlow<Int?>(null)
    val pid: StateFlow<Int?> = _pid

    private val _incomingFrames = MutableSharedFlow<NaveeProtocol.ParsedFrame>(extraBufferCapacity = 64)
    val incomingFrames: SharedFlow<NaveeProtocol.ParsedFrame> = _incomingFrames

    /** Every raw notification, undecoded — useful while reverse engineering CMD_BATTERY etc. */
    private val _rawFrames = MutableSharedFlow<ByteArray>(extraBufferCapacity = 64)
    val rawFrames: SharedFlow<ByteArray> = _rawFrames

    private fun adapter(): BluetoothAdapter? =
        (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter

    fun startScan() {
        val lastMac = prefs.getString("last_mac", null)
        val device = lastMac?.let { adapter()?.getRemoteDevice(it) }
        if (device != null) {
            connectTo(device)
        } else {
            startBleScan()
        }
    }

    /** Forget the cached MAC and force a fresh scan next time — use this if a saved
     *  address turns out to be stale or wrong. */
    fun forgetSavedDevice() {
        prefs.edit().remove("last_mac").apply()
    }

    @Suppress("MissingPermission")
    private fun startBleScan() {
        val scanner = adapter()?.bluetoothLeScanner ?: run {
            Log.e(TAG, "BLE scanner not available")
            return
        }
        _connectionState.value = ConnectionState.SCANNING
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        scanner.startScan(null, settings, scanCallback)
    }

    @Suppress("MissingPermission")
    fun disconnect() {
        writeJob?.cancel()
        bluetoothGatt?.disconnect()
        bluetoothGatt?.close()
        bluetoothGatt = null
        writeChar = null
        notifyChar = null
        _connectionState.value = ConnectionState.DISCONNECTED
        _macAddress.value = null
        _pid.value = null
    }

    fun send(data: ByteArray) {
        writeQueue.trySend(data)
    }

    private fun startWriteProcessor() {
        writeJob = scope.launch {
            for (data in writeQueue) {
                writeCharacteristicInternal(data)
                withTimeoutOrNull(1500) { writeComplete.receive() }
                delay(30) // pace writes; the scooter's BLE stack drops back-to-back writes
            }
        }
    }

    @Suppress("MissingPermission")
    private fun writeCharacteristicInternal(data: ByteArray) {
        val gatt = bluetoothGatt ?: return
        val char = writeChar ?: return
        char.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        char.value = data
        gatt.writeCharacteristic(char)
    }

    private val scanCallback = object : android.bluetooth.le.ScanCallback() {
        @Suppress("MissingPermission")
        override fun onScanResult(callbackType: Int, result: android.bluetooth.le.ScanResult) {
            val rawBytes = result.scanRecord?.bytes
            val pidValue = NaveeProtocol.extractPID(rawBytes)
            Log.i(
                TAG,
                "adv name=${result.device.name} addr=${result.device.address} rssi=${result.rssi} " +
                    "pidMatch=$pidValue raw=${rawBytes?.joinToString(" ") { "%02X".format(it) }}"
            )
            if (pidValue == null) return
            val device = result.device
            adapter()?.bluetoothLeScanner?.stopScan(this)
            _pid.value = pidValue
            _macAddress.value = device.address
            prefs.edit().putString("last_mac", device.address).apply()
            connectTo(device)
        }
    }

    @Suppress("MissingPermission")
    private fun connectTo(device: BluetoothDevice) {
        _connectionState.value = ConnectionState.CONNECTING
        Log.i(TAG, "connectGatt -> ${device.address}")
        bluetoothGatt = device.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
        scope.launch {
            delay(CONNECT_TIMEOUT_MS)
            if (_connectionState.value == ConnectionState.CONNECTING) {
                Log.e(TAG, "connectGatt timed out after ${CONNECT_TIMEOUT_MS}ms — no callback from Android at all. " +
                    "Likely wrong device matched, or scooter unreachable/asleep/already connected elsewhere.")
                disconnect()
            }
        }
    }

    private val gattCallback = object : BluetoothGattCallback() {
        @Suppress("MissingPermission")
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            Log.i(TAG, "onConnectionStateChange status=$status newState=$newState")
            when (newState) {
                BluetoothProfile.STATE_DISCONNECTED -> {
                    if (status != BluetoothGatt.GATT_SUCCESS) {
                        Log.e(TAG, "GATT error status=$status " +
                            "(133=generic/unreachable, 8=timeout, 19=peer terminated — often 'wrong device' or out of range)")
                    }
                    writeJob?.cancel()
                    _connectionState.value = ConnectionState.DISCONNECTED
                    gatt.close()
                    bluetoothGatt = null
                }
                BluetoothProfile.STATE_CONNECTED -> {
                    bluetoothGatt = gatt
                    gatt.requestMtu(247)
                }
            }
        }

        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
            gatt.discoverServices()
        }

        @Suppress("MissingPermission")
        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                Log.e(TAG, "Service discovery failed: $status")
                return
            }
            val service = gatt.getService(NaveeProtocol.SERVICE_UUID) ?: run {
                Log.e(TAG, "Navee service not found!")
                return
            }
            writeChar = service.getCharacteristic(NaveeProtocol.WRITE_CHAR_UUID)
            notifyChar = service.getCharacteristic(NaveeProtocol.NOTIFY_CHAR_UUID)
            notifyChar?.let { char ->
                gatt.setCharacteristicNotification(char, true)
                char.getDescriptor(NaveeProtocol.CCCD_UUID)?.let { descriptor ->
                    descriptor.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                    gatt.writeDescriptor(descriptor)
                }
            }
            _connectionState.value = ConnectionState.CONNECTED
            startWriteProcessor()
        }

        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            writeComplete.trySend(Unit)
        }

        override fun onCharacteristicWrite(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
            writeComplete.trySend(Unit)
        }

        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            val raw = characteristic.value ?: return
            _rawFrames.tryEmit(raw)
            NaveeProtocol.parseFrame(raw)?.let { _incomingFrames.tryEmit(it) }
        }
    }

    companion object {
        private const val TAG = "NaveeBLE"
        private const val CONNECT_TIMEOUT_MS = 15_000L
    }
}
