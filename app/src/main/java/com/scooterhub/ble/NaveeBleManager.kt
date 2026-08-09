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

    private val _rawFrames = MutableSharedFlow<ByteArray>(extraBufferCapacity = 64)
    val rawFrames: SharedFlow<ByteArray> = _rawFrames

    private val _debugLog = MutableSharedFlow<String>(extraBufferCapacity = 128)
    val debugLog: SharedFlow<String> = _debugLog

    private fun log(msg: String) {
        Log.i(TAG, msg)
        _debugLog.tryEmit(msg)
    }

    fun uiLog(msg: String) = log(msg)

    private fun adapter(): BluetoothAdapter? =
        (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter

    fun startScan() {
        if (_connectionState.value != ConnectionState.DISCONNECTED) {
            log("startScan ignored: already ${_connectionState.value}")
            return
        }
        val lastMac = prefs.getString("last_mac", null)
        val device = lastMac?.let { adapter()?.getRemoteDevice(it) }
        log("startScan: lastMac=$lastMac")
        if (device != null) {
            connectTo(device)
        } else {
            startBleScan()
        }
    }

    fun forgetSavedDevice() {
        prefs.edit().remove("last_mac").apply()
        log("forgot saved device")
    }

    @Suppress("MissingPermission")
    private fun startBleScan() {
        val btAdapter = adapter()
        if (btAdapter == null) {
            log("ERROR: BluetoothAdapter is null — Bluetooth not supported?")
            return
        }
        if (!btAdapter.isEnabled) {
            log("ERROR: Bluetooth is turned OFF on this phone. Turn it on and try again.")
            return
        }
        val scanner = btAdapter.bluetoothLeScanner
        if (scanner == null) {
            log("ERROR: bluetoothLeScanner is null (BT off or adapter in a bad state)")
            return
        }
        log("starting BLE scan...")
        _connectionState.value = ConnectionState.SCANNING
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        scanner.startScan(null, settings, scanCallback)

        scope.launch {
            delay(SCAN_TIMEOUT_MS)
            if (_connectionState.value == ConnectionState.SCANNING) {
                log("scan timed out after ${SCAN_TIMEOUT_MS}ms with no PID match — see adv lines above. " +
                    "Either the scooter isn't advertising (screen asleep / already paired elsewhere) or our PID filter is wrong.")
                btAdapter.bluetoothLeScanner?.stopScan(scanCallback)
                _connectionState.value = ConnectionState.DISCONNECTED
            }
        }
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

    private val statusRequestBytes = NaveeProtocol.statusRequest()

    fun send(data: ByteArray) {
        if (!data.contentEquals(statusRequestBytes)) {
            log("SEND queued: ${data.joinToString(" ") { "%02X".format(it) }}")
        }
        writeQueue.trySend(data)
    }

    private fun startWriteProcessor() {
        writeJob = scope.launch {
            for (data in writeQueue) {
                writeCharacteristicInternal(data)
                delay(30) // pace writes; the scooter's BLE stack drops back-to-back writes
            }
        }
    }

    @Suppress("MissingPermission")
    private fun writeCharacteristicInternal(data: ByteArray) {
        val gatt = bluetoothGatt ?: run {
            log("ERROR: write attempted but bluetoothGatt is null")
            return
        }
        val char = writeChar ?: run {
            log("ERROR: write attempted but writeChar is null")
            return
        }
        char.writeType = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        char.value = data
        val ok = gatt.writeCharacteristic(char)
        if (!ok) log("ERROR: gatt.writeCharacteristic() returned false for ${data.joinToString(" ") { "%02X".format(it) }}")
    }

    private val scanCallback = object : android.bluetooth.le.ScanCallback() {
        @Suppress("MissingPermission")
        override fun onScanResult(callbackType: Int, result: android.bluetooth.le.ScanResult) {
            val device = result.device
            val name = device.name ?: return

            if (!name.startsWith("Navee", ignoreCase = true) &&
                !name.startsWith("NV", ignoreCase = true) &&
                !name.startsWith("ST3", ignoreCase = true)
            ) {
                return
            }

            log("FOUND: name=$name addr=${device.address}")
            adapter()?.bluetoothLeScanner?.stopScan(this)
            _macAddress.value = device.address
            prefs.edit().putString("last_mac", device.address).apply()
            connectTo(device)
        }

        override fun onScanFailed(errorCode: Int) {
            log("ERROR: scan failed, errorCode=$errorCode " +
                "(1=already started, 2=app registration failed, 3=internal error, 4=feature unsupported, 5=too many scans)")
            _connectionState.value = ConnectionState.DISCONNECTED
        }
    }

    @Suppress("MissingPermission")
    private fun connectTo(device: BluetoothDevice) {
        _connectionState.value = ConnectionState.CONNECTING
        log("connectGatt -> ${device.address}")
        bluetoothGatt = device.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
        scope.launch {
            delay(CONNECT_TIMEOUT_MS)
            if (_connectionState.value == ConnectionState.CONNECTING) {
                log("ERROR: connectGatt timed out after ${CONNECT_TIMEOUT_MS}ms — no callback from Android at all. " +
                    "Likely wrong device matched, or scooter unreachable/asleep/already connected elsewhere.")
                disconnect()
            }
        }
    }

    private val gattCallback = object : BluetoothGattCallback() {
        @Suppress("MissingPermission")
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            log("onConnectionStateChange status=$status newState=$newState")
            when (newState) {
                BluetoothProfile.STATE_DISCONNECTED -> {
                    if (status != BluetoothGatt.GATT_SUCCESS) {
                        log("ERROR: GATT error status=$status " +
                            "(133=generic/unreachable, 8=timeout, 19=peer terminated — often 'wrong device' or out of range)")
                    }
                    writeJob?.cancel()
                    _connectionState.value = ConnectionState.DISCONNECTED
                    gatt.close()
                    bluetoothGatt = null
                }
                BluetoothProfile.STATE_CONNECTED -> {
                    log("GATT connected, requesting MTU...")
                    bluetoothGatt = gatt
                    gatt.requestMtu(247)
                }
            }
        }

        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
            log("MTU changed to $mtu (status=$status), discovering services...")
            gatt.discoverServices()
            scope.launch {
                delay(SERVICE_DISCOVERY_TIMEOUT_MS)
                if (_connectionState.value == ConnectionState.CONNECTING) {
                    log("ERROR: discoverServices() never called back after ${SERVICE_DISCOVERY_TIMEOUT_MS}ms. " +
                        "Known Android issue with stale GATT cache — disconnecting so you can retry.")
                    disconnect()
                }
            }
        }

        @Suppress("MissingPermission")
        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                log("ERROR: service discovery failed, status=$status")
                return
            }
            log("services discovered: ${gatt.services.joinToString(", ") { it.uuid.toString() }}")
            val service = gatt.getService(NaveeProtocol.SERVICE_UUID) ?: run {
                log("ERROR: Navee service ${NaveeProtocol.SERVICE_UUID} not found among discovered services!")
                return
            }
            writeChar = service.getCharacteristic(NaveeProtocol.WRITE_CHAR_UUID)
            notifyChar = service.getCharacteristic(NaveeProtocol.NOTIFY_CHAR_UUID)
            if (writeChar == null) log("ERROR: write characteristic ${NaveeProtocol.WRITE_CHAR_UUID} not found")
            if (notifyChar == null) log("ERROR: notify characteristic ${NaveeProtocol.NOTIFY_CHAR_UUID} not found")
            log("bondState=${gatt.device.bondState} (10=NONE, 11=BONDING, 12=BONDED)")

            // NOTE: We deliberately do NOT write the CCCD descriptor here. On this device,
            // notifications already flow without it (almost certainly because the CCCD
            // subscription persisted server-side from an earlier bonded session via the
            // official app). Writing it anyway causes a real problem: this device's
            // GATT server accepts the write locally (writeDescriptor() returns true) but
            // never sends back a response, which permanently jams Android's single-operation
            // GATT queue — every subsequent writeCharacteristic() call then fails with
            // "returned false" for the rest of the connection. setCharacteristicNotification
            // is purely local (routes incoming notifications to onCharacteristicChanged) and
            // needs no remote round-trip, so it's safe on its own.
            notifyChar?.let { char -> gatt.setCharacteristicNotification(char, true) }

            // Encryption-elevation poke: on a bonded-but-not-yet-encrypted-this-session
            // connection, writes can silently fail at the Android API level (returned false)
            // until the link is encrypted. A GATT read is the standard trick to make Android
            // silently re-negotiate encryption using the stored bond key (no pairing dialog,
            // since we're already bonded) before we start hammering it with writes.
            val readTarget = writeChar ?: notifyChar
            if (readTarget != null) {
                val readOk = gatt.readCharacteristic(readTarget)
                log("encryption-elevation read attempt returned $readOk")
            } else {
                log("no characteristic available for encryption-elevation read")
            }

            log("connected + subscribed, starting write queue")
            _connectionState.value = ConnectionState.CONNECTED
            startWriteProcessor()
        }

        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            log("onDescriptorWrite status=$status")
            writeComplete.trySend(Unit)
        }

        @Suppress("DEPRECATION")
        override fun onCharacteristicRead(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
            log("onCharacteristicRead status=$status " +
                "(0=success — encryption should be settled now; 5/8/15=auth/encryption error; " +
                "other=may just mean READ isn't supported, that's fine too)")
        }

        override fun onCharacteristicWrite(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                log("ERROR: characteristic write failed, status=$status")
            }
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
        private const val SCAN_TIMEOUT_MS = 20_000L
        private const val SERVICE_DISCOVERY_TIMEOUT_MS = 10_000L
    }
}
