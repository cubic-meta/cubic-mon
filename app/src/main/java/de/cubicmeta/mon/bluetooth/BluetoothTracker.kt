package de.cubicmeta.mon.bluetooth

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHeadset
import android.bluetooth.BluetoothHearingAid
import android.bluetooth.BluetoothLeAudio
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/** What the Bluetooth page and the series source show live. */
data class BluetoothLive(val adapterOn: Boolean, val connected: Set<String>)

/**
 * The bridge between the Bluetooth stack and [BluetoothRepository]. While [sync] keeps it
 * active (indicator on, permission granted) it listens for connects, disconnects, battery
 * reports, profile and adapter changes, and once a minute it marks the connected devices as
 * seen and asks them for their battery level.
 *
 * Two non-SDK methods fill gaps the public API leaves: `BluetoothDevice.isConnected()` (which
 * devices are connected when the app starts) and `getBatteryLevel()` (the level shown in the
 * system's Bluetooth settings, before the next battery broadcast). Both are called through
 * reflection and may be blocked on a device; the public broadcasts still work then.
 *
 * Every Bluetooth call needs BLUETOOTH_CONNECT from API 31 on; [hasPermission] gates all of
 * them, hence the class-wide MissingPermission suppression.
 */
@SuppressLint("MissingPermission")
class BluetoothTracker(
    context: Context,
    private val repository: BluetoothRepository,
    private val clock: () -> Long,
    private val autoConnect: BtAutoConnectNotifier? = null,
) {
    private val app = context.applicationContext
    private val manager: BluetoothManager? = app.getSystemService(BluetoothManager::class.java)
    private val adapter: BluetoothAdapter? get() = manager?.adapter

    /** One writer at a time, in arrival order, so a connect is stored before its battery report. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

    private val proxies = ConcurrentHashMap<Int, BluetoothProfile>()

    private val _live = MutableStateFlow(BluetoothLive(adapterOn = false, connected = emptySet()))
    val live: StateFlow<BluetoothLive> = _live

    @Volatile
    private var active = false

    val supported: Boolean get() = adapter != null

    fun hasPermission(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            ContextCompat.checkSelfPermission(app, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    fun adapterOn(): Boolean = runCatching { adapter?.isEnabled == true }.getOrDefault(false)

    /**
     * Starts or stops listening to match [enabled] and the permission. Called once a minute by
     * the service, so a permission granted or revoked in between takes effect within a minute
     * (the UI also calls it right after a grant).
     */
    @Synchronized
    fun sync(enabled: Boolean) {
        val shouldRun = enabled && supported && hasPermission()
        if (shouldRun && !active) start() else if (!shouldRun && active) stop()
    }

    private fun start() {
        active = true
        val filter = IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
            addAction(ACTION_BATTERY_LEVEL_CHANGED)
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED)
            addAction(BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) addAction(BluetoothHearingAid.ACTION_CONNECTION_STATE_CHANGED)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) addAction(BluetoothLeAudio.ACTION_LE_AUDIO_CONNECTION_STATE_CHANGED)
        }
        // Exported: the Bluetooth stack runs as its own uid, not as system, so a not-exported
        // receiver would miss its broadcasts. All of these actions are protected broadcasts,
        // which no app can send.
        ContextCompat.registerReceiver(app, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
        bindProxies()
        scope.launch { refresh(staleEndMs = null) }
    }

    @Synchronized
    fun stop() {
        if (!active) return
        active = false
        runCatching { app.unregisterReceiver(receiver) }
        val adapter = adapter
        for ((profile, proxy) in proxies) runCatching { adapter?.closeProfileProxy(profile, proxy) }
        proxies.clear()
    }

    /** Called by the service once a minute: heartbeat, battery poll, and the listening state. */
    suspend fun everyMinute(enabled: Boolean, nowMs: Long) {
        sync(enabled)
        if (!active) return
        val connected = _live.value.connected
        repository.heartbeat(connected, nowMs)
        for (address in connected) {
            val device = remoteDevice(address) ?: continue
            readBatteryLevel(device)?.let { repository.onBattery(info(device), it, nowMs) }
        }
        repository.prune(nowMs)
    }

    /**
     * An ACL connect or disconnect, from the service's receiver or the manifest one (which also
     * fires while the service is not running). Returns the write, so a receiver can wait for it.
     */
    fun onAcl(device: BluetoothDevice, connected: Boolean): Job = scope.launch {
        if (!hasPermission()) return@launch
        val info = info(device)
        _live.update { live ->
            live.copy(adapterOn = adapterOn(), connected = if (connected) live.connected + info.address else live.connected - info.address)
        }
        if (!BluetoothStats.worthRecording(info)) return@launch
        val now = clock()
        if (connected) {
            val newSession = repository.onConnected(info, profilesOf(device), now)
            readBatteryLevel(device)?.let { repository.onBattery(info, it, now) }
            autoConnect?.onConnected(info, newSession)
        } else {
            repository.onDisconnected(info, now)
            autoConnect?.onDisconnected(info.address)
        }
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val device = IntentCompat.getParcelableExtra(intent, BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
            when (intent.action) {
                BluetoothDevice.ACTION_ACL_CONNECTED -> device?.let { onAcl(it, connected = true) }
                BluetoothDevice.ACTION_ACL_DISCONNECTED -> device?.let { onAcl(it, connected = false) }
                ACTION_BATTERY_LEVEL_CHANGED -> {
                    val level = intent.getIntExtra(EXTRA_BATTERY_LEVEL, -1)
                    if (device != null && level in 0..100) {
                        scope.launch {
                            val info = info(device)
                            if (BluetoothStats.worthRecording(info)) repository.onBattery(info, level, clock())
                        }
                    }
                }
                BluetoothAdapter.ACTION_STATE_CHANGED -> {
                    val state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
                    if (state == BluetoothAdapter.STATE_OFF) {
                        // ACL disconnects usually arrive first, but not always; end what is left now.
                        scope.launch { refresh(staleEndMs = clock()) }
                    } else if (state == BluetoothAdapter.STATE_ON) {
                        bindProxies()
                        scope.launch { refresh(staleEndMs = clock()) }
                    }
                    _live.update { it.copy(adapterOn = state == BluetoothAdapter.STATE_ON) }
                }
                else -> device?.let { d ->
                    // A profile connected or disconnected: store the device's current profile set.
                    scope.launch { repository.onProfiles(d.address, profilesOf(d)) }
                }
            }
        }
    }

    /** Reads what is connected now and reconciles the stored sessions with it. */
    private suspend fun refresh(staleEndMs: Long?) {
        if (!hasPermission()) return
        val devices = connectedDevices()
        val now = clock()
        _live.value = BluetoothLive(adapterOn(), devices.mapTo(HashSet()) { it.address })
        val recorded = devices.map { it to info(it) }.filter { (_, info) -> BluetoothStats.worthRecording(info) }
        repository.reconcile(recorded.associate { (device, info) -> info to profilesOf(device) }, now, staleEndMs)
        for ((device, info) in recorded) readBatteryLevel(device)?.let { repository.onBattery(info, it, now) }
    }

    /**
     * The devices connected right now: paired ones that report an ACL link, plus everything the
     * profile proxies and GATT list (covers devices whose `isConnected` is not reachable).
     */
    private fun connectedDevices(): List<BluetoothDevice> {
        val adapter = adapter ?: return emptyList()
        if (!adapterOn()) return emptyList()
        val result = LinkedHashMap<String, BluetoothDevice>()
        runCatching { adapter.bondedDevices }.getOrNull().orEmpty()
            .filter { isConnected(it) == true }
            .forEach { result[it.address] = it }
        for (proxy in proxies.values) runCatching { proxy.connectedDevices }.getOrNull().orEmpty().forEach { result[it.address] = it }
        runCatching { manager?.getConnectedDevices(BluetoothProfile.GATT) }.getOrNull().orEmpty().forEach { result[it.address] = it }
        return result.values.toList()
    }

    private fun profilesOf(device: BluetoothDevice): Int {
        var bits = 0
        for ((profile, proxy) in proxies) {
            val state = runCatching { proxy.getConnectionState(device) }.getOrDefault(BluetoothProfile.STATE_DISCONNECTED)
            if (state == BluetoothProfile.STATE_CONNECTED) bits = bits or profileBit(profile)
        }
        val gatt = runCatching { manager?.getConnectedDevices(BluetoothProfile.GATT) }.getOrNull().orEmpty()
        if (gatt.any { it.address == device.address }) bits = bits or BtProfile.GATT.bit
        return bits
    }

    private fun bindProxies() {
        val adapter = adapter ?: return
        val profiles = buildList {
            add(BluetoothProfile.A2DP)
            add(BluetoothProfile.HEADSET)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) add(BluetoothProfile.HEARING_AID)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(BluetoothProfile.LE_AUDIO)
        }
        for (profile in profiles) {
            if (proxies.containsKey(profile)) continue
            runCatching {
                adapter.getProfileProxy(
                    app,
                    object : BluetoothProfile.ServiceListener {
                        override fun onServiceConnected(p: Int, proxy: BluetoothProfile) {
                            if (!active) {
                                runCatching { adapter.closeProfileProxy(p, proxy) }
                                return
                            }
                            proxies[p] = proxy
                            // The first proxies arrive after the start refresh; look again.
                            scope.launch { refresh(staleEndMs = null) }
                        }

                        override fun onServiceDisconnected(p: Int) {
                            proxies.remove(p)
                        }
                    },
                    profile,
                )
            }
        }
    }

    private fun remoteDevice(address: String): BluetoothDevice? = runCatching { adapter?.getRemoteDevice(address) }.getOrNull()

    private fun info(device: BluetoothDevice) = BtDeviceInfo(
        address = device.address,
        name = runCatching { device.name }.getOrNull(),
        alias = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) runCatching { device.alias }.getOrNull() else null,
        majorClass = runCatching { device.bluetoothClass?.majorDeviceClass }.getOrNull(),
        type = runCatching { device.type }.getOrDefault(BluetoothDevice.DEVICE_TYPE_UNKNOWN),
        bonded = runCatching { device.bondState == BluetoothDevice.BOND_BONDED }.getOrDefault(false),
    )

    companion object {
        private const val TAG = "cubic-mon"

        /** `BluetoothDevice.ACTION_BATTERY_LEVEL_CHANGED`, hidden from the SDK but sent to apps with BLUETOOTH_CONNECT. */
        const val ACTION_BATTERY_LEVEL_CHANGED = "android.bluetooth.device.action.BATTERY_LEVEL_CHANGED"
        const val EXTRA_BATTERY_LEVEL = "android.bluetooth.device.extra.BATTERY_LEVEL"

        private fun profileBit(profile: Int): Int = when (profile) {
            BluetoothProfile.A2DP -> BtProfile.A2DP.bit
            BluetoothProfile.HEADSET -> BtProfile.HEADSET.bit
            BluetoothProfile.HEARING_AID -> BtProfile.HEARING_AID.bit
            BluetoothProfile.LE_AUDIO -> BtProfile.LE_AUDIO.bit
            else -> 0
        }

        private val isConnectedMethod by lazy {
            runCatching { BluetoothDevice::class.java.getMethod("isConnected") }
                .onSuccess { Log.i(TAG, "BluetoothDevice.isConnected() reachable") }
                .onFailure { Log.i(TAG, "BluetoothDevice.isConnected() not reachable", it) }
                .getOrNull()
        }

        private val batteryLevelMethod by lazy {
            runCatching { BluetoothDevice::class.java.getMethod("getBatteryLevel") }
                .onSuccess { Log.i(TAG, "BluetoothDevice.getBatteryLevel() reachable") }
                .onFailure { Log.i(TAG, "BluetoothDevice.getBatteryLevel() not reachable", it) }
                .getOrNull()
        }

        /** Null when the method is blocked on this device. */
        fun isConnected(device: BluetoothDevice): Boolean? =
            isConnectedMethod?.let { m -> runCatching { m.invoke(device) as Boolean }.getOrNull() }

        /** 0–100, or null when unknown (the method returns -1 / -100) or blocked. */
        fun readBatteryLevel(device: BluetoothDevice): Int? =
            batteryLevelMethod?.let { m -> runCatching { m.invoke(device) as Int }.getOrNull() }?.takeIf { it in 0..100 }
    }
}
