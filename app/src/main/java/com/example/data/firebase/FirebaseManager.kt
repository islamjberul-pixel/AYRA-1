package com.example.data.firebase

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.util.Log
import com.example.data.local.ActionTimelineEntity
import com.example.data.local.ChatMessageEntity
import com.example.data.local.MemoryEntity
import com.example.data.local.NoteEntity
import com.example.data.local.ReminderEntity
import com.example.data.local.TaskCheckpointEntity
import com.example.data.repository.AyraSettings
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.database.ChildEventListener
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ValueEventListener
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private const val TAG = "FirebaseManager"

sealed interface AuthConnectionState {
    data object Idle : AuthConnectionState
    data object Connecting : AuthConnectionState
    data class Authenticated(val uid: String) : AuthConnectionState
    data class ConfigurationRequired(val reason: String) : AuthConnectionState
    data class Error(val message: String) : AuthConnectionState
}

sealed interface RtdbConnectionState {
    data object Idle : RtdbConnectionState
    data object Connecting : RtdbConnectionState
    data class Connected(val databaseUrl: String) : RtdbConnectionState
    data class Disconnected(val reason: String) : RtdbConnectionState
    data class NotConfigured(val reason: String) : RtdbConnectionState
    data class Error(val message: String) : RtdbConnectionState
}

sealed interface AiServiceStatus {
    data object Ready : AiServiceStatus
    data object Offline : AiServiceStatus
    data class Degraded(val reason: String) : AiServiceStatus
    data class Error(val message: String) : AiServiceStatus
}

data class BackendStatus(
    val isInternetAvailable: Boolean = false,
    val cloudSyncEnabled: Boolean = false,
    val isFirebaseAppInitialized: Boolean = false,
    val firebaseProjectId: String = "",
    val configuredDatabaseUrl: String = "",
    val authState: AuthConnectionState = AuthConnectionState.Idle,
    val rtdbState: RtdbConnectionState = RtdbConnectionState.Idle,
    val aiStatus: AiServiceStatus = AiServiceStatus.Ready,
    val lastSuccessfulSyncAt: Long? = null,
    val lastTestedAt: Long? = null,
    val lastErrorMessage: String? = null
)

class FirebaseManager(private val context: Context) {

    private val _status = MutableStateFlow(BackendStatus())
    val status: StateFlow<BackendStatus> = _status.asStateFlow()

    private val connectivityManager =
        context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager

    private val syncScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    var onAutoSyncRequested: (suspend () -> Unit)? = null
    var onRemoteDataChanged: (suspend () -> Unit)? = null

    private var infoConnectedListener: ValueEventListener? = null
    private var infoConnectedRef: DatabaseReference? = null

    private var authStateListener: FirebaseAuth.AuthStateListener? = null
    private var attachedAuth: FirebaseAuth? = null

    private var observedUserRoot: DatabaseReference? = null
    private val observedChildren = mutableListOf<Pair<DatabaseReference, ChildEventListener>>()
    private var autoSyncJob: Job? = null
    private var remotePullJob: Job? = null

    @Volatile
    private var wasRtdbConnected: Boolean = false

