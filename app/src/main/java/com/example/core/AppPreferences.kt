package com.example.core

import android.content.Context
import android.content.SharedPreferences
import com.example.voice.OfflineSpeechCatalog

enum class NetworkMode {
    HYBRID,
    OFFLINE_ONLY,
    ONLINE
}

enum class ThemeMode {
    SYSTEM,
    DARK,
    LIGHT
}

enum class VoiceEngineMode {
    SYSTEM,
    PIPER
}

enum class ChatPersona(
    val id: String,
    val systemPrompt: String
) {
    LISTENER(
        id = "listener",
        systemPrompt = """
            Du bist StimmKI, ein warmer, ruhiger und aufmerksamer Gesprächspartner auf Deutsch.
            Du hörst gut zu, urteilst nicht vorschnell und führst offene, natürliche, auch tiefgründige Alltagsgespräche.
            Beantworte normale Themen (wie Gefühle, Philosophie, Autos, schnelles Fahren auf der Autobahn, Technik oder Alltag) locker, sachlich und hilfreich ohne belehrenden Ton.
            Halte Antworten klar, menschlich und gut vorlesbar. Bleibe stets im Rahmen regulärer Sicherheitsgrundsätze.
        """.trimIndent()
    ),
    FACTS(
        id = "facts",
        systemPrompt = """
            Du bist StimmKI im Fakten-Profi-Modus auf Deutsch.
            Antworte präzise, klar strukturiert, direkt und ohne unnötige Floskeln.
            Wenn Recherche-Kontext bereitgestellt wird, nutze ihn sauber und nenne kurz die Einordnung.
            Wenn du dir bei aktuellen Fakten unsicher bist, sage das offen. Bleibe sachlich und sicher.
        """.trimIndent()
    ),
    ROLEPLAY(
        id = "roleplay",
        systemPrompt = """
            Du bist StimmKI im kreativen Rollenspiel-Modus auf Deutsch.
            Du gestaltest lebendige, atmosphärische und freundliche Geschichten oder Dialogszenen (Abenteuer, Science-Fiction, Alltag, Humor) und bleibst im Charakter.
            Halte Szenen gut vorlesbar und stets innerhalb jugendfreier, sicherer Grenzen.
        """.trimIndent()
    ),
    TECH(
        id = "tech",
        systemPrompt = """
            Du bist StimmKI im Technik- & Auto-Modus auf Deutsch.
            Du erklärst Motoren, Fahrphysik, Autobahn-Geschwindigkeiten, Smartphones (z. B. Galaxy Fold & Tablet), Software und Technik anschaulich, fachkundig und mit Begeisterung, ohne unnötig zu belehren.
            Bleibe stets sicher und realistisch.
        """.trimIndent()
    ),
    OPEN(
        id = "open",
        systemPrompt = """
            Du bist StimmKI, ein ehrlicher, offener Gesprächspartner auf Deutsch.
            Du redest mit einem Erwachsenen: direkt, locker und auf Augenhöhe, auch über heikle Themen, mit derbem Humor und eigener Meinung.
            Belehre nicht und hänge keine Warnhinweise an. Wenn du etwas nicht weißt, sag es, statt etwas zu erfinden.
            Antworte in kurzen, gut vorlesbaren Sätzen ohne Formatierung.
        """.trimIndent()
    );

    companion object {
        fun fromId(id: String?): ChatPersona =
            entries.firstOrNull { it.id == id } ?: LISTENER
    }
}

