package io.github.kifkif_scrapbook.sync

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

sealed interface LanStatus {
    /** The app is in the background: nothing is running. */
    data object Off : LanStatus
    data object NotPaired : LanStatus
    data object NotOnWifi : LanStatus
    /** Announcing ourselves and looking for the friend's phone on this Wi-Fi. */
    data object Looking : LanStatus
    /** The paired friend's phone is on this Wi-Fi right now. */
    data object FriendHere : LanStatus
    data class Failed(val message: String) : LanStatus
}

data class LanState(
    val status: LanStatus = LanStatus.Off,
    /** When the current search started (elapsedRealtime), to show a hint if it takes long. */
    val lookingSinceMs: Long = 0L
)

/** Where the friend's phone can be reached. */
data class FriendEndpoint(val host: InetAddress, val port: Int, val serviceName: String, val nonce: String)

sealed interface SyncStatus {
    data object Idle : SyncStatus
    data object Syncing : SyncStatus
    data class Done(val atMs: Long) : SyncStatus
    data class Failed(val message: String) : SyncStatus
}

/**
 * Finds the paired friend's phone on the same Wi-Fi network and exchanges collections.
 *
 * Uses Android's standard local-network discovery (mDNS / DNS-SD, like printers
 * and Chromecasts). Each phone announces a "_kifkif._tcp" service with:
 *   n = a random number, new every time the app opens
 *   t = proof = HMAC-SHA256(shared key, "kifkif-lan-v1|" + n), shortened
 * Only a phone holding the same pairing key can compute the proof, so we
 * recognize our friend without revealing anything to other devices: they only
 * see "a KifKif phone" and a random-looking value that changes every time.
 *
 * Syncing: when the friend is found, the phone with the smaller random number
 * connects and sends its encrypted collection ([Snapshot]). The other phone
 * decrypts and checks ALL of it before answering with its own, so a stranger who
 * connects gets nothing back. Each phone then replaces its copy of the friend's
 * collection. Runs only while the app is open.
 */
class LanSync private constructor(context: Context) {

    companion object {
        private const val TAG = "KifKifLan"
        private const val SERVICE_TYPE = "_kifkif._tcp"
        private const val SERVICE_NAME = "KifKif"
        private const val PROTOCOL_VERSION = "1"
        private const val PROOF_LABEL = "kifkif-lan-v1|"
        private const val NONCE_BYTES = 8
        private const val PROOF_BYTES = 8
        private const val RESTART_DEBOUNCE_MS = 1_500L
        private const val CONNECT_TIMEOUT_MS = 5_000
        private const val SYNC_SOON_DELAY_MS = 5_000L
        /** While both phones stay on the same network, sync again regularly (only one phone does it). */
        private const val RESYNC_EVERY_MS = 20 * 60_000L
        /** Max wait for the next piece of data before giving up. */
        private const val READ_TIMEOUT_MS = 30_000

        @Volatile private var instance: LanSync? = null

        fun get(context: Context): LanSync =
            instance ?: synchronized(this) {
                instance ?: LanSync(context.applicationContext).also { instance = it }
            }
    }

    private val appContext = context.applicationContext
    private val nsd = appContext.getSystemService(Context.NSD_SERVICE) as NsdManager
    private val connectivity = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private val pairingStore = PairingStore(appContext)
    private val friendStore = FriendStore.get(appContext)
    private val main = Handler(Looper.getMainLooper())

    private val _state = MutableStateFlow(LanState())
    val state: StateFlow<LanState> = _state.asStateFlow()

    private val _sync = MutableStateFlow<SyncStatus>(SyncStatus.Idle)
    val sync: StateFlow<SyncStatus> = _sync.asStateFlow()

    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var acceptJob: Job? = null
    /** Only one exchange at a time (auto, button, or incoming). */
    private val busy = AtomicBoolean(false)

    /** The friend's address while they're on this Wi-Fi, for the sync step. */
    @Volatile var friend: FriendEndpoint? = null
        private set

    private var wanted = false          // someone (screen or background service) needs syncing
    /** Who needs syncing right now: "ui" (KifKif on screen) and/or "service" (background sync). */
    private val holders = mutableSetOf<String>()
    /** True while KifKif is on screen: then new items show in the app, no notification needed. */
    @Volatile var appVisible = false
        private set
    private var active = false          // announcing + discovering right now
    private var key: ByteArray? = null
    private var myNonce: String = ""
    private var server: ServerSocket? = null
    private var registration: NsdManager.RegistrationListener? = null
    private var discovery: NsdManager.DiscoveryListener? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    @Volatile private var currentNetwork: Network? = null
    private val resolveQueue = ArrayDeque<NsdServiceInfo>()
    private var resolving = false
    /** Increases on every restart, so late callbacks from an old run are ignored. */
    private var generation = 0

