package fr.ynosnava.nova.nav

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

/** La voix du téléphone. Éteinte par défaut ; elle baisse la musique le temps d'une phrase. */
class Voice(context: Context) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK).setAudioAttributes(attributes).build()
    private var ready = false
    private var pending: String? = null
    private lateinit var tts: TextToSpeech

    init {
        tts = TextToSpeech(context.applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                tts.language = Locale.FRANCE
                tts.setAudioAttributes(attributes)
                tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(id: String?) = Unit
                    override fun onDone(id: String?) { audio.abandonAudioFocusRequest(focus) }
                    @Deprecated("Requis par la classe mère")
                    override fun onError(id: String?) { audio.abandonAudioFocusRequest(focus) }
                })
                ready = true
                pending?.let(::say)
                pending = null
            }
        }
    }

    fun say(text: String) {
        if (!ready) { pending = text; return }
        audio.requestAudioFocus(focus)
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "nova")
    }

    fun close() { runCatching { tts.stop(); tts.shutdown() }; audio.abandonAudioFocusRequest(focus) }
}