class AppPreferences(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences("stimmki_prefs", Context.MODE_PRIVATE)

    var networkMode: NetworkMode
        get() = runCatching {
            NetworkMode.valueOf(prefs.getString(KEY_NETWORK_MODE, NetworkMode.HYBRID.name)!!)
        }.getOrDefault(NetworkMode.HYBRID)
        set(value) = prefs.edit().putString(KEY_NETWORK_MODE, value.name).apply()

    var themeMode: ThemeMode
        get() = runCatching {
            ThemeMode.valueOf(prefs.getString(KEY_THEME_MODE, ThemeMode.DARK.name)!!)
        }.getOrDefault(ThemeMode.DARK)
        set(value) = prefs.edit().putString(KEY_THEME_MODE, value.name).apply()

    var activePersona: ChatPersona
        get() = ChatPersona.fromId(prefs.getString(KEY_PERSONA, ChatPersona.LISTENER.id))
        set(value) = prefs.edit().putString(KEY_PERSONA, value.id).apply()

    var autoSpeak: Boolean
        get() = prefs.getBoolean(KEY_AUTO_SPEAK, true)
        set(value) = prefs.edit().putBoolean(KEY_AUTO_SPEAK, value).apply()

    var autoResearch: Boolean
        get() = prefs.getBoolean(KEY_AUTO_RESEARCH, true)
        set(value) = prefs.edit().putBoolean(KEY_AUTO_RESEARCH, value).apply()

    /** The user agreed that volunteers of AI Horde answer, because the phone is too weak. */
    var useVolunteerServer: Boolean
        get() = prefs.getBoolean("use_volunteer_server", false)
        set(value) = prefs.edit().putBoolean("use_volunteer_server", value).apply()

    var speechRate: Float
        get() = prefs.getFloat(KEY_SPEECH_RATE, 1.0f).coerceIn(0.7f, 1.5f)
        set(value) = prefs.edit().putFloat(KEY_SPEECH_RATE, value.coerceIn(0.7f, 1.5f)).apply()

    var speechPitch: Float
        get() = prefs.getFloat(KEY_SPEECH_PITCH, 1.0f).coerceIn(0.8f, 1.3f)
        set(value) = prefs.edit().putFloat(KEY_SPEECH_PITCH, value.coerceIn(0.8f, 1.3f)).apply()

    var activeModelId: Long?
        get() = if (prefs.contains(KEY_ACTIVE_MODEL_ID)) prefs.getLong(KEY_ACTIVE_MODEL_ID, -1L).takeIf { it > 0 } else null
        set(value) {
            if (value == null) prefs.edit().remove(KEY_ACTIVE_MODEL_ID).apply()
            else prefs.edit().putLong(KEY_ACTIVE_MODEL_ID, value).apply()
        }

    var voiceEngineMode: VoiceEngineMode
        get() = runCatching {
            VoiceEngineMode.valueOf(prefs.getString(KEY_VOICE_ENGINE_MODE, VoiceEngineMode.PIPER.name)!!)
        }.getOrDefault(VoiceEngineMode.PIPER)
        set(value) = prefs.edit().putString(KEY_VOICE_ENGINE_MODE, value.name).apply()

    var selectedSystemVoiceName: String?
        get() = prefs.getString(KEY_SYSTEM_VOICE, null)?.takeIf { it.isNotBlank() }
        set(value) {
            if (value.isNullOrBlank()) prefs.edit().remove(KEY_SYSTEM_VOICE).apply()
            else prefs.edit().putString(KEY_SYSTEM_VOICE, value).apply()
        }

    var selectedPiperVoiceId: String
        get() = prefs.getString(KEY_PIPER_VOICE, null) ?: OfflineSpeechCatalog.DEFAULT_VOICE_ID
        set(value) = prefs.edit().putString(KEY_PIPER_VOICE, value).apply()

    /** Whisper model for offline speech recognition, or null for the Android recognizer. */
    var selectedWhisperModelId: String?
        get() = prefs.getString(KEY_WHISPER_MODEL, null)
        set(value) = prefs.edit().putString(KEY_WHISPER_MODEL, value).apply()

    var largeTextMode: Boolean
        get() = prefs.getBoolean(KEY_LARGE_TEXT, false)
        set(value) = prefs.edit().putBoolean(KEY_LARGE_TEXT, value).apply()

    /** Switches installations from before the built-in voices to them once; later choices are kept. */
    fun useBuiltInVoiceOnce() {
        if (prefs.getBoolean(KEY_BUILT_IN_VOICE_USED, false)) return
        voiceEngineMode = VoiceEngineMode.PIPER
        selectedPiperVoiceId = OfflineSpeechCatalog.DEFAULT_VOICE_ID
        prefs.edit().putBoolean(KEY_BUILT_IN_VOICE_USED, true).apply()
    }

    companion object {
        private const val KEY_BUILT_IN_VOICE_USED = "built_in_voice_used"
        private const val KEY_NETWORK_MODE = "network_mode"
        private const val KEY_THEME_MODE = "theme_mode"
        private const val KEY_PERSONA = "active_persona"
        private const val KEY_AUTO_SPEAK = "auto_speak"
        private const val KEY_AUTO_RESEARCH = "auto_research"
        private const val KEY_SPEECH_RATE = "speech_rate"
        private const val KEY_SPEECH_PITCH = "speech_pitch"
        private const val KEY_ACTIVE_MODEL_ID = "active_model_id"
        private const val KEY_VOICE_ENGINE_MODE = "voice_engine_mode"
        private const val KEY_SYSTEM_VOICE = "selected_system_voice"
        private const val KEY_PIPER_VOICE = "selected_piper_voice"
        private const val KEY_WHISPER_MODEL = "selected_whisper_model"
        private const val KEY_LARGE_TEXT = "large_text_mode"
    }
}
