package com.example.routekeeper.data.service

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale
import java.util.UUID

/**
 * Lightweight "Driver's Mate" spoken co-pilot using Android TextToSpeech with transient
 * navigation-guidance audio focus so voice prompts duck music cleanly over car Bluetooth/Auto.
 */
object DriverMateVoiceAssistant {

    private val lock = Any()
    private var tts: TextToSpeech? = null
    private var ready = false
    private var initializing = false
    private var pendingUtterance: String? = null
    private var focusRequest: AudioFocusRequest? = null
    private var audioManagerRef: AudioManager? = null

    fun speakIfEnabled(context: Context, enabled: Boolean, message: String) {
        if (!enabled || message.isBlank()) return
        val appCtx = context.applicationContext
        runCatching {
            synchronized(lock) {
                if (audioManagerRef == null) {
                    audioManagerRef = appCtx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                }
                if (tts == null && !initializing) {
                    initializing = true
                    pendingUtterance = message
                    var createdTts: TextToSpeech? = null
                    createdTts = TextToSpeech(appCtx) { status ->
                        synchronized(lock) {
                            initializing = false
                            if (status == TextToSpeech.SUCCESS) {
                                createdTts?.language = Locale.getDefault()
                                createdTts?.setAudioAttributes(
                                    AudioAttributes.Builder()
                                        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                                        .build()
                                )
                                createdTts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                                    override fun onStart(utteranceId: String?) = Unit
                                    override fun onDone(utteranceId: String?) {
                                        abandonAudioFocus()
                                    }

                                    @Deprecated("Deprecated in Java")
                                    override fun onError(utteranceId: String?) {
                                        abandonAudioFocus()
                                    }

                                    override fun onError(utteranceId: String?, errorCode: Int) {
                                        abandonAudioFocus()
                                    }
                                })
                                tts = createdTts
                                ready = true
                                val queued = pendingUtterance
                                pendingUtterance = null
                                if (!queued.isNullOrBlank()) {
                                    speakInternalLocked(queued)
                                }
                            } else {
                                ready = false
                                pendingUtterance = null
                            }
                        }
                    }
                } else if (ready && tts != null) {
                    speakInternalLocked(message)
                } else {
                    pendingUtterance = message
                }
            }
        }
    }

    private fun speakInternalLocked(message: String) {
        val engine = tts ?: return
        requestTransientNavigationFocus()
        val utteranceId = UUID.randomUUID().toString()
        val params = Bundle()
        engine.speak(message, TextToSpeech.QUEUE_FLUSH, params, utteranceId)
    }

    private fun requestTransientNavigationFocus() {
        val am = audioManagerRef ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val req = focusRequest ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    .setWillPauseWhenDucked(false)
                    .build()
                    .also { focusRequest = it }
                am.requestAudioFocus(req)
            } else {
                @Suppress("DEPRECATION")
                am.requestAudioFocus(
                    null,
                    AudioManager.STREAM_MUSIC,
                    AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
                )
            }
        }
    }

    private fun abandonAudioFocus() {
        val am = audioManagerRef ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                focusRequest?.let { am.abandonAudioFocusRequest(it) }
            }
        }
    }
}