    @Volatile
    private var lastAutoSyncTriggerMs: Long = 0L

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            val online = refreshInternetState()
            if (online && _status.value.cloudSyncEnabled) {
                scheduleAutoSync(delayMs = 800L)
            }
        }

        override fun onLost(network: Network) {
            refreshInternetState()
        }

        override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
            val wasOnline = _status.value.isInternetAvailable
            val nowOnline = refreshInternetState()
            if (!wasOnline && nowOnline && _status.value.cloudSyncEnabled) {
                scheduleAutoSync(delayMs = 800L)
            }
        }
    }

    init {
        refreshInternetState()
        runCatching {
            connectivityManager?.registerDefaultNetworkCallback(networkCallback)
        }.onFailure {
            Log.w(TAG, "Could not register default network callback", it)
        }
    }

    fun refreshInternetState(): Boolean {
        val online = isOnlineNow()
        val hasFirebase = hasFirebaseApp()
        _status.update { current ->
            current.copy(
                isInternetAvailable = online,
                isFirebaseAppInitialized = hasFirebase,
                aiStatus = when {
                    !online -> AiServiceStatus.Offline
                    !hasFirebase -> AiServiceStatus.Error("Firebase configuration missing")
                    current.aiStatus is AiServiceStatus.Offline -> AiServiceStatus.Ready
                    else -> current.aiStatus
                }
            )
        }
        return online
    }

    fun hasFirebaseApp(): Boolean {
        return runCatching {
            FirebaseApp.getApps(context).isNotEmpty() || FirebaseApp.initializeApp(context) != null
        }.getOrDefault(false)
    }

    fun refreshLocalModeStatus(cloudSyncEnabled: Boolean, customDbUrl: String = "") {
        val online = refreshInternetState()
        val app = runCatching {
            FirebaseApp.getApps(context).firstOrNull() ?: FirebaseApp.initializeApp(context)
        }.getOrNull()
        val projectId = app?.options?.projectId.orEmpty()
        val dbUrl = resolveDatabaseUrl(customDbUrl)

        _status.update { current ->
            current.copy(
                isInternetAvailable = online,
                cloudSyncEnabled = cloudSyncEnabled,
                isFirebaseAppInitialized = app != null,
                firebaseProjectId = projectId,
                configuredDatabaseUrl = dbUrl,
                authState = if (cloudSyncEnabled) current.authState else AuthConnectionState.Idle,
                rtdbState = if (cloudSyncEnabled) {
                    current.rtdbState
                } else {
                    RtdbConnectionState.Disconnected("Cloud Sync Disabled")
                },
                lastErrorMessage = if (cloudSyncEnabled) current.lastErrorMessage else null
            )
        }
    }

    fun disableCloudSync() {
        stopRealtimeObservers()
        detachAuthListener()
        infoConnectedListener?.let { listener ->
            infoConnectedRef?.removeEventListener(listener)
        }
        infoConnectedListener = null
        infoConnectedRef = null
        wasRtdbConnected = false
        _status.update { current ->
            current.copy(
                cloudSyncEnabled = false,
                authState = AuthConnectionState.Idle,
                rtdbState = RtdbConnectionState.Disconnected("Cloud Sync Disabled"),
                lastErrorMessage = null
            )
        }
    }

    fun isOnlineNow(): Boolean {
        val cm = connectivityManager ?: return false
        val active = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(active) ?: return false
        val hasTransport = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
        return hasTransport && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    fun reportAiResult(success: Boolean, errorMessage: String? = null) {
        val online = isOnlineNow()
        _status.update { current ->
            when {
                !online -> current.copy(
                    isInternetAvailable = false,
                    aiStatus = AiServiceStatus.Offline,
                    lastErrorMessage = errorMessage
                )
                success -> current.copy(
                    isInternetAvailable = true,
                    aiStatus = AiServiceStatus.Ready,
                    lastErrorMessage = null
                )
                errorMessage != null && ("quota" in errorMessage.lowercase() || "429" in errorMessage || "503" in errorMessage) ->
                    current.copy(
                        aiStatus = AiServiceStatus.Degraded(errorMessage),
                        lastErrorMessage = errorMessage
                    )
                else -> current.copy(
                    aiStatus = AiServiceStatus.Error(errorMessage ?: "AI request failed"),
                    lastErrorMessage = errorMessage
                )
            }
        }
    }

    private fun resolveDatabaseUrl(customUrl: String): String {
        if (customUrl.isNotBlank()) return customUrl.trim().trimEnd('/')
        val app = runCatching { FirebaseApp.getApps(context).firstOrNull() }.getOrNull() ?: return ""
        val fromResId = context.resources.getIdentifier("firebase_url", "string", context.packageName)
        if (fromResId != 0) {
            val resUrl = context.getString(fromResId)
            if (resUrl.isNotBlank()) return resUrl.trim().trimEnd('/')
        }
        val fromOptions = app.options.databaseUrl
        if (!fromOptions.isNullOrBlank()) return fromOptions.trim().trimEnd('/')
        val projectId = app.options.projectId
        return if (!projectId.isNullOrBlank() && projectId != "remixed-project-id") {
            "https://$projectId-default-rtdb.firebaseio.com"
        } else {
            ""
        }
    }

    private fun getDatabase(app: FirebaseApp, dbUrl: String): FirebaseDatabase {
        val db = FirebaseDatabase.getInstance(app, dbUrl)
        ensurePersistenceEnabled(db)
        return db
    }

    private fun attachAuthListener(auth: FirebaseAuth, dbUrl: String) {
        if (attachedAuth === auth && authStateListener != null) return
        detachAuthListener()
        val listener = FirebaseAuth.AuthStateListener { firebaseAuth ->
            val currentUser = firebaseAuth.currentUser
            if (currentUser != null) {
                _status.update { st ->
                    if (st.cloudSyncEnabled) {
                        st.copy(authState = AuthConnectionState.Authenticated(currentUser.uid))
                    } else st
                }
                val app = runCatching { FirebaseApp.getApps(context).firstOrNull() }.getOrNull()
                if (app != null && dbUrl.isNotBlank() && _status.value.cloudSyncEnabled) {
                    runCatching {
                        val root = getDatabase(app, dbUrl).getReference("users/${currentUser.uid}")
                        root.keepSynced(true)
                        startRealtimeObservers(root)
                    }
                }
            }
        }
        auth.addAuthStateListener(listener)
        attachedAuth = auth
        authStateListener = listener
    }

    private fun detachAuthListener() {
        authStateListener?.let { listener ->
            runCatching { attachedAuth?.removeAuthStateListener(listener) }
        }
        authStateListener = null
        attachedAuth = null
    }

    suspend fun initializeAndConnect(customDbUrl: String = ""): Boolean = withContext(Dispatchers.IO) {
        val online = refreshInternetState()
        val app = runCatching {
            FirebaseApp.getApps(context).firstOrNull() ?: FirebaseApp.initializeApp(context)
        }.getOrNull()

        if (app == null) {
            _status.update {
                it.copy(
                    cloudSyncEnabled = true,
                    isFirebaseAppInitialized = false,
                    authState = AuthConnectionState.ConfigurationRequired("Firebase is not configured. Using local Room storage."),
                    rtdbState = RtdbConnectionState.NotConfigured("Cloud Sync Unavailable"),
                    lastErrorMessage = "Cloud Sync Unavailable: Firebase project config missing."
                )
            }
            return@withContext false
        }

        val projectId = app.options.projectId.orEmpty()
        val dbUrl = resolveDatabaseUrl(customDbUrl)
        _status.update {
            it.copy(
                cloudSyncEnabled = true,
                isFirebaseAppInitialized = true,
                firebaseProjectId = projectId,
                configuredDatabaseUrl = dbUrl
            )
        }

        if (dbUrl.isBlank()) {
            _status.update {
                it.copy(
                    rtdbState = RtdbConnectionState.NotConfigured(
                        "Realtime Database URL is not configured."
                    )
                )
            }
            return@withContext false
        }

        val db = getDatabase(app, dbUrl)

        if (!online) {
            // Even when offline, keep local persistence active if Firebase already cached an authenticated uid.
            val cachedUid = runCatching { FirebaseAuth.getInstance(app).currentUser?.uid }.getOrNull()
            if (!cachedUid.isNullOrBlank()) {
                runCatching {
                    val root = db.getReference("users/$cachedUid")
                    root.keepSynced(true)
                }
            }
            _status.update {
                it.copy(
                    authState = cachedUid?.let { uid -> AuthConnectionState.Authenticated(uid) } ?: AuthConnectionState.Idle,
                    rtdbState = RtdbConnectionState.Disconnected("Offline — লোকাল ক্যাশে সংরক্ষিত হচ্ছে"),
                    lastErrorMessage = "অফলাইন মোড: ইন্টারনেট এলে অটো-সিঙ্ক হবে।"
                )
            }
            return@withContext false
        }

        // 1. Authenticate with Firebase Auth
        _status.update { it.copy(authState = AuthConnectionState.Connecting) }
        val uid = try {
            val auth = FirebaseAuth.getInstance(app)
            attachAuthListener(auth, dbUrl)
            val existingUser = auth.currentUser
            val user = existingUser ?: withTimeoutOrNull(12_000L) {
                auth.signInAnonymously().await().user
            }
            if (user == null) {
                _status.update {
                    it.copy(
                        authState = AuthConnectionState.Error("Firebase Auth sign-in timed out."),
                        lastErrorMessage = "Firebase Auth sign-in timed out."
                    )
                }
                return@withContext false
            }
            _status.update { it.copy(authState = AuthConnectionState.Authenticated(user.uid)) }
            user.uid
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: FirebaseAuthException) {
            val status = classifyAuthFailure(e, projectId)
            Log.w(TAG, "Firebase Auth requires setup (${e.errorCode}): ${status.reason}")
            _status.update {
                it.copy(
                    authState = status,
                    rtdbState = RtdbConnectionState.NotConfigured("Waiting for Firebase Authentication setup."),
                    lastErrorMessage = status.reason
                )
            }
            return@withContext false
        } catch (e: Exception) {
            val raw = e.message.orEmpty()
            if (isAuthConfigurationMissing(raw)) {
                val msg = "Firebase Authentication is not enabled yet for project '$projectId'. Open Firebase Console > Authentication > Sign-in method > Anonymous."
                Log.w(TAG, "Firebase Auth configuration missing ($raw)")
                _status.update {
                    it.copy(
                        authState = AuthConnectionState.ConfigurationRequired(msg),
                        rtdbState = RtdbConnectionState.NotConfigured("Waiting for Firebase Authentication setup."),
                        lastErrorMessage = msg
                    )
                }
            } else {
                val msg = e.localizedMessage ?: "Firebase Auth failed."
                Log.w(TAG, "Auth attempt failed: $msg")
                _status.update {
                    it.copy(
                        authState = AuthConnectionState.Error(msg),
                        rtdbState = RtdbConnectionState.Disconnected("Authentication error."),
                        lastErrorMessage = msg
                    )
                }
            }
            return@withContext false
        }

        // 2. Verify Realtime Database connection & keep users/$uid synced
        _status.update { it.copy(rtdbState = RtdbConnectionState.Connecting) }
        return@withContext try {
            attachConnectionListener(db, dbUrl)
            val userRoot = db.getReference("users/$uid")
            userRoot.keepSynced(true)
            startRealtimeObservers(userRoot)

            val profileRef = userRoot.child("profile")
            val payload = mapOf(
                "deviceModel" to "${Build.MANUFACTURER} ${Build.MODEL}",
                "sdkInt" to Build.VERSION.SDK_INT,
                "updatedAt" to System.currentTimeMillis()
            )
            val now = System.currentTimeMillis()
            val writeOk = withTimeoutOrNull(12_000L) {
                profileRef.updateChildren(payload).await()
                profileRef.child("updatedAt").get().await()
                true
            } ?: false

            if (writeOk) {
                wasRtdbConnected = true
                _status.update {
                    it.copy(
                        rtdbState = RtdbConnectionState.Connected(dbUrl),
                        lastSuccessfulSyncAt = now,
                        lastTestedAt = now,
                        lastErrorMessage = null
                    )
                }
                true
            } else {
                val msg = "Realtime Database write/read timed out for $dbUrl. Ensure Realtime Database is created in Firebase Console and rules allow authenticated writes."
                _status.update {
                    it.copy(
                        rtdbState = RtdbConnectionState.NotConfigured(msg),
                        lastTestedAt = now,
                        lastErrorMessage = msg
                    )
                }
                false
            }
        } catch (e: Exception) {
            val msg = e.localizedMessage ?: "Failed to connect to Realtime Database."
            Log.e(TAG, "RTDB connection failed", e)
            _status.update {
                it.copy(
                    rtdbState = RtdbConnectionState.Error(msg),
                    lastTestedAt = System.currentTimeMillis(),
                    lastErrorMessage = msg
                )
            }
            false
        }
    }

    suspend fun testFirebaseConnection(customDbUrl: String = ""): Result<String> {
        val ok = initializeAndConnect(customDbUrl)
        val st = _status.value
        return if (ok) {
            Result.success("Firebase Auth + RTDB সংযুক্ত (${st.firebaseProjectId})")
        } else {
            Result.failure(IllegalStateException(st.lastErrorMessage ?: "Firebase সংযোগ ব্যর্থ হয়েছে।"))
        }
    }

    private fun scheduleAutoSync(delayMs: Long = 500L) {
        val now = System.currentTimeMillis()
        if (now - lastAutoSyncTriggerMs < 2_500L && autoSyncJob?.isActive == true) return
        lastAutoSyncTriggerMs = now
        autoSyncJob?.cancel()
        autoSyncJob = syncScope.launch {
            delay(delayMs)
            runCatching { onAutoSyncRequested?.invoke() }
                .onFailure { Log.w(TAG, "Auto-sync callback failed", it) }
        }
    }

    private fun scheduleRemotePull(delayMs: Long = 700L) {
        remotePullJob?.cancel()
        remotePullJob = syncScope.launch {
            delay(delayMs)
            runCatching { onRemoteDataChanged?.invoke() }
                .onFailure { Log.w(TAG, "Remote pull callback failed", it) }
        }
    }

    private fun attachConnectionListener(db: FirebaseDatabase, dbUrl: String) {
        infoConnectedListener?.let { oldListener ->
            infoConnectedRef?.removeEventListener(oldListener)
        }
        val ref = db.getReference(".info/connected")
        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                val connected = snapshot.getValue(Boolean::class.java) ?: false
                val reconnected = connected && !wasRtdbConnected
                wasRtdbConnected = connected
                _status.update { current ->
                    val nextRtdb = if (connected) {
                        RtdbConnectionState.Connected(dbUrl)
                    } else if (current.rtdbState is RtdbConnectionState.Connected) {
                        RtdbConnectionState.Disconnected("Realtime Database connection interrupted.")
                    } else {
                        current.rtdbState
                    }
                    current.copy(rtdbState = nextRtdb)
                }
                if (reconnected && _status.value.cloudSyncEnabled) {
                    scheduleAutoSync(delayMs = 500L)
                }
            }

            override fun onCancelled(error: DatabaseError) {
                _status.update {
                    it.copy(
                        rtdbState = RtdbConnectionState.Error(error.message),
                        lastErrorMessage = error.message
                    )
                }
            }
        }
        ref.addValueEventListener(listener)
        infoConnectedRef = ref
        infoConnectedListener = listener
    }

    private fun startRealtimeObservers(userRoot: DatabaseReference) {
        if (observedUserRoot?.toString() == userRoot.toString() && observedChildren.isNotEmpty()) {
            return
        }
        stopRealtimeObservers()
        observedUserRoot = userRoot
        val watchedPaths = listOf("memories", "notes", "reminders", "chat_history", "task_checkpoints", "action_timeline")
        for (path in watchedPaths) {
            val childRef = userRoot.child(path)
            val listener = object : ChildEventListener {
                override fun onChildAdded(snapshot: DataSnapshot, previousChildName: String?) {
                    if (_status.value.rtdbState is RtdbConnectionState.Connected) {
                        scheduleRemotePull()
                    }
                }

                override fun onChildChanged(snapshot: DataSnapshot, previousChildName: String?) {
                    if (_status.value.rtdbState is RtdbConnectionState.Connected) {
                        scheduleRemotePull()
                    }
                }

                override fun onChildRemoved(snapshot: DataSnapshot) {}
                override fun onChildMoved(snapshot: DataSnapshot, previousChildName: String?) {}
                override fun onCancelled(error: DatabaseError) {
                    Log.w(TAG, "Realtime listener cancelled for $path: ${error.message}")
                }
            }
            childRef.addChildEventListener(listener)
            observedChildren += childRef to listener
        }
    }

    private fun stopRealtimeObservers() {
        observedChildren.forEach { (ref, listener) ->
            runCatching { ref.removeEventListener(listener) }
        }
        observedChildren.clear()
        observedUserRoot = null
    }

    private fun getUserRootRef(requireOnlineConnected: Boolean = true): DatabaseReference? {
        val st = _status.value
        val app = runCatching { FirebaseApp.getApps(context).firstOrNull() }.getOrNull() ?: return null
        val uid = (st.authState as? AuthConnectionState.Authenticated)?.uid
            ?: runCatching { FirebaseAuth.getInstance(app).currentUser?.uid }.getOrNull()
            ?: return null
        if (requireOnlineConnected && st.rtdbState !is RtdbConnectionState.Connected) return null
        val dbUrl = st.configuredDatabaseUrl.takeIf { it.isNotBlank() }
            ?: resolveDatabaseUrl("")
        if (dbUrl.isBlank()) return null
        return getDatabase(app, dbUrl).getReference("users/$uid")
    }

    suspend fun syncChatMessage(message: ChatMessageEntity): Boolean = withContext(Dispatchers.IO) {
        val root = getUserRootRef(requireOnlineConnected = false) ?: return@withContext false
        if (!_status.value.cloudSyncEnabled) return@withContext false
        val safeRole = message.role.ifBlank { "user" }
        val safeText = message.text.take(15_900).ifBlank { " " }
        val map = mapOf(
            "id" to message.id,
            "role" to safeRole,
            "text" to safeText,
            "languageTag" to message.languageTag,
            "actionSummary" to message.actionSummary,
            "timestamp" to message.timestamp,
            "voiceDurationMs" to message.voiceDurationMs,
            "transcriptSource" to message.transcriptSource,
            "timelineTaskId" to message.timelineTaskId,
            "actionStatusLabel" to message.actionStatusLabel
        )
        val isOnlineConnected = _status.value.rtdbState is RtdbConnectionState.Connected && isOnlineNow()
        if (!isOnlineConnected) {
            // Queue inside RTDB local persistence; return false so Room keeps syncedToCloud = false until server confirms.
            runCatching { root.child("chat_history").child(message.id).setValue(map) }
            return@withContext false
        }
        return@withContext runCatching {
            withTimeoutOrNull(8_000L) {
                root.child("chat_history").child(message.id).setValue(map).await()
                _status.update { it.copy(lastSuccessfulSyncAt = System.currentTimeMillis()) }
                true
            } ?: false
        }.getOrElse {
            Log.w(TAG, "Failed to sync chat message", it)
            false
        }
    }

    suspend fun clearCloudChatHistory(): Boolean = withContext(Dispatchers.IO) {
        val root = getUserRootRef(requireOnlineConnected = true) ?: return@withContext false
        return@withContext runCatching {
            withTimeoutOrNull(8_000L) {
                root.child("chat_history").removeValue().await()
                _status.update { it.copy(lastSuccessfulSyncAt = System.currentTimeMillis()) }
                true
            } ?: false
        }.getOrDefault(false)
    }

    suspend fun syncMemory(memory: MemoryEntity): Boolean = withContext(Dispatchers.IO) {
        val root = getUserRootRef(requireOnlineConnected = false) ?: return@withContext false
        if (!_status.value.cloudSyncEnabled) return@withContext false
        val safeContent = memory.content.take(1_950).ifBlank { return@withContext false }
        val map = mapOf(
            "id" to memory.id,
            "content" to safeContent,
            "category" to memory.category.ifBlank { "general" },
            "createdAt" to memory.createdAt,
            "updatedAt" to memory.updatedAt
        )
        val isOnlineConnected = _status.value.rtdbState is RtdbConnectionState.Connected && isOnlineNow()
        if (!isOnlineConnected) {
            runCatching { root.child("memories").child(memory.id).setValue(map) }
            return@withContext false
        }
        return@withContext runCatching {
            withTimeoutOrNull(8_000L) {
                root.child("memories").child(memory.id).setValue(map).await()
                _status.update { it.copy(lastSuccessfulSyncAt = System.currentTimeMillis()) }
                true
            } ?: false
        }.getOrDefault(false)
    }

    suspend fun deleteCloudMemory(id: String): Boolean = withContext(Dispatchers.IO) {
        val root = getUserRootRef(requireOnlineConnected = true) ?: return@withContext false
        return@withContext runCatching {
            withTimeoutOrNull(8_000L) {
                root.child("memories").child(id).removeValue().await()
                true
            } ?: false
        }.getOrDefault(false)
    }

    suspend fun syncNote(note: NoteEntity): Boolean = withContext(Dispatchers.IO) {
        val root = getUserRootRef(requireOnlineConnected = false) ?: return@withContext false
        if (!_status.value.cloudSyncEnabled) return@withContext false
        val map = mapOf(
            "id" to note.id,
            "title" to note.title.ifBlank { "Untitled Note" },
            "content" to note.content,
            "createdAt" to note.createdAt,
            "updatedAt" to note.updatedAt
        )
        val isOnlineConnected = _status.value.rtdbState is RtdbConnectionState.Connected && isOnlineNow()
        if (!isOnlineConnected) {
            runCatching { root.child("notes").child(note.id).setValue(map) }
            return@withContext false
        }
        return@withContext runCatching {
            withTimeoutOrNull(8_000L) {
                root.child("notes").child(note.id).setValue(map).await()
                _status.update { it.copy(lastSuccessfulSyncAt = System.currentTimeMillis()) }
                true
            } ?: false
        }.getOrDefault(false)
    }

    suspend fun deleteCloudNote(id: String): Boolean = withContext(Dispatchers.IO) {
        val root = getUserRootRef(requireOnlineConnected = true) ?: return@withContext false
        return@withContext runCatching {
            withTimeoutOrNull(8_000L) {
                root.child("notes").child(id).removeValue().await()
                true
            } ?: false
        }.getOrDefault(false)
    }

    suspend fun syncReminder(reminder: ReminderEntity): Boolean = withContext(Dispatchers.IO) {
        val root = getUserRootRef(requireOnlineConnected = false) ?: return@withContext false
        if (!_status.value.cloudSyncEnabled) return@withContext false
        val map = mapOf(
            "id" to reminder.id,
            "requestCode" to reminder.requestCode,
            "title" to reminder.title.ifBlank { "রিমাইন্ডার" },
            "notes" to reminder.notes,
            "triggerAtMillis" to reminder.triggerAtMillis,
            "isCompleted" to reminder.isCompleted,
            "isCancelled" to reminder.isCancelled,
            "createdAt" to reminder.createdAt
        )
        val isOnlineConnected = _status.value.rtdbState is RtdbConnectionState.Connected && isOnlineNow()
        if (!isOnlineConnected) {
            runCatching { root.child("reminders").child(reminder.id).setValue(map) }
            return@withContext false
        }
        return@withContext runCatching {
            withTimeoutOrNull(8_000L) {
                root.child("reminders").child(reminder.id).setValue(map).await()
                _status.update { it.copy(lastSuccessfulSyncAt = System.currentTimeMillis()) }
                true
            } ?: false
        }.getOrDefault(false)
    }

    suspend fun deleteCloudReminder(id: String): Boolean = withContext(Dispatchers.IO) {
        val root = getUserRootRef(requireOnlineConnected = true) ?: return@withContext false
        return@withContext runCatching {
            withTimeoutOrNull(8_000L) {
                root.child("reminders").child(id).removeValue().await()
                true
            } ?: false
        }.getOrDefault(false)
    }

    suspend fun syncSettings(settings: AyraSettings): Boolean = withContext(Dispatchers.IO) {
        val root = getUserRootRef(requireOnlineConnected = true) ?: return@withContext false
        return@withContext runCatching {
            // Never upload any API key or secret into Firebase RTDB.
            val map = mapOf(
                "selectedModel" to settings.geminiModelId,
                "geminiModelId" to settings.geminiModelId,
                "groqModelId" to settings.groqModelId,
                "openRouterModelId" to settings.openRouterModelId,
                "openRouterSecondaryModelId" to settings.openRouterSecondaryModelId,
                "openRouterBackupModelId" to settings.openRouterBackupModelId,
                "optionalModelId" to settings.optionalModelId,
                "optionalProviderName" to settings.optionalProviderName,
                "primaryAiProvider" to settings.primaryAiProvider.name,
                "fallbackAiProvider" to (settings.fallbackAiProvider?.name ?: "NONE"),
                "responseStyle" to settings.responseStyle.name,
                "languagePreference" to settings.languagePreference.code,
                "autoSpeakResponses" to settings.autoSpeakResponses,
                "ttsProviderType" to settings.ttsProviderType.name,
                "interruptPolicy" to settings.interruptPolicy.name,
                "lowEndModeOption" to settings.lowEndModeOption.name,
                "userPreferredName" to settings.userPreferredName,
                "updatedAt" to System.currentTimeMillis()
            )
            withTimeoutOrNull(8_000L) {
                root.child("settings").setValue(map).await()
                _status.update { it.copy(lastSuccessfulSyncAt = System.currentTimeMillis()) }
                true
            } ?: false
        }.getOrDefault(false)
    }

    suspend fun syncDeviceInfo(infoMap: Map<String, Any>): Boolean = withContext(Dispatchers.IO) {
        val root = getUserRootRef(requireOnlineConnected = true) ?: return@withContext false
        return@withContext runCatching {
            withTimeoutOrNull(8_000L) {
                root.child("device_info").setValue(infoMap).await()
                true
            } ?: false
        }.getOrDefault(false)
    }

    suspend fun fetchRemoteChatHistory(limit: Int = 60): List<ChatMessageEntity> = withContext(Dispatchers.IO) {
        val root = getUserRootRef(requireOnlineConnected = true) ?: return@withContext emptyList()
        return@withContext runCatching {
            val snap = withTimeoutOrNull(8_000L) {
                root.child("chat_history")
                    .orderByChild("timestamp")
                    .limitToLast(limit)
                    .get()
                    .await()
            } ?: return@withContext emptyList()
            snap.children.mapNotNull { child ->
                val id = child.child("id").getValue(String::class.java) ?: child.key ?: return@mapNotNull null
                val role = child.child("role").getValue(String::class.java) ?: return@mapNotNull null
                val text = child.child("text").getValue(String::class.java) ?: return@mapNotNull null
                val languageTag = child.child("languageTag").getValue(String::class.java) ?: "bn"
                val actionSummary = child.child("actionSummary").getValue(String::class.java)
                val timestamp = child.child("timestamp").readLong() ?: System.currentTimeMillis()
                val voiceDurationMs = child.child("voiceDurationMs").readLong() ?: 0L
                val transcriptSource = child.child("transcriptSource").getValue(String::class.java) ?: "text"
                val timelineTaskId = child.child("timelineTaskId").getValue(String::class.java) ?: ""
                val actionStatusLabel = child.child("actionStatusLabel").getValue(String::class.java) ?: ""
                ChatMessageEntity(
                    id = id,
                    role = role,
                    text = text,
                    languageTag = languageTag,
                    actionSummary = actionSummary,
                    isError = false,
                    timestamp = timestamp,
                    syncedToCloud = true,
                    voiceDurationMs = voiceDurationMs,
                    transcriptSource = transcriptSource,
                    timelineTaskId = timelineTaskId,
                    actionStatusLabel = actionStatusLabel
                )
            }
        }.getOrDefault(emptyList())
    }

    suspend fun syncTaskCheckpoint(checkpoint: TaskCheckpointEntity): Boolean = withContext(Dispatchers.IO) {
        val root = getUserRootRef(requireOnlineConnected = false) ?: return@withContext false
        if (!_status.value.cloudSyncEnabled) return@withContext false
        val map = mapOf(
            "taskId" to checkpoint.taskId,
            "title" to checkpoint.title.take(300),
            "intentName" to checkpoint.intentName,
            "targetPackage" to checkpoint.targetPackage,
            "queryOrArgsJson" to checkpoint.queryOrArgsJson.take(1500),
            "completedStepsJson" to checkpoint.completedStepsJson.take(3000),
            "executedActionIdsJson" to checkpoint.executedActionIdsJson.take(3000),
            "completedStepCount" to checkpoint.completedStepCount,
            "totalSteps" to checkpoint.totalSteps,
            "currentStepLabel" to checkpoint.currentStepLabel.take(300),
            "lastUserCommand" to checkpoint.lastUserCommand.take(800),
            "status" to checkpoint.status,
            "requiresSensitiveConfirm" to checkpoint.requiresSensitiveConfirm,
            "updatedAtMs" to checkpoint.updatedAtMs
        )
        val isOnlineConnected = _status.value.rtdbState is RtdbConnectionState.Connected && isOnlineNow()
        if (!isOnlineConnected) {
            runCatching { root.child("task_checkpoints").child(checkpoint.taskId).setValue(map) }
            return@withContext false
        }
        return@withContext runCatching {
            withTimeoutOrNull(8_000L) {
                root.child("task_checkpoints").child(checkpoint.taskId).setValue(map).await()
                _status.update { it.copy(lastSuccessfulSyncAt = System.currentTimeMillis()) }
                true
            } ?: false
        }.getOrDefault(false)
    }

    suspend fun deleteCloudTaskCheckpoint(taskId: String): Boolean = withContext(Dispatchers.IO) {
        val root = getUserRootRef(requireOnlineConnected = true) ?: return@withContext false
        return@withContext runCatching {
            withTimeoutOrNull(8_000L) {
                root.child("task_checkpoints").child(taskId).removeValue().await()
                true
            } ?: false
        }.getOrDefault(false)
    }

    suspend fun fetchRemoteTaskCheckpoints(): List<TaskCheckpointEntity> = withContext(Dispatchers.IO) {
        val root = getUserRootRef(requireOnlineConnected = true) ?: return@withContext emptyList()
        return@withContext runCatching {
            val snap = withTimeoutOrNull(8_000L) {
                root.child("task_checkpoints").get().await()
            } ?: return@withContext emptyList()
            snap.children.mapNotNull { child ->
                val taskId = child.child("taskId").getValue(String::class.java) ?: child.key ?: return@mapNotNull null
                val title = child.child("title").getValue(String::class.java) ?: return@mapNotNull null
                val intentName = child.child("intentName").getValue(String::class.java) ?: "CHAT"
                val rawStatus = child.child("status").getValue(String::class.java) ?: "INTERRUPTED"
                TaskCheckpointEntity(
                    taskId = taskId,
                    title = title,
                    intentName = intentName,
                    targetPackage = child.child("targetPackage").getValue(String::class.java).orEmpty(),
                    queryOrArgsJson = child.child("queryOrArgsJson").getValue(String::class.java).orEmpty(),
                    completedStepsJson = child.child("completedStepsJson").getValue(String::class.java) ?: "[]",
                    executedActionIdsJson = child.child("executedActionIdsJson").getValue(String::class.java) ?: "[]",
                    completedStepCount = child.child("completedStepCount").readLong()?.toInt() ?: 0,
                    totalSteps = child.child("totalSteps").readLong()?.toInt() ?: 1,
                    currentStepLabel = child.child("currentStepLabel").getValue(String::class.java).orEmpty(),
                    lastUserCommand = child.child("lastUserCommand").getValue(String::class.java).orEmpty(),
                    // Never restore remote task as auto-RUNNING on startup; normalize RUNNING -> INTERRUPTED safely
                    status = if (rawStatus == "RUNNING") "INTERRUPTED" else rawStatus,
                    requiresSensitiveConfirm = child.child("requiresSensitiveConfirm").getValue(Boolean::class.java) ?: false,
                    updatedAtMs = child.child("updatedAtMs").readLong() ?: System.currentTimeMillis(),
                    syncedToCloud = true
                )
            }
        }.getOrDefault(emptyList())
    }

    suspend fun syncActionTimeline(event: ActionTimelineEntity): Boolean = withContext(Dispatchers.IO) {
        val root = getUserRootRef(requireOnlineConnected = false) ?: return@withContext false
        if (!_status.value.cloudSyncEnabled) return@withContext false
        val map = mapOf(
            "id" to event.id,
            "taskId" to event.taskId,
            "turnId" to event.turnId,
            "actionId" to event.actionId,
            "stepLabel" to event.stepLabel.take(300),
            "previousState" to event.previousState.take(300),
            "currentState" to event.currentState.take(300),
            "expectedResult" to event.expectedResult.take(300),
            "actualResult" to event.actualResult.take(500),
            "errorMessage" to event.errorMessage.take(500),
            "retryCount" to event.retryCount,
            "status" to event.status,
            "createdAtMs" to event.createdAtMs
        )
        val isOnlineConnected = _status.value.rtdbState is RtdbConnectionState.Connected && isOnlineNow()
        if (!isOnlineConnected) {
            runCatching { root.child("action_timeline").child(event.id).setValue(map) }
            return@withContext false
        }
        return@withContext runCatching {
            withTimeoutOrNull(8_000L) {
                root.child("action_timeline").child(event.id).setValue(map).await()
                _status.update { it.copy(lastSuccessfulSyncAt = System.currentTimeMillis()) }
                true
            } ?: false
        }.getOrDefault(false)
    }

    suspend fun fetchRemoteActionTimeline(limit: Int = 60): List<ActionTimelineEntity> = withContext(Dispatchers.IO) {
        val root = getUserRootRef(requireOnlineConnected = true) ?: return@withContext emptyList()
        return@withContext runCatching {
            val snap = withTimeoutOrNull(8_000L) {
                root.child("action_timeline")
                    .orderByChild("createdAtMs")
                    .limitToLast(limit)
                    .get()
                    .await()
            } ?: return@withContext emptyList()
            snap.children.mapNotNull { child ->
                val id = child.child("id").getValue(String::class.java) ?: child.key ?: return@mapNotNull null
                val taskId = child.child("taskId").getValue(String::class.java) ?: return@mapNotNull null
                val actionId = child.child("actionId").getValue(String::class.java) ?: id
                ActionTimelineEntity(
                    id = id,
                    taskId = taskId,
                    turnId = child.child("turnId").getValue(String::class.java).orEmpty(),
                    actionId = actionId,
                    stepLabel = child.child("stepLabel").getValue(String::class.java).orEmpty(),
                    previousState = child.child("previousState").getValue(String::class.java).orEmpty(),
                    currentState = child.child("currentState").getValue(String::class.java).orEmpty(),
                    expectedResult = child.child("expectedResult").getValue(String::class.java).orEmpty(),
                    actualResult = child.child("actualResult").getValue(String::class.java).orEmpty(),
                    errorMessage = child.child("errorMessage").getValue(String::class.java).orEmpty(),
                    retryCount = child.child("retryCount").readLong()?.toInt() ?: 0,
                    status = child.child("status").getValue(String::class.java) ?: "SUCCESS",
                    createdAtMs = child.child("createdAtMs").readLong() ?: System.currentTimeMillis(),
                    syncedToCloud = true
                )
            }
        }.getOrDefault(emptyList())
    }

    suspend fun fetchRemoteMemories(): List<MemoryEntity> = withContext(Dispatchers.IO) {
        val root = getUserRootRef(requireOnlineConnected = true) ?: return@withContext emptyList()
        return@withContext runCatching {
            val snap = withTimeoutOrNull(8_000L) {
                root.child("memories").get().await()
            } ?: return@withContext emptyList()
            snap.children.mapNotNull { child ->
                val id = child.child("id").getValue(String::class.java) ?: child.key ?: return@mapNotNull null
                val content = child.child("content").getValue(String::class.java) ?: return@mapNotNull null
                val category = child.child("category").getValue(String::class.java) ?: "general"
                val createdAt = child.child("createdAt").readLong() ?: System.currentTimeMillis()
                val updatedAt = child.child("updatedAt").readLong() ?: createdAt
                MemoryEntity(
                    id = id,
                    content = content,
                    category = category,
                    createdAt = createdAt,
                    updatedAt = updatedAt,
                    syncedToCloud = true
                )
            }
        }.getOrDefault(emptyList())
    }

    suspend fun fetchRemoteNotes(): List<NoteEntity> = withContext(Dispatchers.IO) {
        val root = getUserRootRef(requireOnlineConnected = true) ?: return@withContext emptyList()
        return@withContext runCatching {
            val snap = withTimeoutOrNull(8_000L) {
                root.child("notes").get().await()
            } ?: return@withContext emptyList()
            snap.children.mapNotNull { child ->
                val id = child.child("id").getValue(String::class.java) ?: child.key ?: return@mapNotNull null
                val title = child.child("title").getValue(String::class.java) ?: return@mapNotNull null
                val content = child.child("content").getValue(String::class.java) ?: ""
                val createdAt = child.child("createdAt").readLong() ?: System.currentTimeMillis()
                val updatedAt = child.child("updatedAt").readLong() ?: createdAt
                NoteEntity(
                    id = id,
                    title = title,
                    content = content,
                    createdAt = createdAt,
                    updatedAt = updatedAt,
                    syncedToCloud = true
                )
            }
        }.getOrDefault(emptyList())
    }

    suspend fun fetchRemoteReminders(): List<ReminderEntity> = withContext(Dispatchers.IO) {
        val root = getUserRootRef(requireOnlineConnected = true) ?: return@withContext emptyList()
        return@withContext runCatching {
            val snap = withTimeoutOrNull(8_000L) {
                root.child("reminders").get().await()
            } ?: return@withContext emptyList()
            snap.children.mapNotNull { child ->
                val id = child.child("id").getValue(String::class.java) ?: child.key ?: return@mapNotNull null
                val title = child.child("title").getValue(String::class.java) ?: return@mapNotNull null
                val notes = child.child("notes").getValue(String::class.java) ?: ""
                val triggerAtMillis = child.child("triggerAtMillis").readLong() ?: return@mapNotNull null
                val isCompleted = child.child("isCompleted").getValue(Boolean::class.java) ?: false
                val isCancelled = child.child("isCancelled").getValue(Boolean::class.java) ?: false
                val createdAt = child.child("createdAt").readLong() ?: System.currentTimeMillis()
                val requestCode = child.child("requestCode").readLong()?.toInt()
                    ?: (id.hashCode() and 0x7FFFFFFF)
                ReminderEntity(
                    id = id,
                    requestCode = requestCode,
                    title = title,
                    notes = notes,
                    triggerAtMillis = triggerAtMillis,
                    isCompleted = isCompleted,
                    isCancelled = isCancelled,
                    createdAt = createdAt,
                    syncedToCloud = true
                )
            }
        }.getOrDefault(emptyList())
    }

    suspend fun fetchRemoteSettingsMap(): Map<String, Any?> = withContext(Dispatchers.IO) {
        val root = getUserRootRef(requireOnlineConnected = true) ?: return@withContext emptyMap()
        return@withContext runCatching {
            val snap = withTimeoutOrNull(8_000L) {
                root.child("settings").get().await()
            } ?: return@withContext emptyMap()
            val out = mutableMapOf<String, Any?>()
            snap.children.forEach { child ->
                val k = child.key ?: return@forEach
                out[k] = child.value
            }
            out
        }.getOrDefault(emptyMap())
    }

    private fun DataSnapshot.readLong(): Long? {
        return when (val v = value) {
            is Long -> v
            is Int -> v.toLong()
            is Number -> v.toLong()
            is String -> v.toLongOrNull()
            else -> null
        }
    }

    fun release() {
        stopRealtimeObservers()
        detachAuthListener()
        infoConnectedListener?.let { listener ->
            infoConnectedRef?.removeEventListener(listener)
        }
        infoConnectedListener = null
        infoConnectedRef = null
        runCatching {
            connectivityManager?.unregisterNetworkCallback(networkCallback)
        }
        syncScope.cancel()
    }

    internal fun isAuthConfigurationMissing(rawMessage: String): Boolean {
        val upper = rawMessage.uppercase()
        return "CONFIGURATION_NOT_FOUND" in upper ||
            "OPERATION_NOT_ALLOWED" in upper ||
            "ADMIN_ONLY_OPERATION" in upper
    }

    internal fun classifyAuthFailure(e: FirebaseAuthException, projectId: String): AuthConnectionState.ConfigurationRequired {
        val code = e.errorCode
        val msg = if (code == "ERROR_OPERATION_NOT_ALLOWED" || isAuthConfigurationMissing(e.message.orEmpty())) {
            "Anonymous Authentication is not enabled in Firebase Console for project '$projectId'. Enable Authentication > Sign-in method > Anonymous."
        } else {
            e.localizedMessage ?: "Firebase Auth requires configuration ($code)."
        }
        return AuthConnectionState.ConfigurationRequired(msg)
    }

    companion object {
        @Volatile
        private var persistenceConfigured = false

        @Synchronized
        internal fun ensurePersistenceEnabled(db: FirebaseDatabase) {
            if (!persistenceConfigured) {
                runCatching { db.setPersistenceEnabled(true) }
                persistenceConfigured = true
            }
        }
    }
}
