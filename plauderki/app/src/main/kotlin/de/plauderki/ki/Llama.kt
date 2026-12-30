package de.plauderki.ki

/** The native side is motor.cpp. Texts cross as UTF-8 bytes. */
object Llama {
    fun interface Stueck { fun stueck(text: ByteArray) }

    init { System.loadLibrary("plaudermotor") }

    external fun start(ordner: ByteArray)
    external fun laden(pfad: ByteArray, groesse: Int, faeden: Int): ByteArray
    external fun vorlesen(rollen: Array<ByteArray>, texte: Array<ByteArray>): ByteArray
    external fun antworte(rollen: Array<ByteArray>, texte: Array<ByteArray>, hoechstens: Int, hitze: Float, ruf: Stueck): ByteArray
    external fun abbrechen()
    external fun sichern(pfad: ByteArray): Boolean
    external fun wiederholen(pfad: ByteArray): Int
    external fun info(): ByteArray
}
