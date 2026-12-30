package de.plauderki.laden

/** Models that held up in a German role play; see messung/ for the test. */
object Empfehlungen {
    val liste = listOf(
        Modell(
            "FadedRedStar/gemma-4-E2B-it-qat-q4_0-heretic-GGUF", "gemma-4-E2B-it-qat-q4_0-heretic-Q4_0_PURE.gguf", 2640152960,
            "b3141135aed91ec9d0207ccae227a68d0efe0be66a7e4533856445678971f49f", "Gemma 4 klein",
            "Unzensiert. Antwortet am schnellsten. Vergisst manchmal etwas. Gut für den Anfang.", "8d1a2b358ce4fbe45ad4d5ec0acbe33c99e9b304"
        ),
        Modell(
            "SC117/gemma-4-E4B-it-heretic-QAT-GGUF", "gemma-4-E4B-it-heretic-QAT-UD-Q4_K_XL.gguf", 4255261568,
            "063b60c663f52221172f1b7c1a3d929c423134bef16b3f61fae3c64bc7ff0c30", "Gemma 4 groß",
            "Unzensiert. Klüger, bleibt gut in der Rolle und merkt sich mehr. Antwortet langsamer.", "a1c4106d3e4ebc487a3744d93142bc9d4f9be840"
        ),
        Modell(
            "bartowski/huihui-ai_Huihui-gemma-3n-E4B-it-abliterated-GGUF", "huihui-ai_Huihui-gemma-3n-E4B-it-abliterated-Q4_0.gguf", 4093794304,
            "2ae26ec4f6deadee4c2648ea8fda85adacefccf4ec5d305a9feb7197068536b8", "Gemma 3n",
            "Unzensiert. Locker und direkt, gutes Gedächtnis. Antwortet langsamer.", "19d84eb522d97e9e16eecaf49662f9f84404eefa"
        ),
        Modell(
            "llmfan46/gemma-4-E4B-it-ultra-uncensored-heretic-GGUF", "gemma-4-E4B-it-ultra-uncensored-heretic-Q4_K_M.gguf", 5335289696,
            "f9dbbe3bdf396f65aec4e801516a1b868a510d96225417a8aa06763e3c5b97dc", "Gemma 4 extra",
            "Unzensiert. Flirtet gern und bleibt fest in der Rolle. Braucht am meisten Speicher.", "93619707525a1c3d95ca011b4058ac0907043be5"
        )
    )
}
