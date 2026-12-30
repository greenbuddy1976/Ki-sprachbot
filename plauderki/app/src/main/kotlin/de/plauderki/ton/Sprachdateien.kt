package de.plauderki.ton

import android.content.Context
import de.plauderki.laden.Datei
import java.io.File

/** The German speech recognition: NVIDIA FastConformer, CC-BY-4.0, 137 MB. */
object Sprachdateien {
    private const val URL =
        "https://huggingface.co/csukuangfj/sherpa-onnx-nemo-transducer-stt_de_fastconformer_hybrid_large_pc-int8/resolve/df32693bc4328136c455af24035a5ee1ec708df0/"

    fun ordner(context: Context) = File(context.filesDir, "sprache")

    fun dateien(context: Context) = listOf(
        Datei(URL + "encoder.int8.onnx", File(ordner(context), "encoder.onnx"), 131_114_014, "10fbb959c36c461afb02ea87c109119eb001f30e91a130663bd6d5bbcba74ba9"),
        Datei(URL + "decoder.int8.onnx", File(ordner(context), "decoder.onnx"), 3_955_863, "4633a4b0a3f21f7ace4df02e772f5b5e63d45f84a71ee1e2660998fc4beb46ad"),
        Datei(URL + "joiner.int8.onnx", File(ordner(context), "joiner.onnx"), 1_408_183, "80f493f2885f6ccbd9cf9c20f4b6c616c2eb6dae48df6a5d4a0653354f7fe66b"),
        Datei(URL + "tokens.txt", File(ordner(context), "tokens.txt"), 10_686, "abb1136142604d6d1766ad5060bd4f4b1048d7a096cd094b2d40eec3e666be9f")
    )

    fun fertig(context: Context) = dateien(context).all { it.fertig }

    /** Copies the built-in voice out of the app; eSpeak can only read real files. */
    fun stimme(context: Context): File {
        val ziel = File(context.filesDir, "klara")
        val marke = File(ziel, "fertig")
        if (marke.exists()) return ziel
        ziel.deleteRecursively()
        fun kopiere(pfad: String) {
            val kinder = context.assets.list(pfad).orEmpty()
            if (kinder.isEmpty()) {
                val f = File(context.filesDir, pfad)
                f.parentFile?.mkdirs()
                context.assets.open(pfad).use { ein -> f.outputStream().use { ein.copyTo(it) } }
            } else kinder.forEach { kopiere("$pfad/$it") }
        }
        kopiere("klara")
        marke.createNewFile()
        return ziel
    }
}
