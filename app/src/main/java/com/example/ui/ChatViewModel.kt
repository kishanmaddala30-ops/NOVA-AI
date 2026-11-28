package com.example.ui

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.ai.GeminiChatService
import com.example.data.AssistantModel
import com.example.data.AssistantPersona
import com.example.data.ChatMessage
import com.example.data.ChatRepository
import com.example.data.Conversation
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private const val TAG = "ChatViewModel"

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}

data class ChatComposerState(
    val activeConversationId: String? = null,
    val selectedModel: AssistantModel = AssistantModel.FLASH_3_8,
    val selectedPersona: AssistantPersona = AssistantPersona.ASSISTANT,
    val pendingImageUri: Uri? = null,
    val isGenerating: Boolean = false,
    val streamingText: String? = null,
    val errorMessage: String? = null,
    val searchQuery: String = ""
)

class ChatViewModel(
    private val repository: ChatRepository,
    private val geminiService: GeminiChatService,
    private val currentUserId: String
) : ViewModel() {

    private val _composerState = MutableStateFlow(ChatComposerState())
    val composerState: StateFlow<ChatComposerState> = _composerState.asStateFlow()

    private val _activeConversationId = MutableStateFlow<String?>(null)
    private var generationJob: Job? = null

    val conversationsState: StateFlow<UiState<List<Conversation>>> =
        repository.observeConversations(currentUserId)
            .map<List<Conversation>, UiState<List<Conversation>>> { UiState.Success(it) }
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                val rootError = firestoreError ?: error
                Log.w(TAG, "Error observing conversations", rootError)
                emit(UiState.Error(rootError.message ?: "Failed to load conversations."))
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000L),
                initialValue = UiState.Loading
            )

    @OptIn(ExperimentalCoroutinesApi::class)
    val messagesState: StateFlow<UiState<List<ChatMessage>>> =
        _activeConversationId
            .flatMapLatest { convId ->
                if (convId.isNullOrBlank()) {
                    flowOf(UiState.Success(emptyList()))
                } else {
                    repository.observeMessages(currentUserId, convId)
                        .map<List<ChatMessage>, UiState<List<ChatMessage>>> { UiState.Success(it) }
                        .catch { error ->
                            val firestoreError = generateSequence(error) { it.cause }
                                .filterIsInstance<FirebaseFirestoreException>()
                                .firstOrNull()
                            if (firestoreError == null && error is CancellationException) throw error
                            val rootError = firestoreError ?: error
                            Log.w(TAG, "Error observing messages", rootError)
                            emit(UiState.Error(rootError.message ?: "Failed to load messages."))
                        }
                }
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000L),
                initialValue = UiState.Success(emptyList())
            )

    fun startNewChat() {
        generationJob?.cancel()
        _activeConversationId.value = null
        _composerState.update {
            it.copy(
                activeConversationId = null,
                pendingImageUri = null,
                isGenerating = false,
                streamingText = null,
                errorMessage = null
            )
        }
    }

    fun selectConversation(conversation: Conversation) {
        if (conversation.id == _activeConversationId.value) return
        generationJob?.cancel()
        _activeConversationId.value = conversation.id
        _composerState.update {
            it.copy(
                activeConversationId = conversation.id,
                selectedModel = AssistantModel.fromId(conversation.modelId),
                selectedPersona = AssistantPersona.fromId(conversation.personaId),
                pendingImageUri = null,
                isGenerating = false,
                streamingText = null,
                errorMessage = null
            )
        }
    }

    fun setModelAndPersona(model: AssistantModel, persona: AssistantPersona) {
        _composerState.update {
            it.copy(selectedModel = model, selectedPersona = persona)
        }
        val activeId = _activeConversationId.value
        if (!activeId.isNullOrBlank()) {
            viewModelScope.launch {
                repository.updateConversationSettings(
                    conversationId = activeId,
                    modelId = model.modelId,
                    personaId = persona.personaId
                )
            }
        }
    }

    fun setPendingImageUri(uri: Uri?) {
        _composerState.update { it.copy(pendingImageUri = uri) }
    }

    fun updateSearchQuery(query: String) {
        _composerState.update { it.copy(searchQuery = query) }
    }

    fun dismissError() {
        _composerState.update { it.copy(errorMessage = null) }
    }

    fun renameConversation(conversationId: String, newTitle: String) {
        viewModelScope.launch {
            val result = repository.renameConversation(conversationId, newTitle)
            result.onFailure { e ->
                _composerState.update {
                    it.copy(errorMessage = e.localizedMessage ?: "Could not rename conversation.")
                }
            }
        }
    }

    fun togglePinConversation(conversation: Conversation) {
        viewModelScope.launch {
            val result = repository.togglePinConversation(conversation.id, !conversation.pinned)
            result.onFailure { e ->
                _composerState.update {
                    it.copy(errorMessage = e.localizedMessage ?: "Could not update pin status.")
                }
            }
        }
    }

    fun deleteConversation(conversationId: String) {
        viewModelScope.launch {
            if (_activeConversationId.value == conversationId) {
                startNewChat()
            }
            val result = repository.deleteConversation(conversationId)
            result.onFailure { e ->
                _composerState.update {
                    it.copy(errorMessage = e.localizedMessage ?: "Could not delete conversation.")
                }
            }
        }
    }

    fun stopGenerating() {
        generationJob?.cancel()
    }

    fun sendMessage(rawPrompt: String, context: Context) {
        val trimmedPrompt = rawPrompt.trim()
        val imageUri = _composerState.value.pendingImageUri
        if (trimmedPrompt.isEmpty() && imageUri == null) return
        if (_composerState.value.isGenerating) return

        val effectivePrompt = trimmedPrompt.ifEmpty { "Analyze this image." }
        val chosenModel = _composerState.value.selectedModel
        val chosenPersona = _composerState.value.selectedPersona
        val currentMessages = (messagesState.value as? UiState.Success)?.data.orEmpty()

        generationJob = viewModelScope.launch {
            _composerState.update {
                it.copy(
                    isGenerating = true,
                    streamingText = "",
                    pendingImageUri = null,
                    errorMessage = null
                )
            }

            var targetConversationId = _activeConversationId.value
            val isBrandNewConversation = targetConversationId.isNullOrBlank()
            val accumulatedReply = StringBuilder()

            try {
                if (targetConversationId.isNullOrBlank()) {
                    val initialTitle = effectivePrompt.replace("\n", " ").take(48)
                    val createResult = repository.createConversation(
                        title = initialTitle,
                        modelId = chosenModel.modelId,
                        personaId = chosenPersona.personaId,
                        firstPreview = effectivePrompt
                    )
                    targetConversationId = createResult.getOrThrow()
                    _activeConversationId.value = targetConversationId
                    _composerState.update { it.copy(activeConversationId = targetConversationId) }
                }

                val convId = targetConversationId
                val userMsgResult = repository.addMessage(
                    conversationId = convId,
                    role = "user",
                    text = effectivePrompt,
                    hasAttachment = imageUri != null,
                    attachmentLabel = if (imageUri != null) "Image attached" else null
                )
                userMsgResult.getOrThrow()

                val bitmap = if (imageUri != null) {
                    geminiService.decodeScaledBitmap(context.applicationContext, imageUri)
                } else {
                    null
                }

                // Auto-generate a crisp title in parallel for brand new threads
                if (isBrandNewConversation) {
                    launch {
                        val smartTitle = geminiService.generateShortTitle(effectivePrompt)
                        if (smartTitle.isNotBlank()) {
                            repository.renameConversation(convId, smartTitle)
                        }
                    }
                }

                geminiService.streamReply(
                    historyMessages = currentMessages,
                    promptText = effectivePrompt,
                    imageBitmap = bitmap,
                    modelId = chosenModel.modelId,
                    personaId = chosenPersona.personaId
                ).collect { partial ->
                    accumulatedReply.clear()
                    accumulatedReply.append(partial)
                    _composerState.update { it.copy(streamingText = partial) }
                }

                val finalReply = accumulatedReply.toString().trim()
                if (finalReply.isNotEmpty()) {
                    repository.addMessage(
                        conversationId = convId,
                        role = "model",
                        text = finalReply,
                        modelUsed = chosenModel.modelId
                    ).getOrThrow()

                    repository.updateConversationMeta(
                        conversationId = convId,
                        lastMessagePreview = finalReply.replace("\n", " ").take(120),
                        messageCount = (currentMessages.size + 2).toLong()
                    )
                }
            } catch (e: CancellationException) {
                // If user tapped Stop mid-stream and we have partial content, persist it
                val convId = targetConversationId
                val partial = accumulatedReply.toString().trim()
                if (!convId.isNullOrBlank() && partial.isNotEmpty()) {
                    runCatching {
                        repository.addMessage(
                            conversationId = convId,
                            role = "model",
                            text = "$partial\n\n*(Stopped)*",
                            modelUsed = chosenModel.modelId
                        )
                    }
                }
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Failed to send or stream AI response", e)
                _composerState.update {
                    it.copy(
                        errorMessage = e.localizedMessage ?: "Failed to get response from NovaChat."
                    )
                }
            } finally {
                _composerState.update {
                    it.copy(
                        isGenerating = false,
                        streamingText = null
                    )
                }
            }
        }
    }

    fun regenerateLastReply() {
        if (_composerState.value.isGenerating) return
        val convId = _activeConversationId.value ?: return
        val currentMessages = (messagesState.value as? UiState.Success)?.data.orEmpty()
        if (currentMessages.isEmpty()) return

        val lastModelMsg = currentMessages.lastOrNull { it.role == "model" }
        val lastUserIndex = currentMessages.indexOfLast { it.role == "user" }
        if (lastUserIndex == -1) return

        val lastUserMsg = currentMessages[lastUserIndex]
        val historyBeforeTurn = currentMessages.take(lastUserIndex)
        val chosenModel = _composerState.value.selectedModel
        val chosenPersona = _composerState.value.selectedPersona

        generationJob = viewModelScope.launch {
            _composerState.update {
                it.copy(isGenerating = true, streamingText = "", errorMessage = null)
            }
            val accumulatedReply = StringBuilder()
            try {
                geminiService.streamReply(
                    historyMessages = historyBeforeTurn,
                    promptText = lastUserMsg.text,
                    imageBitmap = null,
                    modelId = chosenModel.modelId,
                    personaId = chosenPersona.personaId
                ).collect { partial ->
                    accumulatedReply.clear()
                    accumulatedReply.append(partial)
                    _composerState.update { it.copy(streamingText = partial) }
                }

                val finalReply = accumulatedReply.toString().trim()
                if (finalReply.isNotEmpty()) {
                    if (lastModelMsg != null && lastModelMsg.id.isNotBlank()) {
                        repository.updateMessageText(
                            conversationId = convId,
                            messageId = lastModelMsg.id,
                            newText = finalReply,
                            modelUsed = chosenModel.modelId
                        ).getOrThrow()
                    } else {
                        repository.addMessage(
                            conversationId = convId,
                            role = "model",
                            text = finalReply,
                            modelUsed = chosenModel.modelId
                        ).getOrThrow()
                    }
                    repository.updateConversationMeta(
                        conversationId = convId,
                        lastMessagePreview = finalReply.replace("\n", " ").take(120),
                        messageCount = currentMessages.size.toLong()
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Failed to regenerate reply", e)
                _composerState.update {
                    it.copy(errorMessage = e.localizedMessage ?: "Failed to regenerate reply.")
                }
            } finally {
                _composerState.update {
                    it.copy(isGenerating = false, streamingText = null)
                }
            }
        }
    }
}