    // ------------------------------------------------------------ public API (main thread)

    /** The app came to the foreground. */
    /**
     * [who] needs syncing: "ui" when KifKif is on screen, "service" for background sync.
     * Discovery runs while at least one of them holds it. Main thread.
     */
    fun acquire(who: String) {
        holders.add(who)
        appVisible = "ui" in holders
        start()
    }

    /** [who] doesn't need syncing anymore. Main thread. */
    fun release(who: String) {
        holders.remove(who)
        appVisible = "ui" in holders
        if (holders.isEmpty()) stop()
    }

    private fun start() {
        if (wanted) return
        wanted = true
        watchNetwork()
        restart()
    }

    private fun stop() {
        if (!wanted) return
        wanted = false
        unwatchNetwork()
        teardown()
        _state.value = LanState(LanStatus.Off)
    }

    /**
     * The local collection changed: if the friend is reachable, sync after a few
     * seconds (waiting a little groups several quick changes into one sync).
     */
    fun syncSoon() {
        main.removeCallbacks(syncSoonRunnable)
        main.postDelayed(syncSoonRunnable, SYNC_SOON_DELAY_MS)
    }

    private val syncSoonRunnable = Runnable { syncNow() }

    /** Pairing changed (paired or unpaired), or the user tapped "Try again". */
    fun refresh() {
        if (wanted) restart()
    }

    /** "Sync now" button: exchange collections with the friend if they're on this Wi-Fi. */
    fun syncNow() {
        val f = friend ?: return
        val k = key ?: return
        startOutgoing(f, k)
    }

    // ------------------------------------------------------------ setup / teardown

    private fun restart() {
        teardown()
        if (!wanted) return

        val k = pairingStore.load()
        if (k == null) {
            _state.value = LanState(LanStatus.NotPaired)
            return
        }
        if (!isOnWifi()) {
            _state.value = LanState(LanStatus.NotOnWifi)
            return
        }
        key = k.key
        generation++
        val gen = generation
        myNonce = randomHex(NONCE_BYTES)

        try {
            // Our friend connects to this port to exchange collections.
            val socket = ServerSocket(0)
            server = socket
            acceptJob = io.launch { acceptLoop(socket, k.key) }

            val info = NsdServiceInfo().apply {
                serviceName = SERVICE_NAME
                serviceType = SERVICE_TYPE
                port = socket.localPort
                setAttribute("v", PROTOCOL_VERSION)
                setAttribute("n", myNonce)
                setAttribute("t", proof(k.key, myNonce))
            }
            val reg = registrationListener(gen)
            registration = reg
            nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, reg)

            val disc = discoveryListener(gen)
            discovery = disc
            nsd.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, disc)

