package de.plauderki.schirm

import android.app.ActivityManager
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.plauderki.gespraech.Gespraech
import de.plauderki.gespraech.Stand
import de.plauderki.laden.Empfehlungen
import de.plauderki.laden.LadeStand
import de.plauderki.laden.Modell
import de.plauderki.laden.Modelle
import de.plauderki.laden.Treffer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private fun arbeitsspeicher(context: Context): Long =
    ActivityManager.MemoryInfo().also { context.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }.totalMem

/** Above about half of the memory Android starts ending apps. */
private fun zuGross(context: Context, bytes: Long) = bytes > arbeitsspeicher(context) * 0.5

@Composable
fun ModellKarte(m: Modell, laden: LadeStand?, lade: (Modell) -> Unit) {
    val context = LocalContext.current
    Karte {
        T(m.name, groesse = 24.sp, fett = true, farbe = Gruen)
        if (m.text.isNotEmpty()) T(m.text)
        if (zuGross(context, m.groesse)) T("Wahrscheinlich zu groß für dieses Gerät.", farbe = Rot)
        Knopf("Laden (${gb(m.groesse)})", Modifier.fillMaxWidth(), an = laden?.laeuft != true) { lade(m) }
    }
}

@Composable
fun ModelleSeite(g: Gespraech, stand: Stand, laden: LadeStand?, lade: (Modell) -> Unit) {
    val scope = rememberCoroutineScope()
    var suche by rememberSaveable { mutableStateOf("") }
    var treffer by remember { mutableStateOf<List<Treffer>?>(null) }
    var dateien by remember { mutableStateOf<Pair<String, List<Modell>>?>(null) }
    var hinweis by remember { mutableStateOf<String?>(null) }
    var weg by remember { mutableStateOf<File?>(null) }

    fun hole(block: suspend () -> Unit) {
        hinweis = "Ich suche …"
        scope.launch { hinweis = runCatching { block() }.exceptionOrNull()?.let { e -> if (e is java.net.UnknownHostException) "Kein Internet." else e.message ?: "Das ging nicht." } }
    }
    val los = {
        if (suche.isNotBlank()) hole {
            dateien = null
            treffer = withContext(Dispatchers.IO) { Modelle.suche(suche) }
            if (treffer!!.isEmpty()) error("Nichts gefunden.")
        }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), Arrangement.spacedBy(16.dp)) {
        laden?.let { LadeKarte(it) }
        if (stand.modelle.isNotEmpty()) T("Auf deinem Gerät", groesse = 28.sp, fett = true, farbe = Gruen)
        stand.modelle.forEach { d ->
            Karte(if (d.name == stand.modell) Gruen else Gelb) {
                T(Modelle.anzeigeName(d) + "  " + gb(d.length()), groesse = 23.sp, fett = true)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (d.name == stand.modell) Knopf("Aktiv", an = false) {} else Knopf("Benutzen") { g.waehleModell(d.name) }
                    Knopf("Löschen", voll = false, farbe = Rot) { weg = d }
                }
            }
        }
        val neue = Empfehlungen.liste.filter { m -> stand.modelle.none { it.name == m.schluessel } }
        if (neue.isNotEmpty()) T("Empfohlen, auf Deutsch getestet", groesse = 28.sp, fett = true, farbe = Gruen)
        neue.forEach { ModellKarte(it, laden, lade) }

        T("Selbst suchen", groesse = 28.sp, fett = true, farbe = Gruen)
        T("Alle GGUF-Modelle von Hugging Face. Du kannst auch einen Link einfügen.")
        OutlinedTextField(
            suche, { suche = it }, Modifier.fillMaxWidth(), singleLine = true, textStyle = TextStyle(fontSize = 22.sp), colors = feldFarben(),
            placeholder = { T("Name oder Link", farbe = Color.LightGray) },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { los() })
        )
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Knopf("Suchen", tippe = los)
            Knopf("Unzensierte", voll = false, farbe = Gelb) { suche = "uncensored"; los() }
        }
        hinweis?.let { T(it) }
        dateien?.let { (repo, liste) ->
            T(repo, fett = true)
            Knopf("Zurück zur Liste", voll = false, farbe = Gelb) { dateien = null }
            if (liste.isEmpty()) T("Hier gibt es keine passende Datei.")
            liste.forEach { ModellKarte(it, laden, lade) }
        } ?: treffer?.forEach { t ->
            Karte(Gelb) {
                T(t.repo.substringAfter('/'), fett = true)
                T("von ${t.repo.substringBefore('/')}" + if (t.downloads > 0) ", ${t.downloads} mal geladen" else "", groesse = 18.sp)
                Knopf("Ansehen", voll = false) {
                    hole { dateien = t.repo to withContext(Dispatchers.IO) { Modelle.dateien(t.repo) } }
                }
            }
        }
    }
    weg?.let { d ->
        AlertDialog(
            onDismissRequest = { weg = null }, containerColor = Grau,
            title = { T("Modell löschen?", groesse = 26.sp, fett = true) }, text = { T(Modelle.anzeigeName(d)) },
            confirmButton = { Knopf("Löschen", farbe = Rot) { g.loescheModell(d); weg = null } },
            dismissButton = { Knopf("Behalten", voll = false, farbe = Gelb) { weg = null } }
        )
    }
}
