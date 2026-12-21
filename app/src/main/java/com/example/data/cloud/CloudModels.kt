package com.example.data.cloud

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

@Keep
@IgnoreExtraProperties
data class CloudUserPreference(
    @DocumentId val id: String = "",
    val userId: String = "",
    val assistantName: String = "JARVIS",
    val userAddressName: String = "Sir",
    val language: String = "HINGLISH",
    val voicePersona: String = "AANYA",
    val hdHumanVoiceEnabled: Boolean = true,
    val friendlyCompanionMode: Boolean = true,
    val conciseReplies: Boolean = true,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class CloudMemory(
    @DocumentId val id: String = "",
    val userId: String = "",
    val category: String = "GENERAL",
    val title: String = "",
    val content: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class CloudCommandLog(
    @DocumentId val id: String = "",
    val userId: String = "",
    val userUtterance: String = "",
    val jarvisReply: String = "",
    val stepsSummary: String = "",
    val status: String = "SUCCESS",
    @ServerTimestamp val createdAt: Timestamp? = null
)
