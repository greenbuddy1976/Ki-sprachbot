package de.plauderki.schirm

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.plauderki.BuildConfig
import de.plauderki.Protokoll
import de.plauderki.gespraech.Gespraech
import de.plauderki.gespraech.Stand

@Composable
fun StimmenSeite(g: Gespraech, stand: Stand) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), Arrangement.spacedBy(16.dp)) {
        T("Stimme", groesse = 30.sp, fett = true, farbe = Gruen)
        listOf("Klara, weiblich", "Jonas, männlich").forEachIndexed { i, name ->
            Knopf(name, Modifier.fillMaxWidth(), voll = stand.sprecher == i) { g.setzeSprecher(i); g.probeHoeren() }
        }
        T("Tempo", groesse = 30.sp, fett = true, farbe = Gruen)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            listOf("Langsam" to 0.85f, "Normal" to 1f, "Schnell" to 1.2f).forEach { (name, v) ->
                Knopf(name, Modifier.weight(1f), voll = stand.tempo == v) { g.setzeTempo(v); g.probeHoeren() }
            }
        }
        stand.meldung?.let { T(it) }
    }
}

@Composable
fun EinstellungenSeite(g: Gespraech, stand: Stand) {
    val context = LocalContext.current
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), Arrangement.spacedBy(16.dp)) {
        T("Gespräch", groesse = 30.sp, fett = true, farbe = Gruen)
        Knopf(if (stand.weiterhoeren) "Freihändig: AN" else "Freihändig: AUS", Modifier.fillMaxWidth(), voll = stand.weiterhoeren) { g.setzeWeiter(!stand.weiterhoeren) }
        T(if (stand.weiterhoeren) "Nach jeder Antwort höre ich von selbst wieder zu." else "Du tippst vor jedem Satz auf das Mikrofon.")
        Knopf("Neues Gespräch beginnen", Modifier.fillMaxWidth(), voll = false, farbe = Gelb) { g.neuesGespraech() }
        T("Hilfe", groesse = 30.sp, fett = true, farbe = Gruen)
        if (stand.letzteZeiten.isNotEmpty()) T("Letzte Antwort: ${stand.letzteZeiten}")
        Knopf("Bericht teilen", Modifier.fillMaxWidth(), voll = false, farbe = Gelb) {
            context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, Protokoll.alles(context)), "Bericht teilen"))
        }
        T("Im Bericht stehen nur Zeiten und Fehler, nichts aus deinen Gesprächen.")
        T("Version ${BuildConfig.VERSION_NAME}. Spracherkennung: NVIDIA FastConformer (CC BY 4.0). Stimme: tiny-voca-de (Apache 2.0), eSpeak NG (GPL 3).", groesse = 16.sp)
    }
}
