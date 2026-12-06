package com.example.data.firebase

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.util.Log
import com.example.data.local.ChatMessageEntity
import com.example.data.local.MemoryEntity
import com.example.data.local.NoteEntity
import com.example.data.local.ReminderEntity
import com.example.data.repository.AyraSettings
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ValueEventListener
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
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

    private var infoConnectedListener: ValueEventListener? = null
    private var infoConnectedRef: DatabaseReference? = null

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            refreshInternetState()
        }

        override fun onLost(network: Network) {
            refreshInternetState()
        }

        override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
            refreshInternetState()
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
                    !hasFirebase -> AiServiceStatus.Error("AI service not configured (missing Firebase config)")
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
                    RtdbConnectionState.Disconnected("Cloud Sync Unavailable")
                },
                lastErrorMessage = if (cloudSyncEnabled) current.lastErrorMessage else null
            )
        }
    }

    fun disableCloudSync() {
        infoConnectedListener?.let { listener ->
            infoConnectedRef?.removeEventListener(listener)
        }
        infoConnectedListener = null
        infoConnectedRef = null
        _status.update { current ->
            current.copy(
                cloudSyncEnabled = false,
                authState = AuthConnectionState.Idle,
                rtdbState = RtdbConnectionState.Disconnected("Cloud Sync Unavailable"),
                lastErrorMessage = null
            )
        }
    }

    fun isOnlineNow(): Boolean {
        val cm = connectivityManager ?: return false
        val active = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(active) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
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

        if (!online) {
            _status.update {
                it.copy(
                    authState = AuthConnectionState.Idle,
                    rtdbState = RtdbConnectionState.Disconnected("Cloud Sync Unavailable (offline)"),
                    lastErrorMessage = "Offline mode active."
                )
            }
            return@withContext false
        }

        // 1. Authenticate anonymously
        _status.update { it.copy(authState = AuthConnectionState.Connecting) }
        val uid = try {
            val auth = FirebaseAuth.getInstance(app)
            val existingUser = auth.currentUser
            val user = existingUser ?: withTimeoutOrNull(12_000L) {
                auth.signInAnonymously().await().user
            }
            if (user == null) {
                _status.update {
                    it.copy(
                        authState = AuthConnectionState.Error("Anonymous sign-in timed out."),
                        lastErrorMessage = "Anonymous sign-in timed out."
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
                val msg = "Firebase Authentication is not enabled yet for project '$projectId'. Open Firebase Console > Authentication > Get Started, enable Anonymous Sign-In, then tap Connect & Sync."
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

        // 2. Verify Realtime Database connection & write device_info/profile
        if (dbUrl.isBlank()) {
            _status.update {
                it.copy(
                    rtdbState = RtdbConnectionState.NotConfigured(
                        "Realtime Database URL is not configured. Create a Realtime Database in Firebase Console and set its URL in Settings."
                    )
                )
            }
            return@withContext false
        }

        _status.update { it.copy(rtdbState = RtdbConnectionState.Connecting) }
        return@withContext try {
            val db = FirebaseDatabase.getInstance(app, dbUrl)
            attachConnectionListener(db, dbUrl)

            val profileRef = db.getReference("users/$uid/profile")
            val payload = mapOf(
                "deviceModel" to "${Build.MANUFACTURER} ${Build.MODEL}",
                "sdkInt" to Build.VERSION.SDK_INT,
                "updatedAt" to System.currentTimeMillis()
            )
            val now = System.currentTimeMillis()
            val writeOk = withTimeoutOrNull(10_000L) {
                profileRef.updateChildren(payload).await()
                profileRef.child("updatedAt").get().await()
                true
            } ?: false

            if (writeOk) {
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

    private fun attachConnectionListener(db: FirebaseDatabase, dbUrl: String) {
        infoConnectedListener?.let { oldListener ->
            infoConnectedRef?.removeEventListener(oldListener)
        }
        val ref = db.getReference(".info/connected")
        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                val connected = snapshot.getValue(Boolean::class.java) ?: false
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

    private fun getUserRootRef(): DatabaseReference? {
        val st = _status.value
        val uid = (st.authState as? AuthConnectionState.Authenticated)?.uid ?: return null
        if (st.rtdbState !is RtdbConnectionState.Connected) return null
        val app = FirebaseApp.getApps(context).firstOrNull() ?: return null
        val dbUrl = st.configuredDatabaseUrl.takeIf { it.isNotBlank() } ?: return null
        return FirebaseDatabase.getInstance(app, dbUrl).getReference("users/$uid")
    }

    suspend fun syncChatMessage(message: ChatMessageEntity): Boolean = withContext(Dispatchers.IO) {
        val root = getUserRootRef() ?: return@withContext false
        return@withContext runCatching {
            val map = mapOf(
                "id" to message.id,
                "role" to message.role,
                "text" to message.text,
                "languageTag" to message.languageTag,
                "actionSummary" to message.actionSummary,
                "timestamp" to message.timestamp
            )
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
        val root = getUserRootRef() ?: return@withContext false
        return@withContext runCatching {
            withTimeoutOrNull(8_000L) {
                root.child("chat_history").removeValue().await()
                _status.update { it.copy(lastSuccessfulSyncAt = System.currentTimeMillis()) }
                true
            } ?: false
        }.getOrDefault(false)
    }

    suspend fun syncMemory(memory: MemoryEntity): Boolean = withContext(Dispatchers.IO) {
        val root = getUserRootRef() ?: return@withContext false
        return@withContext runCatching {
            val map = mapOf(
                "id" to memory.id,
                "content" to memory.content,
                "category" to memory.category,
                "createdAt" to memory.createdAt,
                "updatedAt" to memory.updatedAt
            )
            withTimeoutOrNull(8_000L) {
                root.child("memories").child(memory.id).setValue(map).await()
                _status.update { it.copy(lastSuccessfulSyncAt = System.currentTimeMillis()) }
                true
            } ?: false
        }.getOrDefault(false)
    }

    suspend fun deleteCloudMemory(id: String): Boolean = withContext(Dispatchers.IO) {
        val root = getUserRootRef() ?: return@withContext false
        return@withContext runCatching {
            withTimeoutOrNull(8_000L) {
                root.child("memories").child(id).removeValue().await()
                true
            } ?: false
        }.getOrDefault(false)
    }

    suspend fun syncNote(note: NoteEntity): Boolean = withContext(Dispatchers.IO) {
        val root = getUserRootRef() ?: return@withContext false
        return@withContext runCatching {
            val map = mapOf(
                "id" to note.id,
                "title" to note.title,
                "content" to note.content,
                "createdAt" to note.createdAt,
                "updatedAt" to note.updatedAt
            )
            withTimeoutOrNull(8_000L) {
                root.child("notes").child(note.id).setValue(map).await()
                _status.update { it.copy(lastSuccessfulSyncAt = System.currentTimeMillis()) }
                true
            } ?: false
        }.getOrDefault(false)
    }

    suspend fun deleteCloudNote(id: String): Boolean = withContext(Dispatchers.IO) {
        val root = getUserRootRef() ?: return@withContext false
        return@withContext runCatching {
            withTimeoutOrNull(8_000L) {
                root.child("notes").child(id).removeValue().await()
                true
            } ?: false
        }.getOrDefault(false)
    }

    suspend fun syncReminder(reminder: ReminderEntity): Boolean = withContext(Dispatchers.IO) {
        val root = getUserRootRef() ?: return@withContext false
        return@withContext runCatching {
            val map = mapOf(
                "id" to reminder.id,
                "title" to reminder.title,
                "notes" to reminder.notes,
                "triggerAtMillis" to reminder.triggerAtMillis,
                "isCompleted" to reminder.isCompleted,
                "isCancelled" to reminder.isCancelled,
                "createdAt" to reminder.createdAt
            )
            withTimeoutOrNull(8_000L) {
                root.child("reminders").child(reminder.id).setValue(map).await()
                _status.update { it.copy(lastSuccessfulSyncAt = System.currentTimeMillis()) }
                true
            } ?: false
        }.getOrDefault(false)
    }

    suspend fun deleteCloudReminder(id: String): Boolean = withContext(Dispatchers.IO) {
        val root = getUserRootRef() ?: return@withContext false
        return@withContext runCatching {
            withTimeoutOrNull(8_000L) {
                root.child("reminders").child(id).removeValue().await()
                true
            } ?: false
        }.getOrDefault(false)
    }

    suspend fun syncSettings(settings: AyraSettings): Boolean = withContext(Dispatchers.IO) {
        val root = getUserRootRef() ?: return@withContext false
        return@withContext runCatching {
            val map = mapOf(
                "selectedModel" to settings.geminiModelId,
                "grokModelId" to settings.grokModelId,
                "primaryAiProvider" to settings.primaryAiProvider.name,
                "responseStyle" to settings.responseStyle.name,
                "languagePreference" to settings.languagePreference.code,
                "autoSpeakResponses" to settings.autoSpeakResponses,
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
        val root = getUserRootRef() ?: return@withContext false
        return@withContext runCatching {
            withTimeoutOrNull(8_000L) {
                root.child("device_info").setValue(infoMap).await()
                true
            } ?: false
        }.getOrDefault(false)
    }

    suspend fun fetchRemoteMemories(): List<MemoryEntity> = withContext(Dispatchers.IO) {
        val root = getUserRootRef() ?: return@withContext emptyList()
        return@withContext runCatching {
            val snap = withTimeoutOrNull(8_000L) {
                root.child("memories").get().await()
            } ?: return@withContext emptyList()
            snap.children.mapNotNull { child ->
                val id = child.child("id").getValue(String::class.java) ?: child.key ?: return@mapNotNull null
                val content = child.child("content").getValue(String::class.java) ?: return@mapNotNull null
                val category = child.child("category").getValue(String::class.java) ?: "general"
                val createdAt = child.child("createdAt").getValue(Long::class.java) ?: System.currentTimeMillis()
                val updatedAt = child.child("updatedAt").getValue(Long::class.java) ?: createdAt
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

    fun release() {
        infoConnectedListener?.let { listener ->
            infoConnectedRef?.removeEventListener(listener)
        }
        runCatching {
            connectivityManager?.unregisterNetworkCallback(networkCallback)
        }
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
}
