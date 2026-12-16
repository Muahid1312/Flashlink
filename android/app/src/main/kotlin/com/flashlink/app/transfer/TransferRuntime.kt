package com.flashlink.app.transfer

import android.app.*
import android.content.*
import android.content.pm.ServiceInfo
import android.net.Uri
import android.net.Network
import com.flashlink.app.connection.LocalRoute
import android.net.wifi.p2p.WifiP2pManager
import android.os.*
import android.provider.OpenableColumns
import java.io.*
import java.net.*
import java.security.MessageDigest
import java.util.concurrent.*
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.*

/** Application-context ownership: Activity/Flutter listeners never own file IO. */
class TransferRuntime private constructor(private val context: Context) {
    val work = Executors.newSingleThreadExecutor()
    val metadata = Executors.newSingleThreadExecutor()
    val ledger = TransferLedger(context)
    val identity by lazy { AndroidIdentity(context) }
    val listeners = CopyOnWriteArraySet<(Map<String,Any?>)->Unit>()
    private val main = Handler(Looper.getMainLooper())
    private val retries = RetryBudget()
    private val preparing = AtomicBoolean(false)
    private data class Preparation(val scan: SourcePreparation, val signal: CancellationSignal)
    private val preparation = java.util.concurrent.atomic.AtomicReference<Preparation?>(null)
    data class DestinationRequest(val generation: Int, val transferId: String?)
    private val destinationRequest = java.util.concurrent.atomic.AtomicReference<DestinationRequest?>(null)
    @Volatile var foreground = false
    @Volatile var latest: Map<String,Any?> = mapOf("status" to "idle","ready" to false,"secure" to false,"destinationChosen" to AutomaticDestination.supported,
        "destinationLabel" to if(AutomaticDestination.supported) AutomaticDestination.LABEL else null)
        private set
    @Volatile private var session: TransferSession? = null
    @Volatile private var retired: TransferSession? = null
    private val deciding = AtomicBoolean(false)
    @Volatile private var server: SSLServerSocket? = null
    @Volatile private var connecting: SSLSocket? = null
    @Volatile private var generation = 0
    @Volatile var service: TransferService? = null
    private data class DestinationBinding(val uri: String?)
    private val jobDestinations = ConcurrentHashMap<String,DestinationBinding>()
    private var destination: String? = context.getSharedPreferences("flashlink-destination",0).getString("tree-v2",null)
        ?: if(AutomaticDestination.supported) AutomaticDestination.ID else context.getSharedPreferences("flashlink-destination",0).getString("tree",null)
    private var peerName = "My FlashLink"
    @Volatile private var authenticatedPin: String? = null
    private var host: String? = null
    private var owner = false
    private var bufferSize = 262144
    private var offerTicks = ArrayDeque<Long>()
    @Volatile var connectionMethod = "wifiDirect"
        private set
    @Volatile var connectionNetwork: Network? = null
        private set
    @Volatile var invitation: ConnectionInvitation? = null
        private set
    @Volatile private var lease: InvitationLease? = null
    @Volatile private var decision: CompletableFuture<Boolean>? = null
    @Volatile private var rawConnecting: Socket? = null
    private var port = Protocol.PORT
    private var route: LocalRoute? = null
    val connectionBusy: Boolean get() = session != null || latest["status"] in ACTIVE

