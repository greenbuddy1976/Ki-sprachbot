package com.example.voice

/** A file that is downloaded as is. The URL is pinned to a commit, so [sha256] stays valid. */
data class ModelFile(
    val name: String,
    val url: String,
    val sizeBytes: Long,
    val sha256: String
)

/** A German voice in the Piper format: part of the app, or shipped by sherpa-onnx as one .tar.bz2. */
data class PiperVoice(
    val id: String,
    val displayName: String,
    val description: String,
    val downloadBytes: Long,
    val installedBytes: Long,
    /** Folder below assets/voices when the voice is part of the app. */
    val assetFolder: String? = null,
    /** Voices that share one model differ in this number. */
    val speakerId: Int = 0
) {
    val isBuiltIn: Boolean get() = assetFolder != null

    /** Name of the archive and of the only top-level folder inside it. */
    val folderName: String get() = assetFolder ?: "vits-piper-de_DE-$id"
    val onnxFileName: String get() = if (isBuiltIn) "model.onnx" else "de_DE-$id.onnx"
    val url: String get() = "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/$folderName.tar.bz2"
}

data class WhisperModel(
    val id: String,
    val displayName: String,
    val description: String,
    val encoder: ModelFile,
    val decoder: ModelFile,
    val tokens: ModelFile,
    val vad: ModelFile,
    /** Devices with less memory than this risk being killed while the model is loaded. */
    val recommendedRamGb: Int
) {
    val files: List<ModelFile> get() = listOf(encoder, decoder, tokens, vad)
    val downloadBytes: Long get() = files.sumOf { it.sizeBytes }
}

object OfflineSpeechCatalog {
    const val DEFAULT_VOICE_ID = "klara"

    // tiny-voca-de 0.2.0: designed voices that belong to no real person. A new version needs a new
    // folder name, because the files are copied out of the app only once.
    private const val BUILT_IN_FOLDER = "klara-jonas-1"

    val builtInVoices: List<PiperVoice> = listOf(
        PiperVoice(DEFAULT_VOICE_ID, "Klara", "Weiblich · Natürlich und schnell", 0, 21_000_000L, BUILT_IN_FOLDER, 0),
        PiperVoice("jonas", "Jonas", "Männlich · Natürlich und schnell", 0, 21_000_000L, BUILT_IN_FOLDER, 1)
    )

    /** The files of a built-in voice, relative to its folder. */
    val builtInFiles: List<String> = listOf("model.onnx", "tokens.txt") +
        listOf("phondata", "phonindex", "phontab", "intonations", "de_dict", "lang/gmw/de").map { "espeak-ng-data/$it" }

    val piperVoices: List<PiperVoice> = listOf(
        PiperVoice(
            id = "kerstin-low",
            displayName = "Kerstin",
            description = "Weiblich · Einfache Qualität",
            downloadBytes = 67_107_768L,
            installedBytes = 83_000_000L
        ),
        PiperVoice(
            id = "ramona-low",
            displayName = "Ramona",
            description = "Weiblich · Andere Klangfarbe",
            downloadBytes = 67_084_795L,
            installedBytes = 83_000_000L
        ),
        PiperVoice(
            id = "eva_k-x_low",
            displayName = "Eva",
            description = "Weiblich · Kleinste Datei, einfachere Qualität",
            downloadBytes = 26_521_242L,
            installedBytes = 41_000_000L
        )
    )

    private const val SMALL_BASE =
        "https://huggingface.co/csukuangfj/sherpa-onnx-whisper-small/resolve/8f3c18b358db4d1f2fc1eae49d75cd20989e4309"

    // INT8 ONNX export of primeline/whisper-large-v3-turbo-german.
    private const val TURBO_BASE =
        "https://huggingface.co/MolyProduction/whisper-large-v3-turbo-german-sherpa-onnx/resolve/bb2ccd30b11bf0a90cc676920d04da6552a84eb8"

    private val sileroVad = ModelFile(
        name = "silero_vad.onnx",
        url = "https://huggingface.co/csukuangfj/vad/resolve/fba88cd2e921609e7675c3aaf51e0b9b295da4bc/silero_vad.onnx",
        sizeBytes = 1_807_522L,
        sha256 = "a35ebf52fd3ce5f1469b2a36158dba761bc47b973ea3382b3186ca15b1f5af28"
    )

    // tiantiaf/voxlect-german-dialect-whisper-small is deliberately absent: it only labels the
    // dialect of a recording ("Austria", "Swiss", …) and cannot produce text.
    val whisperModels: List<WhisperModel> = listOf(
        WhisperModel(
            id = "large-v3-turbo-german",
            displayName = "Genau (Deutsch)",
            description = "Versteht undeutliche Sprache am besten. Großer Download, antwortet langsamer.",
            encoder = ModelFile(
                "large-v3-turbo-encoder.int8.onnx",
                "$TURBO_BASE/large-v3-turbo-encoder.int8.onnx",
                674_622_356L,
                "ac60675336c7804bf1d7441a6d09be954f6db32020647c806b4756cad7c27ba8"
            ),
            decoder = ModelFile(
                "large-v3-turbo-decoder.int8.onnx",
                "$TURBO_BASE/large-v3-turbo-decoder.int8.onnx",
                361_070_805L,
                "5445f91bcb8dcd344c54a237557d561d959c2fd9e0f04d032d993058b9e9f4ce"
            ),
            tokens = ModelFile(
                "large-v3-turbo-tokens.txt",
                "$TURBO_BASE/large-v3-turbo-tokens.txt",
                866_987L,
                "febeed8e568f92d9ca984580bc2e6b605b867dc5ba4486f9646de381b44a8226"
            ),
            vad = sileroVad,
            recommendedRamGb = 8
        ),
        WhisperModel(
            id = "small",
            displayName = "Kompakt",
            description = "Kleiner und schneller, macht aber mehr Fehler.",
            encoder = ModelFile(
                "small-encoder.int8.onnx",
                "$SMALL_BASE/small-encoder.int8.onnx",
                112_442_483L,
                "4cbe7b22fa9026b843b60a68640c747de05bafb1a11b57edc0e66c232d9f33a9"
            ),
            decoder = ModelFile(
                "small-decoder.int8.onnx",
                "$SMALL_BASE/small-decoder.int8.onnx",
                262_226_114L,
                "acad50b5c782696e91b55914cc5ab4f756f1532f76e22aa6fc615f39fb69a8ee"
            ),
            tokens = ModelFile(
                "small-tokens.txt",
                "$SMALL_BASE/small-tokens.txt",
                816_730L,
                "b34b360dbb493e781e479794586d661700670d65564001f23024971d1f2fa126"
            ),
            vad = sileroVad,
            recommendedRamGb = 4
        )
    )

    /** Offered when the recognizer of the phone does not work. */
    val fallbackWhisper: WhisperModel get() = whisperModels.first { it.id == "small" }

    fun voice(id: String?): PiperVoice? = (builtInVoices + piperVoices).firstOrNull { it.id == id }

    fun whisper(id: String?): WhisperModel? = whisperModels.firstOrNull { it.id == id }
}
