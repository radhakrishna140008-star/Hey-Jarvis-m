package com.example.data.cloud

import android.content.Context
import com.example.R
import com.example.data.local.AssistantLanguage
import com.example.data.local.IndianGirlVoicePersona
import com.example.data.local.JarvisUserPreferences
import com.example.data.local.MemoryCategory
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

class JarvisCloudRepository(private val db: FirebaseFirestore) {

    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private val auth = Firebase.auth

    private fun requireUserId(): String {
        val uid = auth.currentUser?.uid
        check(!uid.isNullOrBlank()) {
            "User must be signed in with Google before accessing Firestore."
        }
        return uid
    }

    private fun userDoc(uid: String) = db.collection("users").document(uid)
    private fun memoriesCol(uid: String) = userDoc(uid).collection("memories")
    private fun logsCol(uid: String) = userDoc(uid).collection("commandLogs")

    fun observePreferences(expectedUid: String): Flow<CloudUserPreference?> = flow {
        val uid = requireUserId()
        check(uid == expectedUid) { "Active user changed." }
        val docRef = userDoc(uid)
        emitAll(
            docRef.snapshots()
                .map { snapshot ->
                    snapshot.toObject(
                        CloudUserPreference::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    val fsError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (fsError == null && error is CancellationException) throw error
                    val exceptionToLog = fsError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.GET, docRef.path)
                    }
                    throw error
                }
        )
    }

    fun observeMemories(expectedUid: String): Flow<List<CloudMemory>> = flow {
        val uid = requireUserId()
        check(uid == expectedUid) { "Active user changed." }
        val colRef = memoriesCol(uid)
        emitAll(
            colRef
                .orderBy("createdAt", Query.Direction.DESCENDING)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        CloudMemory::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    val fsError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (fsError == null && error is CancellationException) throw error
                    val exceptionToLog = fsError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, colRef.path)
                    }
                    throw error
                }
        )
    }

    fun observeCommandLogs(expectedUid: String): Flow<List<CloudCommandLog>> = flow {
        val uid = requireUserId()
        check(uid == expectedUid) { "Active user changed." }
        val colRef = logsCol(uid)
        emitAll(
            colRef
                .orderBy("createdAt", Query.Direction.DESCENDING)
                .limit(50)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        CloudCommandLog::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    val fsError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (fsError == null && error is CancellationException) throw error
                    val exceptionToLog = fsError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, colRef.path)
                    }
                    throw error
                }
        )
    }

    suspend fun upsertPreferences(prefs: JarvisUserPreferences): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}"
        return try {
            val uid = requireUserId()
            val ref = userDoc(uid)
            docPath = ref.path
            val safeAssistantName = prefs.assistantName.trim().ifBlank { "JARVIS" }.take(40)
            val safeCallerName = prefs.userAddressName.trim().ifBlank { "Sir" }.take(40)

            val existing = ref.get().await()
            if (existing.exists()) {
                ref.update(
                    mapOf(
                        "assistantName" to safeAssistantName,
                        "userAddressName" to safeCallerName,
                        "language" to prefs.language.name,
                        "voicePersona" to prefs.voicePersona.name,
                        "hdHumanVoiceEnabled" to prefs.hdHumanVoiceEnabled,
                        "friendlyCompanionMode" to prefs.friendlyCompanionMode,
                        "conciseReplies" to prefs.conciseReplies,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            } else {
                ref.set(
                    mapOf(
                        "userId" to uid,
                        "assistantName" to safeAssistantName,
                        "userAddressName" to safeCallerName,
                        "language" to prefs.language.name,
                        "voicePersona" to prefs.voicePersona.name,
                        "hdHumanVoiceEnabled" to prefs.hdHumanVoiceEnabled,
                        "friendlyCompanionMode" to prefs.friendlyCompanionMode,
                        "conciseReplies" to prefs.conciseReplies,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docPath)
            Result.failure(e)
        }
    }

    suspend fun addMemory(
        category: MemoryCategory,
        title: String,
        content: String
    ): Result<String> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/memories"
        return try {
            val uid = requireUserId()
            val cleanTitle = title.trim().ifBlank { category.label }.take(120)
            val cleanContent = content.trim().take(1000)
            require(cleanContent.isNotEmpty()) { "Memory content must not be empty." }
            val ref = memoriesCol(uid).document()
            docPath = ref.path
            ref.set(
                mapOf(
                    "userId" to uid,
                    "category" to category.name,
                    "title" to cleanTitle,
                    "content" to cleanContent,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(ref.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteMemory(memoryId: String): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/memories/$memoryId"
        return try {
            val uid = requireUserId()
            require(memoryId.isNotBlank()) { "Memory ID must not be blank." }
            val ref = memoriesCol(uid).document(memoryId)
            docPath = ref.path
            ref.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    suspend fun clearAllMemories(): Result<Unit> {
        var colPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/memories"
        return try {
            val uid = requireUserId()
            val col = memoriesCol(uid)
            colPath = col.path
            val snapshot = col.get().await()
            val batch = db.batch()
            snapshot.documents.forEach { batch.delete(it.reference) }
            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, colPath)
            Result.failure(e)
        }
    }

    suspend fun addCommandLog(
        utterance: String,
        reply: String,
        stepsSummary: String,
        status: String
    ): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/commandLogs"
        return try {
            val uid = requireUserId()
            val safeStatus = status.takeIf { it in ALLOWED_STATUSES } ?: "SUCCESS"
            val ref = logsCol(uid).document()
            docPath = ref.path
            ref.set(
                mapOf(
                    "userId" to uid,
                    "userUtterance" to utterance.trim().ifBlank { "(empty)" }.take(1000),
                    "jarvisReply" to reply.trim().ifBlank { "(ok)" }.take(2000),
                    "stepsSummary" to stepsSummary.trim().take(500),
                    "status" to safeStatus,
                    "createdAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    companion object {
        private val ALLOWED_STATUSES = setOf(
            "SUCCESS", "PARTIAL", "AWAITING_CONFIRMATION", "GUIDANCE_ONLY", "BLOCKED", "FAILED"
        )

        fun safeLanguage(raw: String): AssistantLanguage =
            AssistantLanguage.entries.firstOrNull { it.name == raw } ?: AssistantLanguage.HINGLISH

        fun safePersona(raw: String): IndianGirlVoicePersona =
            IndianGirlVoicePersona.entries.firstOrNull { it.name == raw } ?: IndianGirlVoicePersona.AANYA

        fun safeCategory(raw: String): MemoryCategory =
            MemoryCategory.entries.firstOrNull { it.name == raw } ?: MemoryCategory.GENERAL
    }
}