    init {
        update(latest)
        work.execute { ledger.writableDatabase; ledger.releaseUnused(context.contentResolver.persistedUriPermissions.map { it.uri.toString() }) }
    }
    fun update(value: Map<String,Any?>) {
        val binding = (value["id"] as? String)?.let { jobDestinations[it] }
        val destinationForView = if(binding != null) binding.uri else destination
        latest = value + mapOf("connectionLocalAddress" to route?.address,"connectionMethod" to connectionMethod,"connectionHost" to host,"connectionPort" to port,"connectionSessionId" to lease?.invitation?.id,"choosingDestination" to (destinationRequest.get() != null),"destinationChosen" to (destinationForView != null),"automaticDestinationSupported" to AutomaticDestination.supported,
            "destinationLabel" to destinationForView?.let { if(it == AutomaticDestination.ID) AutomaticDestination.LABEL else runCatching { android.provider.DocumentsContract.getTreeDocumentId(Uri.parse(it)) }.getOrDefault("Selected SAF folder") })
        val snapshot = latest
        main.post {
            listeners.forEach { runCatching { it(snapshot) } }
            service?.refresh(snapshot)
        }
    }
    fun pairing(): Map<String,Any?> = mapOf("fingerprint" to identity.fingerprint,"approvedPeer" to identity.peer)
    fun useAutomaticDestination() {
        check(AutomaticDestination.supported) { "Choose a folder on Android 9 or earlier" }
        val request = beginDestinationSelection()
        try {
            val previous = destination
            request.transferId?.let {
                check(ledger.chooseDestination(it,AutomaticDestination.ID)) { "The request changed" }
                jobDestinations[it] = DestinationBinding(AutomaticDestination.ID)
            }
            destination = AutomaticDestination.ID
            if(request.transferId == null) (latest["id"] as? String)?.let { jobDestinations.remove(it) }
            check(context.getSharedPreferences("flashlink-destination",0).edit().remove("tree-v2").commit())
            if(previous != null && previous != AutomaticDestination.ID) ledger.releaseUnused(listOf(previous))
        } finally { finishDestinationSelection(request) }
    }
    fun beginDestinationSelection(): DestinationRequest {
        val state = latest
        val incoming = state["status"] == "waitingForApproval" && state["direction"] == "received" && state["secure"] == true
        check(!deciding.get() && (state["status"] !in ACTIVE || incoming)) { "Wait for the current transfer before choosing a folder" }
        val request = DestinationRequest(generation,if(incoming) state["id"] as String else null)
        check(destinationRequest.compareAndSet(null,request)) { "A folder picker is already open" }
        update(latest); return request
    }
    fun finishDestinationSelection(request: DestinationRequest) {
        if(destinationRequest.compareAndSet(request,null)) update(latest)
    }
    fun destination(uri: Uri, request: DestinationRequest) {
        fun current() {
            check(destinationRequest.get() === request && request.generation == generation) { "Connection changed while choosing a folder; retry" }
            val state = latest
            check(if(request.transferId == null) state["status"] !in ACTIVE else state["id"] == request.transferId && state["status"] == "waitingForApproval" && state["direction"] == "received") { "The incoming request changed or expired; choose a folder for the new request" }
        }
        current()
        require(android.provider.DocumentsContract.isTreeUri(uri)) { "Select a Storage Access Framework folder" }
        check(context.contentResolver.persistedUriPermissions.any { it.uri == uri && it.isWritePermission }) { "A persistent writable folder grant is required" }
        request.transferId?.let {
            check(ledger.chooseDestination(it,uri.toString())) { "The file request is no longer awaiting approval" }
            jobDestinations[it] = DestinationBinding(uri.toString())
        }
        current()
        val previous = destination
        val persisted = context.getSharedPreferences("flashlink-destination",0).edit().putString("tree-v2",uri.toString()).commit()
        destination = uri.toString()
        if(request.transferId == null) (latest["id"] as? String)?.let { jobDestinations.remove(it) }
        update(if(persisted) latest else latest + mapOf("message" to "Folder selected for this session, but the default could not be saved. Choose it again after restarting."))
        if(previous != null) ledger.releaseUnused(listOf(previous))
    }
    @Synchronized fun open(state: Map<String,Any?>, name: String, size: Int = 262144, reconnect: Boolean = false) {
        check(foreground) { "Open FlashLink to establish an authenticated session" }
        check(session == null && latest["status"] !in ACTIVE) { "Session/transfer is already active" }
        val group = state["group"] as? Map<*,*> ?: error("Reconnect Wi-Fi Direct in Nearby first")
        check(state["phase"] == "connected")
        host = group["ownerAddress"] as? String ?: error("Group owner address unavailable")
        owner = group["isGroupOwner"] == true; peerName = name.take(32); bufferSize = size
        connectionMethod = "wifiDirect"; connectionNetwork = null; route = null; port = Protocol.PORT
        invitation = null
        lease = if(owner) InvitationLease(ConnectionInvitation(host!!,Protocol.PORT,Protocol.id(),System.currentTimeMillis()+ConnectionInvitation.LIFETIME,identity.fingerprint,peerName)) else null
        beginOpen(name,size,reconnect)
    }
    @Synchronized fun openLocal(ticket: ConnectionInvitation, local: LocalRoute, hosting: Boolean, name: String, size: Int = 262144) {
        check(foreground && !connectionBusy) { "Close the existing connection before changing connection method" }
        ticket.validate()
        check(hosting || identity.peer == ticket.fingerprint) { "Compare and approve the peer fingerprint before connecting" }
        host = ticket.host; port = ticket.port; owner = hosting; route = local
        connectionMethod = "localWifi"; connectionNetwork = local.network
        invitation = ticket; lease = if(hosting) InvitationLease(ticket) else null
        beginOpen(name,size,false)
    }
    private fun beginOpen(name: String, size: Int, reconnect: Boolean) {
        require(size in Protocol.buffers)
        val onboarding = owner && connectionMethod == "localWifi"
        check(onboarding || identity.peer != null) { "Compare and approve the receiver fingerprint first" }
        peerName = name.take(32); bufferSize = size
        check(retries.take()) { "Too many connection attempts. Wait one minute before trying again." }
        val approvedPeer = if(onboarding) null else identity.peer ?: error("Approve the peer fingerprint first")
        val token = ++generation
        jobDestinations.clear()
        val intent = Intent(context,TransferService::class.java)
        if(Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent) else context.startService(intent)
        update(mapOf("status" to if(reconnect) "reconnecting" else "connecting","ready" to false,"secure" to false,"message" to "Authenticating the approved peer with mutual TLS…"))
        work.execute { connect(token,if(reconnect) 3 else 1,approvedPeer) }
    }
    private fun connect(token: Int, attempts: Int, approvedPeer: String?) {
        var last: Exception? = null
        var stage = "LOCAL-IDENTITY"
        for(attempt in 0 until attempts) {
            if(token != generation) return
            if(attempt > 0) {
                if(!retries.take()) break
                // Interrupted by cancel; bounded TLS retries never restart Wi-Fi pairing.
                val delay = retries.backoffMillis[attempt-1]
                val until = SystemClock.elapsedRealtime()+delay
                while(SystemClock.elapsedRealtime()<until) { if(token != generation) return; Thread.sleep(100) }
            }
            try {
                check(retired?.awaitQuiescent() != false && retired?.awaitReleased() != false) { "Previous file/provider or completion receipt is still closing; retry shortly" }
                stage = "LOCAL-IDENTITY"
                val tls = identity.tls(approvedPeer,pairing = owner && connectionMethod == "localWifi")
                val socket = if(owner) {
                    val activeLease = lease ?: error("Pairing session missing")
                    val listener = tls.serverSocketFactory.createServerSocket() as SSLServerSocket
                    server = listener; listener.reuseAddress = true
                    SecureTransport.configureListener(listener)
                    stage = "RECEIVER-LISTEN"
                    // Request before bind/connect to negotiate TCP window scaling.
                    runCatching { listener.receiveBufferSize = Protocol.REQUESTED_SOCKET_BUFFER }
                    listener.bind(InetSocketAddress(InetAddress.getByName(host),port),1)
                    if(token != generation) { listener.close(); return }
                    update(latest + mapOf("listenerReady" to true,"connectionStage" to stage,"message" to "Receiver listening. Select this phone or scan its QR; invitation expires in two minutes."))
                    var accepted: SSLSocket? = null
                    var rejects = 0
                    while(accepted == null && activeLease.remainingMillis() > 0 && token == generation) {
                        listener.soTimeout = activeLease.remainingMillis().coerceAtLeast(1)
                        val candidate = listener.accept() as SSLSocket; connecting = candidate
                        candidate.tcpNoDelay = true; candidate.keepAlive = true
                        runCatching { candidate.sendBufferSize = Protocol.REQUESTED_SOCKET_BUFFER }
                        runCatching { candidate.receiveBufferSize = Protocol.REQUESTED_SOCKET_BUFFER }
                        try {
                            stage = "RECEIVER-TLS"
                            update(latest + mapOf("connectionStage" to stage,"message" to "Authenticating incoming phone…"))
                            SecureTransport.authenticate(candidate)
                            stage = "RECEIVER-PAIRING"
                            val candidatePin = SecureTransport.peerFingerprint(candidate)
                            check(approvedPeer == null || approvedPeer == candidatePin) { "Authentication failed: peer certificate changed" }
                            var comparisonCode: String? = null
                            ConnectionHandshake.host(candidate,activeLease,identity.fingerprint,candidatePin,{ comparisonCode = it }) { remoteName ->
                                val acceptedPeer = confirmConnection(token,remoteName,candidatePin,activeLease,comparisonCode)
                                if(acceptedPeer && token == generation) identity.approve(candidatePin)
                                acceptedPeer
                            }
                            accepted = candidate
                        } catch(e:Exception) {
                            runCatching { candidate.close() }; connecting = null
                            if(activeLease.remainingMillis() <= 0 || decision != null || ++rejects >= 5 || e !is SSLException) throw e
                            if(token == generation) update(latest + mapOf("message" to "${ConnectionErrors.describe(e,true,stage)} Receiver still listening; retry with a fresh QR.","connectionStage" to stage,"connectionErrorCode" to ConnectionErrors.tlsReason(e),"pairingCode" to null))
                            android.util.Log.w("FlashLinkConnection","Rejected a TLS peer (${e.javaClass.simpleName}); waiting for the approved phone")
                        }
                    }
                    listener.close(); server = null
                    accepted ?: error("Pairing invitation expired; create a new invitation")
                } else {
                    val raw = Socket(); rawConnecting = raw
                    raw.tcpNoDelay = true; raw.keepAlive = true
                    runCatching { raw.sendBufferSize = Protocol.REQUESTED_SOCKET_BUFFER }
                    runCatching { raw.receiveBufferSize = Protocol.REQUESTED_SOCKET_BUFFER }
                    if(token != generation) { raw.close(); return }
                    route?.let { local ->
                        if(local.network != null) local.network.bindSocket(raw)
                        raw.bind(InetSocketAddress(local.address,0))
                    }
                    stage = "SENDER-TCP"
                    update(latest + mapOf("connectionStage" to stage,"message" to "Opening connection to receiver…"))
                    raw.connect(InetSocketAddress(host,port),15000)
                    stage = "SENDER-TLS"
                    update(latest + mapOf("connectionStage" to stage,"message" to "Verifying receiver certificate…"))
                    (tls.socketFactory.createSocket(raw,host,port,true) as SSLSocket).also {
                        connecting = it; rawConnecting = null
                        SecureTransport.authenticate(it)
                        if(token != generation) { it.close(); throw IOException("Connection cancelled") }
                        stage = "SENDER-PAIRING"
                        ConnectionHandshake.client(it,invitation,peerName,identity.fingerprint,SecureTransport.peerFingerprint(it)) { code ->
                            if(token == generation) update(latest + mapOf("pairingCode" to code,
                                "message" to "Compare the pairing code on both phones. Accept on the receiver only if they match."))
                        }
                    }
                }
                connecting = socket
                if(token != generation) { socket.close(); return }
                val pin = SecureTransport.peerFingerprint(socket)
                authenticatedPin = pin
                val sessionMethod = connectionMethod
                val created = TransferSession(socket,peerName,{ manifest ->
                    check(foreground) { "Return to FlashLink before approving incoming files" }
                    val saved = ledger.load(manifest.id) ?: error("Manifest missing")
                    val available = StatFs(context.filesDir.absolutePath).availableBytes
                    check(available >= manifest.total) { "Insufficient private staging space" }
                    check(saved.destination != null) { "Choose a destination folder before opening a session" }
                    PrivateReceiveStore(ledger,saved)
                },{ event ->
                    val retained = event["status"] in RETAINED
                    val snapshot = event + mapOf("ready" to (latest["ready"] == true && event["status"] !in setOf("paused","interrupted","failed","cancelled")),"secure" to (event["status"] !in setOf("paused","interrupted","failed","cancelled")))
                    // UI terminal states must not wait for a failing storage provider/database.
                    if(retained && event["status"] != "completed") publishSession(token,snapshot)
                    val saved = runCatching {
                        ledger.state(event)
                        if(event["status"] == "failed" && (event["message"] as? String)?.let { it.contains("Source content changed") || it.contains("checkpoint does not match") || it.contains("SHA-256 mismatch") } == true)
                            ledger.writableDatabase.execSQL("UPDATE resume_jobs SET approved=0 WHERE id=?",arrayOf(event["id"]))
                    }
                    if(event["status"] == "completed" && saved.isFailure) {
                        // Never publish success or send COMPLETE before the durable receipt commits.
                        val failure = event + mapOf("status" to "interrupted","verified" to false,"ready" to false,"secure" to false,
                            "message" to "Completion could not be saved. Free storage, reopen FlashLink, then reconnect and reconcile the saved transfer.")
                        runCatching { ledger.state(failure) }
                        publishSession(token,failure)
                        recordPerformance(failure,sessionMethod)
                        throw IOException("Completion receipt could not be committed; reconnect after restoring storage",saved.exceptionOrNull())
                    }
                    recordPerformance(event,sessionMethod)
                    publishSession(token,if(saved.isSuccess) snapshot else snapshot + mapOf("message" to "${event["message"] ?: ""} State/history could not be saved; check available storage before resuming."))
                },{ ready, message -> synchronized(this) {
                    if(token == generation) {
                        if(!ready) { stopPreparation(); retired = session; session = null }
                        update(latest + mapOf("ready" to ready,"secure" to ready,"peer" to if(ready) message else latest["peer"],
                            "authenticatedPeerFingerprint" to if(ready) pin else null,
                            "status" to if(ready) "idle" else if(latest["status"] in RETAINED) latest["status"] else "connectionLost",
                            "message" to if(ready) "Authenticated and encrypted. Each new manifest still needs approval." else message))
                        if(!ready) service?.stopIfIdle()
                    }
                } },bufferSize,{ !preparing.get() },{ manifest ->
                    check(permitRequest()) { "Too many transfer requests; session closed" }
                    !ledger.seen(manifest.id)
                },{ manifest, outgoing ->
                    if(!outgoing) {
                        val chosen = destination
                        ledger.create(manifest,pin,false,destination=chosen)
                        jobDestinations[manifest.id] = DestinationBinding(chosen)
                    }
                },{ manifest -> ledger.approve(manifest.id) },{ manifest ->
                    check(permitRequest()) { "Too many resume requests; session closed" }
                    val saved = ledger.matches(manifest,pin)
                    if(saved != null) jobDestinations[manifest.id] = DestinationBinding(saved.destination)
                    if(saved == null || saved.outgoing) null
                    else if(ledger.receipt(manifest.id)) CompletedReceiptStore(manifest)
                    else if(!ledger.available(saved)) null else PrivateReceiveStore(ledger,saved)
                },{ manifest,file,offset ->
                    // Sender confirmation is informational. Receiver's validated ledger remains authoritative on resume.
                    ledger.writableDatabase.execSQL("INSERT OR REPLACE INTO resume_files(job,id,offset,verified) VALUES(?,?,?,0)",arrayOf<Any?>(manifest.id,file.id,offset))
                }, fastCheckpoints = true)
                startSession(token,created); return
            } catch(e: Exception) {
                last = e
                runCatching { connecting?.close() }; connecting = null; runCatching { rawConnecting?.close() }; rawConnecting = null
                runCatching { server?.close() }; server = null
                if(e is SSLException || e is SecurityException || e is IllegalArgumentException) break // Authentication failures are never auto-retried.
            }
        }
        if(token == generation) {
            update(latest + mapOf("status" to "connectionLost","ready" to false,"secure" to false,"pairingCode" to null,"listenerReady" to false,"connectionStage" to stage,"connectionErrorCode" to (if(last is SSLException || last is java.security.GeneralSecurityException || last is java.security.ProviderException) ConnectionErrors.tlsReason(last) else stage),"message" to ConnectionErrors.describe(last,owner,stage)))
            service?.stopIfIdle()
        }
    }
    @Synchronized private fun startSession(token: Int, created: TransferSession) {
        if(token != generation) { created.close(); return }
        connecting = null; session = created; created.start()
    }
    @Synchronized private fun publishSession(token: Int, snapshot: Map<String,Any?>) {
        if(token == generation) { update(snapshot); return }
        // Completion may win before Cancel while its receipt is committing. Keep files,
        // but never resurrect the closed connection or overwrite a newer job's state.
        if(snapshot["id"] == latest["id"] && latest["status"] == "cancelled" && snapshot["status"] in setOf("completed","cancelled")) {
            update(snapshot + mapOf("ready" to false,"secure" to false) + if(snapshot["status"] == "completed")
                mapOf("message" to "Files completed and were saved before the connection closed.") else emptyMap())
        }
    }
    private fun recordPerformance(event: Map<String,Any?>, method: String) {
        if(event["status"] !in setOf("completed","paused","interrupted","failed","cancelled")) return
        metadata.execute { runCatching { ledger.recordPerformance(event,method) }.onFailure {
            android.util.Log.w("FlashLinkPerformance","Could not retain local diagnostics (${it.javaClass.simpleName})")
        } }
    }
    private fun confirmConnection(token: Int, name: String, pin: String, currentLease: InvitationLease, comparisonCode: String?): Boolean {
        if(token != generation || !foreground) return false
        val pending = CompletableFuture<Boolean>(); decision = pending
        update(mapOf("status" to "connectionApproval","ready" to false,"secure" to false,
            "peer" to name,"pairingCode" to comparisonCode,"candidateFingerprint" to pin,"connectionRequestId" to currentLease.invitation.id,
            "message" to "Compare the pairing code on BOTH phones. Accept only if they match, within 40 seconds. No file metadata or file bytes have been accepted."))
        return try {
            val approved = pending.get(minOf(40_000,currentLease.remainingMillis().coerceAtLeast(1)).toLong(),TimeUnit.MILLISECONDS)
            approved && foreground && token == generation
        } catch(_:TimeoutException) { false }
        finally { if(decision === pending) decision = null }
    }
    fun confirmConnection(id: String, accept: Boolean) {
        check(foreground && latest["status"] == "connectionApproval" && latest["connectionRequestId"] == id) { "Connection confirmation expired or does not match" }
        check(decision?.complete(accept) == true) { "Connection was already answered" }
    }
    private fun permitRequest(): Boolean = synchronized(offerTicks) {
        val now = SystemClock.elapsedRealtime()
        while(offerTicks.isNotEmpty() && now-offerTicks.first() >= 60000) offerTicks.removeFirst()
        if(offerTicks.size >= 10) false else { offerTicks.addLast(now); true }
    }
    @Synchronized fun send(uris: List<String>) {
        require(uris.size in 1..128) { "Select between 1 and 128 files" }
        val current = session ?: error("Session closed")
        check(latest["ready"] == true && latest["secure"] == true && latest["status"] !in ACTIVE && preparing.compareAndSet(false,true)) { "Open an idle authenticated session first" }
        val token = generation
        val task = Preparation(SourcePreparation(maxOf(bufferSize,Protocol.REQUESTED_SOCKET_BUFFER)),CancellationSignal())
        if(!preparation.compareAndSet(null,task)) { preparing.set(false); error("The previous source is still closing") }
        update(mapOf("status" to "preparing","ready" to true,"secure" to true,"peer" to latest["peer"],"authenticatedPeerFingerprint" to authenticatedPin,"message" to "Calculating immutable source identities…"))
        work.execute {
            try {
                val preparationStarted = System.nanoTime()
                var preparedBytes = 0L
                val sources = uris.mapIndexed { index, value ->
                    source(value,token,task) { name, bytes ->
                        if(token == generation) update(latest + mapOf("preparingFile" to name,"preparingBytes" to Math.addExact(preparedBytes,bytes),"preparedFiles" to index,"fileCount" to uris.size))
                    }.also { preparedBytes = Math.addExact(preparedBytes,it.meta.size) }
                }
                check(token == generation)
                val manifest = Manifest(Protocol.id(),sources.map { it.meta })
                ledger.create(manifest,authenticatedPin ?: error("No authenticated peer"),true,uris)
                if(token != generation) { ledger.cancelSaved(manifest.id,false); error("Preparation cancelled") }
                current.send(manifest,sources,preparationSeconds=(System.nanoTime()-preparationStarted)/1e9)
            } catch(e:Exception) { if(token == generation) update(latest + mapOf("status" to "failed","message" to e.message)) }
            finally { preparation.compareAndSet(task,null); runCatching { task.scan.close() }; preparing.set(false) }
        }
    }
    private fun source(value: String, token: Int, task: Preparation, progress: (String,Long)->Unit): Source {
        val uri = Uri.parse(value); require(uri.scheme == "content")
        val resolver = context.contentResolver
        var name = "Document"; var size = -1L
        task.scan.ensureActive()
        resolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE),null,null,null,task.signal)?.use { c ->
            if(c.moveToFirst()) {
                val n = c.getColumnIndex(OpenableColumns.DISPLAY_NAME); val s = c.getColumnIndex(OpenableColumns.SIZE)
                if(n >= 0 && !c.isNull(n)) name = c.getString(n)
                if(s >= 0 && !c.isNull(s)) size = c.getLong(s).takeIf { it >= 0 } ?: -1L
            }
        }
        Protocol.validName(name)
        var lastProgress = 0L
        progress(name,0)
        val measured = resolver.openAssetFileDescriptor(uri,"r",task.signal)?.use { descriptor ->
            val stream = descriptor.createInputStream()
            task.scan.scan(stream,size) { bytes ->
                check(token == generation) { "Preparation cancelled" }
                val tick = System.nanoTime()
                if(tick-lastProgress >= 200_000_000L) { progress(name,bytes); lastProgress = tick }
            }
        } ?: error("Selected source is missing or its permission was revoked")
        check(token == generation) { "Preparation cancelled" }
        progress(name,measured.size)
        val meta = FileMeta(Protocol.id(),name,measured.size,resolver.getType(uri) ?: "application/octet-stream",measured.sha256)
        return Source(meta) { resolver.openInputStream(uri) ?: error("Source is no longer readable") }
    }
    fun resumeSaved(id: String) {
        check(latest["ready"] == true && latest["secure"] == true && latest["status"] !in ACTIVE) { "Reconnect and authenticate the same peer first" }
        val saved = ledger.load(id) ?: error("Transfer metadata is missing")
        check(saved.peer == authenticatedPin && ledger.available(saved)) { "Source, destination or checkpoint data is unavailable" }
        check(saved.outgoing) { "Resume must be requested from the original sending phone" }
        val current = session ?: error("Session closed")
        val sources = saved.manifest.files.mapIndexed { index, meta -> Source(meta) {
            context.contentResolver.openInputStream(Uri.parse(saved.sources[index])) ?: error("Source is missing")
        } }
        val token = generation
        work.execute { try { check(token == generation); current.send(saved.manifest,sources,true) } catch(e:Exception) { if(token == generation) update(latest + mapOf("message" to e.message)) } }
    }
    fun approve(id: String, accept: Boolean) {
        check(destinationRequest.get() == null) { "Finish choosing the destination folder first" }
        check(foreground && latest["secure"] == true && latest["id"] == id && latest["status"] == "waitingForApproval" && latest["direction"] == "received") { "Approval does not match the current manifest" }
        val current = session ?: error("Session closed")
        check(deciding.compareAndSet(false,true)) { "Approval is already being processed" }
        work.execute { try { if(accept) current.accept() else current.reject() } catch(e:Exception) { current.fail(e.message ?: "Approval failed") } finally { deciding.set(false) } }
    }
    fun pause() {
        check(latest["status"] in setOf("transferring","verifying")) { "Pause is only available while streaming" }
        val current = session ?: error("No active transfer")
        val token = generation
        work.execute { runCatching { check(token == generation); current.pause() }.onFailure { if(token == generation) update(latest + mapOf("message" to it.message)) } }
    }
    @Synchronized fun cancel(id: String? = null, delete: Boolean = false) {
        if(id != null && latest["id"] != id) {
            val closing = retired
            metadata.execute {
                if(closing?.awaitQuiescent() == false) {
                    update(latest + mapOf("message" to "A previous session is still committing or closing; retry saved-transfer cleanup shortly."))
                } else if(!ledger.cancelSaved(id,delete)) update(latest + mapOf("message" to "Some abandoned destination documents could not be removed; check the selected folder."))
            }
            return
        }
        generation++; stopPreparation(); destinationRequest.set(null); decision?.complete(false); runCatching { server?.close() }; runCatching { connecting?.close() }; runCatching { rawConnecting?.close() }
        val previous = session ?: retired; retired = previous; session = null
        val shouldCancelJob = latest["id"] is String && latest["status"] != "completed" || preparing.get() && latest["status"] == "preparing"
        if(previous != null) Thread {
            if(shouldCancelJob) previous.cancel("Cancelled by you")
            else previous.interrupt("Connection closed; any verified checkpoint is retained")
        }.start()
        val closedState = latest + mapOf("ready" to false,"secure" to false,
            "status" to if(shouldCancelJob) "cancelled" else if(latest["status"] == "completed") "completed" else "idle",
            "message" to if(shouldCancelJob) "Cancelled by you" else "Connection closed. Completed files are kept.")
        update(closedState)
        val cancelledId = id ?: closedState["id"] as? String
        metadata.execute {
            // A completion CAS may already have won before the UI saw its durable receipt.
            // Wait for protocol workers before touching their journals or exported documents.
            if(previous?.awaitQuiescent() == false) {
                update(latest + mapOf("message" to "Cancellation requested. A file provider or receipt is still closing; retry saved-transfer cleanup from History after it stops."))
                return@execute
            }
            if(shouldCancelJob) ledger.state(closedState)
            if(shouldCancelJob || delete) cancelledId?.let { if(!ledger.cancelSaved(it,delete)) update(latest + mapOf("message" to "Some abandoned destination documents could not be removed; check the selected folder.")) }
        }
        service?.stopIfIdle()
    }
    private fun stopPreparation() {
        preparation.getAndSet(null)?.let { task ->
            task.scan.requestCancel()
            Thread { runCatching { task.scan.close() } }.start()
            Thread { runCatching { task.signal.cancel() } }.start()
        }
    }
    @Synchronized fun interrupt(reason: String) {
        stopPreparation(); destinationRequest.set(null)
        decision?.complete(false); runCatching { rawConnecting?.close() }
        runCatching { server?.close() }; runCatching { connecting?.close() }
        val previous = session
        if(previous != null) Thread { previous.interrupt(reason) }.start()
        else { generation++; update(latest + mapOf("status" to "connectionLost","ready" to false,"secure" to false,"message" to reason)); service?.stopIfIdle() }
    }
    companion object {
        @Volatile private var instance: TransferRuntime? = null
        fun get(context: Context): TransferRuntime = instance ?: synchronized(this) { instance ?: TransferRuntime(context.applicationContext).also { instance = it } }
        val ACTIVE = setOf("preparing","waitingForApproval","transferring","verifying","finalizing","connecting","reconnecting","connectionApproval")
        val RETAINED = setOf("paused","interrupted","failed","completed","cancelled")
    }
}
