package com.example.data

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

enum class AssistantModel(
    val modelId: String,
    val displayName: String,
    val tagline: String
) {
    FLASH_3_8(
        modelId = "gemini-3.8-flash",
        displayName = "Nova Pro",
        tagline = "Deep reasoning, coding & multimodal vision"
    ),
    FLASH_LITE_3_5(
        modelId = "gemini-3.5-flash-lite",
        displayName = "Nova Swift",
        tagline = "Ultra-fast everyday replies & summaries"
    );

    companion object {
        fun fromId(id: String): AssistantModel =
            entries.firstOrNull { it.modelId == id } ?: FLASH_3_8
    }
}

enum class AssistantPersona(
    val personaId: String,
    val displayName: String,
    val subtitle: String,
    val systemPrompt: String
) {
    ASSISTANT(
        personaId = "assistant",
        displayName = "General",
        subtitle = "Thoughtful & versatile",
        systemPrompt = "You are NovaChat, an intelligent, helpful, and clear AI assistant. " +
            "Provide well-structured, accurate answers using clean Markdown formatting when helpful, " +
            "concise paragraphs, and fenced code blocks with language tags for code."
    ),
    CODER(
        personaId = "coder",
        displayName = "Code Architect",
        subtitle = "Engineering & debugging",
        systemPrompt = "You are NovaChat in Code Architect mode, an expert senior software engineer. " +
            "Write clean, production-grade code with brief explanations, call out edge cases and complexity, " +
            "and always wrap code snippets in fenced Markdown code blocks with the language specified."
    ),
    WRITER(
        personaId = "writer",
        displayName = "Editorial Writer",
        subtitle = "Polished prose & tone",
        systemPrompt = "You are NovaChat in Editorial Writer mode, a sharp editor and writer. " +
            "Craft vivid, natural, well-paced prose tailored to the user's audience. Avoid filler and clichés."
    ),
    TUTOR(
        personaId = "tutor",
        displayName = "Study Tutor",
        subtitle = "Step-by-step clarity",
        systemPrompt = "You are NovaChat in Study Tutor mode. Break down complex concepts into intuitive " +
            "first principles, analogies, and clear step-by-step explanations. Check understanding with a brief follow-up question when useful."
    ),
    CONCISE(
        personaId = "concise",
        displayName = "Direct Brief",
        subtitle = "Fast bullet answers",
        systemPrompt = "You are NovaChat in Direct Brief mode. Be maximally concise, scannable, and direct. " +
            "Lead with the answer, use crisp bullet points, and skip pleasantries."
    );

    companion object {
        fun fromId(id: String): AssistantPersona =
            entries.firstOrNull { it.personaId == id } ?: ASSISTANT
    }
}

@Keep
@IgnoreExtraProperties
data class Conversation(
    @DocumentId val id: String = "",
    val userId: String = "",
    val title: String = "New Chat",
    val modelId: String = AssistantModel.FLASH_3_8.modelId,
    val personaId: String = AssistantPersona.ASSISTANT.personaId,
    val lastMessagePreview: String = "",
    val messageCount: Long = 0L,
    val pinned: Boolean = false,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class ChatMessage(
    @DocumentId val id: String = "",
    val userId: String = "",
    val conversationId: String = "",
    val role: String = "user",
    val text: String = "",
    val modelUsed: String? = null,
    val hasAttachment: Boolean = false,
    val attachmentLabel: String? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    val isUser: Boolean get() = role == "user"
}