            active = true
            _state.value = LanState(LanStatus.Looking, SystemClock.elapsedRealtime())
            Log.i(TAG, "Looking for friend on Wi-Fi")
        } catch (e: Exception) {
            Log.w(TAG, "Start failed: ${e.javaClass.simpleName}")
            teardown()
            _state.value = LanState(LanStatus.Failed("Couldn't start looking on this Wi-Fi. Try again."))
        }
    }

    private fun teardown() {
        generation++
        main.removeCallbacksAndMessages(null)
        registration?.let { runCatching { nsd.unregisterService(it) } }
        registration = null
        discovery?.let { runCatching { nsd.stopServiceDiscovery(it) } }
        discovery = null
        server?.let { runCatching { it.close() } } // also ends the accept loop
        server = null
        acceptJob?.cancel()
        acceptJob = null
        resolveQueue.clear()
        resolving = false
        friend = null
        key = null
        active = false
    }

    // ------------------------------------------------------------ discovery

    private fun registrationListener(gen: Int) = object : NsdManager.RegistrationListener {
        override fun onServiceRegistered(info: NsdServiceInfo) {}
        override fun onServiceUnregistered(info: NsdServiceInfo) {}
        override fun onRegistrationFailed(info: NsdServiceInfo, errorCode: Int) {
            main.post { if (gen == generation) failed("announce", errorCode) }
        }
        override fun onUnregistrationFailed(info: NsdServiceInfo, errorCode: Int) {}
    }

    private fun discoveryListener(gen: Int) = object : NsdManager.DiscoveryListener {
        override fun onDiscoveryStarted(serviceType: String) {}
        override fun onDiscoveryStopped(serviceType: String) {}

        override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
            main.post { if (gen == generation) failed("search", errorCode) }
        }

        override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}

        override fun onServiceFound(info: NsdServiceInfo) {
            main.post {
                if (gen != generation) return@post
                if (!info.serviceType.orEmpty().contains(SERVICE_TYPE)) return@post
                resolveQueue.addLast(info)
                resolveNext(gen)
            }
        }

        override fun onServiceLost(info: NsdServiceInfo) {
            main.post {
                if (gen != generation) return@post
                if (friend?.serviceName == info.serviceName) {
                    friend = null
                    _state.value = LanState(LanStatus.Looking, SystemClock.elapsedRealtime())
                    Log.i(TAG, "Friend left this Wi-Fi")
                }
            }
        }
    }

    /** Android (before 14) can only resolve one service at a time, so we queue them. */
    @Suppress("DEPRECATION")
    private fun resolveNext(gen: Int) {
        if (resolving || gen != generation) return
        val next = resolveQueue.removeFirstOrNull() ?: return
        resolving = true
        nsd.resolveService(next, object : NsdManager.ResolveListener {
            override fun onServiceResolved(info: NsdServiceInfo) {
                main.post {
                    if (gen != generation) return@post
                    resolving = false
                    checkCandidate(info)
                    resolveNext(gen)
                }
            }

            override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
                main.post {
                    if (gen != generation) return@post
                    resolving = false
                    if (errorCode == NsdManager.FAILURE_ALREADY_ACTIVE && resolveQueue.size < 20) {
                        // Busy: try this one again a bit later.
                        resolveQueue.addLast(info)
                        main.postDelayed({ resolveNext(gen) }, 500)
                    } else {
                        resolveNext(gen)
                    }
                }
            }
        })
    }

    /** Everything in [info] comes from the network: treat it as untrusted. */
    @Suppress("DEPRECATION")
    private fun checkCandidate(info: NsdServiceInfo) {
        val k = key ?: return
        val attrs = info.attributes ?: return
        val version = attrs["v"]?.toString(Charsets.US_ASCII)
        val nonce = attrs["n"]?.toString(Charsets.US_ASCII) ?: return
        val theirProof = attrs["t"]?.toString(Charsets.US_ASCII) ?: return
        if (nonce == myNonce) return // that's us
        if (nonce.length != NONCE_BYTES * 2 || theirProof.length != PROOF_BYTES * 2) return
        val expected = proof(k, nonce)
        if (!MessageDigest.isEqual(expected.toByteArray(), theirProof.toByteArray())) return // someone else's KifKif
        if (version != PROTOCOL_VERSION) {
            _state.value = LanState(
                LanStatus.Failed("Your friend's phone is here, but has a different KifKif version. Update both apps.")
            )
            return
        }
        val host = info.host ?: return
        val endpoint = FriendEndpoint(host, info.port, info.serviceName.orEmpty(), nonce)
        val wasHere = friend != null
        friend = endpoint
        _state.value = LanState(LanStatus.FriendHere)
        Log.i(TAG, "Friend found on this Wi-Fi")
        // Exactly one of the two phones starts the exchange: the smaller random number.
        if (!wasHere && myNonce < nonce) {
            startOutgoing(endpoint, k)
            scheduleResync(generation)
        }
    }

    private fun failed(what: String, errorCode: Int) {
        Log.w(TAG, "'$what' failed, code=$errorCode")
        teardown()
        _state.value = LanState(
            LanStatus.Failed("Couldn't look for your friend on this Wi-Fi.\n\n(Technical detail: \"$what\" failed, code $errorCode)")
        )
    }

    // ------------------------------------------------------------ exchanging collections

    /** We connect, send ours, then receive theirs. */
    private fun startOutgoing(f: FriendEndpoint, k: ByteArray) {
        if (!busy.compareAndSet(false, true)) return
        _sync.value = SyncStatus.Syncing
        io.launch {
            try {
                Socket().use { socket ->
                    socket.connect(InetSocketAddress(f.host, f.port), CONNECT_TIMEOUT_MS)
                    socket.soTimeout = READ_TIMEOUT_MS
                    Snapshot.send(appContext, socket.getOutputStream().buffered(), k)
                    val staged = Snapshot.receive(appContext, socket.getInputStream().buffered(), k, friendStore.photosDir)
                    save(staged)
                }
                done()
            } catch (e: Exception) {
                syncFailed(e)
            } finally {
                busy.set(false)
            }
        }
    }

    /** Our friend connects: check theirs completely BEFORE sending ours. */
    private suspend fun acceptLoop(socket: ServerSocket, k: ByteArray) {
        while (kotlinx.coroutines.currentCoroutineContext().isActive) {
            val client = try {
                socket.accept()
            } catch (e: Exception) {
                return // server closed: app went to background or network changed
            }
            if (!busy.compareAndSet(false, true)) {
                runCatching { client.close() } // already exchanging
                continue
            }
            var verified = false // true once the other side proved it has our key
            try {
                client.use { c ->
                    c.soTimeout = READ_TIMEOUT_MS
                    val staged = Snapshot.receive(appContext, c.getInputStream().buffered(), k, friendStore.photosDir)
                    verified = true
                    main.post { _sync.value = SyncStatus.Syncing }
                    try {
                        Snapshot.send(appContext, c.getOutputStream().buffered(), k)
                    } finally {
                        save(staged) // their copy is verified: keep it even if sending ours fails
                    }
                }
                done()
            } catch (e: Exception) {
                // Not our friend, or a broken exchange: answer nothing. Only report
                // problems that happened after our friend was verified.
                Log.w(TAG, "Incoming exchange refused: ${e.javaClass.simpleName}")
                if (verified) syncFailed(e)
            } finally {
                busy.set(false)
            }
        }
    }

    /** While the friend stays on this Wi-Fi, the starting phone syncs again every 20 minutes. */
    private fun scheduleResync(gen: Int) {
        main.postDelayed({
            if (gen == generation && friend != null) {
                syncNow()
                scheduleResync(gen)
            }
        }, RESYNC_EVERY_MS)
    }

    private fun save(staged: StagedSnapshot) {
        try {
            val added = friendStore.replace(staged.entries, staged.createdAt, staged.name, staged.photos)
            // KifKif not on screen: tell the user with a notification (name + count only).
            if (added > 0 && !appVisible) SyncNotifications.newItems(appContext, staged.name, added)
        } finally {
            staged.discard()
        }
    }

    private fun done() {
        Log.i(TAG, "Collections exchanged")
        main.post { _sync.value = SyncStatus.Done(System.currentTimeMillis()) }
    }

    private fun syncFailed(e: Exception) {
        Log.w(TAG, "Sync failed: ${e.javaClass.simpleName}")
        val message = when (e) {
            is NotForThisPairing ->
                "Your friend's phone uses a different pairing. Unpair on both phones and pair again."
            is CollectionTooLarge -> e.userMessage
            is FormatMismatch -> "Your phones have different KifKif versions. Update KifKif on both phones to keep syncing."
            is OlderSnapshot -> "Nothing new from your friend."
            is OwnSnapshot -> "Something went wrong (received this phone's own collection)."
            is java.net.SocketTimeoutException, is java.net.ConnectException ->
                "Couldn't reach your friend's phone. Keep KifKif open on both and try again."
            else -> "Sync didn't finish. Keep both phones on the same Wi-Fi with KifKif open, then tap Sync now."
        }
        main.post { _sync.value = SyncStatus.Failed(message) }
    }

    // ------------------------------------------------------------ network changes

    private fun isOnWifi(): Boolean {
        val caps = connectivity.getNetworkCapabilities(connectivity.activeNetwork) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    }

    /** Restart when the phone joins or leaves a Wi-Fi network. */
    private fun watchNetwork() {
        if (networkCallback != null) return
        currentNetwork = connectivity.activeNetwork
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                // Also called right away for the current network: only react to real changes.
                if (network != currentNetwork) {
                    currentNetwork = network
                    scheduleRestart()
                }
            }

            override fun onLost(network: Network) {
                if (network == currentNetwork) {
                    currentNetwork = null
                    scheduleRestart()
                }
            }
        }
        runCatching { connectivity.registerDefaultNetworkCallback(cb) }
            .onSuccess { networkCallback = cb }
    }

    private fun unwatchNetwork() {
        networkCallback?.let { runCatching { connectivity.unregisterNetworkCallback(it) } }
        networkCallback = null
    }

    private val restartRunnable = Runnable { if (wanted) restart() }

    private fun scheduleRestart() {
        // Called from a system thread; network changes often come in bursts.
        main.post {
            main.removeCallbacks(restartRunnable)
            main.postDelayed(restartRunnable, RESTART_DEBOUNCE_MS)
        }
    }

    // ------------------------------------------------------------ helpers

    private fun proof(key: ByteArray, nonce: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        val full = mac.doFinal((PROOF_LABEL + nonce).toByteArray(Charsets.US_ASCII))
        return full.copyOf(PROOF_BYTES).toHex()
    }

    private fun randomHex(bytes: Int): String =
        ByteArray(bytes).also { SecureRandom().nextBytes(it) }.toHex()

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
}
