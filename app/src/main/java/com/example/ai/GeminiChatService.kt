package com.example.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Log
import com.example.data.AssistantModel
import com.example.data.AssistantPersona
import com.example.data.ChatMessage
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.util.concurrent.ConcurrentHashMap

private const val TAG = "GeminiChatService"

class GeminiChatService {

    private val modelCache = ConcurrentHashMap<String, GenerativeModel>()

    private val titleModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = AssistantModel.FLASH_LITE_3_5.modelId,
            generationConfig = generationConfig {
                temperature = 0.4f
                maxOutputTokens = 32
            }
        )
    }

    private fun getOrCreateModel(
        modelId: String,
        personaId: String
    ): GenerativeModel {
        val safeModel = AssistantModel.fromId(modelId)
        val safePersona = AssistantPersona.fromId(personaId)
        val cacheKey = "${safeModel.modelId}:${safePersona.personaId}"
        return modelCache.getOrPut(cacheKey) {
            Firebase.ai.generativeModel(
                modelName = safeModel.modelId,
                generationConfig = generationConfig {
                    temperature = 0.7f
                },
                systemInstruction = content {
                    text(safePersona.systemPrompt)
                }
            )
        }
    }

    fun streamReply(
        historyMessages: List<ChatMessage>,
        promptText: String,
        imageBitmap: Bitmap?,
        modelId: String,
        personaId: String
    ): Flow<String> = flow {
        val model = getOrCreateModel(modelId, personaId)
        // Keep last 24 turns to maintain deep context while staying fast
        val chatHistory = historyMessages
            .takeLast(24)
            .filter { it.text.isNotBlank() }
            .map { msg ->
                val role = if (msg.role == "model") "model" else "user"
                content(role) {
                    text(msg.text)
                }
            }

        val chat = model.startChat(history = chatHistory)
        val outgoingContent = content("user") {
            if (imageBitmap != null) {
                image(imageBitmap)
            }
            if (promptText.isNotBlank()) {
                text(promptText)
            } else if (imageBitmap != null) {
                text("Describe and analyze this image.")
            }
        }

        val accumulated = StringBuilder()
        try {
            withTimeout(60_000L) {
                chat.sendMessageStream(outgoingContent).collect { chunk ->
                    val chunkText = chunk.text.orEmpty()
                    if (chunkText.isNotEmpty()) {
                        accumulated.append(chunkText)
                        emit(accumulated.toString())
                    }
                }
            }
            if (accumulated.isBlank()) {
                throw IllegalStateException("NovaChat returned an empty response. Please try again.")
            }
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Streaming timed out after 60s", e)
            throw IllegalStateException("Response timed out after 60 seconds. Please try again.", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Gemini streaming failed", e)
            throw e
        }
    }

    suspend fun generateShortTitle(firstPrompt: String): String {
        val fallback = firstPrompt.trim()
            .replace("\n", " ")
            .take(42)
            .ifEmpty { "New Chat" }
        return try {
            withTimeout(15_000L) {
                val response = titleModel.generateContent(
                    "Summarize the following user request into a crisp 3 to 5 word title. " +
                        "Return ONLY the title text with no quotes or punctuation at the end:\n\n" +
                        firstPrompt.take(300)
                )
                response.text?.trim()
                    ?.removeSurrounding("\"")
                    ?.removeSurrounding("'")
                    ?.take(60)
                    ?.takeIf { it.isNotBlank() }
                    ?: fallback
            }
        } catch (e: TimeoutCancellationException) {
            Log.w(TAG, "Title generation timed out; using fallback")
            fallback
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Title generation failed; using fallback", e)
            fallback
        }
    }

    suspend fun decodeScaledBitmap(context: Context, uri: Uri, maxDimension: Int = 1024): Bitmap? =
        withContext(Dispatchers.IO) {
            try {
                val resolver = context.contentResolver
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                resolver.openInputStream(uri)?.use { stream ->
                    BitmapFactory.decodeStream(stream, null, bounds)
                }
                val origWidth = bounds.outWidth
                val origHeight = bounds.outHeight
                if (origWidth <= 0 || origHeight <= 0) return@withContext null

                var sampleSize = 1
                while (origWidth / sampleSize > maxDimension * 2 || origHeight / sampleSize > maxDimension * 2) {
                    sampleSize *= 2
                }

                val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
                val sampled = resolver.openInputStream(uri)?.use { stream ->
                    BitmapFactory.decodeStream(stream, null, decodeOpts)
                } ?: return@withContext null

                val maxEdge = maxOf(sampled.width, sampled.height)
                if (maxEdge <= maxDimension) {
                    sampled
                } else {
                    val scale = maxDimension.toFloat() / maxEdge.toFloat()
                    val targetW = (sampled.width * scale).toInt().coerceAtLeast(1)
                    val targetH = (sampled.height * scale).toInt().coerceAtLeast(1)
                    Bitmap.createScaledBitmap(sampled, targetW, targetH, true).also {
                        if (it != sampled) sampled.recycle()
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Failed to decode attached image URI", e)
                null
            }
        }
}
