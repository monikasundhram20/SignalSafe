package com.techtitans.signalsafe.voice

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import java.util.Locale

sealed class VoiceCommand {
    data class SendSos(val note: String) : VoiceCommand()
    data class SendMessage(val text: String) : VoiceCommand()
    data object ReadLastMessage : VoiceCommand()
    data object ScanDevices : VoiceCommand()
    data object StopAction : VoiceCommand()
    data class Dictation(val text: String) : VoiceCommand()
}

class VoiceAssistantManager(
    private val context: Context,
    private val onCommand: (VoiceCommand) -> Unit,
    private val onStatus: (String) -> Unit
) {
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var speechRecognizer: SpeechRecognizer? = null

    init {
        try {
            tts = TextToSpeech(context.applicationContext) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    try {
                        tts?.language = Locale.getDefault()
                        ttsReady = true
                    } catch (_: Exception) {}
                }
            }
        } catch (_: Exception) {
            ttsReady = false
        }
    }

    fun speak(text: String) {
        if (ttsReady) {
            tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "ss_${System.currentTimeMillis()}")
        }
    }

    fun stopSpeaking() {
        tts?.stop()
    }

    fun startListening() {
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            onStatus("Voice recognition unavailable on this device")
            return
        }
        speechRecognizer?.destroy()
        speechRecognizer = SpeechRecognizer.createSpeechRecognizer(context).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    onStatus("Listening...")
                }

                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {
                    onStatus("Processing voice...")
                }

                override fun onError(error: Int) {
                    onStatus("Voice error ($error). Tap mic to retry.")
                }

                override fun onResults(results: Bundle?) {
                    val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val spoken = matches?.firstOrNull()?.trim().orEmpty()
                    if (spoken.isNotEmpty()) {
                        onStatus("Heard: \"$spoken\"")
                        onCommand(parseCommand(spoken))
                    } else {
                        onStatus("Didn't catch that.")
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) {}
                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
        }

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }
        speechRecognizer?.startListening(intent)
    }

    fun parseCommand(raw: String): VoiceCommand {
        val lower = raw.lowercase(Locale.getDefault()).trim()
        return when {
            lower.contains("sos") || lower.contains("emergency") || lower == "help" -> {
                VoiceCommand.SendSos(raw)
            }
            lower.startsWith("send message ") -> {
                VoiceCommand.SendMessage(raw.substring("send message ".length).trim())
            }
            lower.startsWith("send ") -> {
                VoiceCommand.SendMessage(raw.substring("send ".length).trim())
            }
            lower.startsWith("message ") -> {
                VoiceCommand.SendMessage(raw.substring("message ".length).trim())
            }
            lower.contains("read") && lower.contains("message") -> {
                VoiceCommand.ReadLastMessage
            }
            lower.contains("scan") || lower.contains("nearby") -> {
                VoiceCommand.ScanDevices
            }
            lower == "stop" || lower == "cancel" -> {
                VoiceCommand.StopAction
            }
            else -> VoiceCommand.Dictation(raw)
        }
    }

    fun destroy() {
        speechRecognizer?.destroy()
        speechRecognizer = null
        tts?.stop()
        tts?.shutdown()
        tts = null
    }
}
