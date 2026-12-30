package de.plauderki.schirm

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import de.plauderki.R
import de.plauderki.gespraech.Gespraech
import de.plauderki.gespraech.Phase
import de.plauderki.gespraech.Rollen
import de.plauderki.gespraech.Stand
import de.plauderki.laden.Empfehlungen
import de.plauderki.laden.LadeStand
import de.plauderki.laden.Lader
import de.plauderki.laden.Modell
import kotlinx.coroutines.delay

/** Runs an action once the microphone is allowed. */
@Composable
fun mitMikrofon(g: Gespraech): (() -> Unit) -> Unit {
    val context = LocalContext.current
    var danach by remember { mutableStateOf<(() -> Unit)?>(null) }
    var verboten by remember { mutableStateOf(false) }
    val frage = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ja ->
        if (ja) danach?.invoke() else verboten = true
        danach = null
    }
    if (verboten) AlertDialog(
        onDismissRequest = { verboten = false }, containerColor = Grau,
        title = { T("Mikrofon ist nicht erlaubt", groesse = 26.sp, fett = true) },
        text = { T("Damit ich dich hören kann: Tippe auf Öffnen, dann auf Berechtigungen, Mikrofon und Zulassen.") },
        confirmButton = {
            Knopf("Öffnen") {
                verboten = false
                context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
            }
        }
    )
    return { tue ->
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) tue()
        else { danach = tue; frage.launch(Manifest.permission.RECORD_AUDIO) }
    }
}

@Composable
fun ChatSeite(g: Gespraech, stand: Stand, laden: LadeStand?, lade: (Modell) -> Unit) {
    if (stand.phase == Phase.BRAUCHT_MODELL) return ErsterStart(laden, lade)
    val mikrofon = mitMikrofon(g)
    val druecke = { if (stand.phase in listOf(Phase.BEREIT, Phase.STEHT)) mikrofon(g::knopf) else g.knopf() }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        if (maxWidth > maxHeight && maxWidth > 700.dp) {
            Row(Modifier.fillMaxSize().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Column(Modifier.weight(1.6f)) { RollenLeiste(g, stand); Verlauf(stand, Modifier.weight(1f)); Schreibfeld(g) }
                Column(Modifier.weight(1f).fillMaxHeight(), Arrangement.Center, Alignment.CenterHorizontally) { Bedienung(stand, 220.dp, druecke) }
            }
        } else {
            val gross = if (maxHeight > 800.dp) 170.dp else 120.dp
            Column(Modifier.fillMaxSize().padding(horizontal = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                RollenLeiste(g, stand)
                Verlauf(stand, Modifier.weight(1f))
                Bedienung(stand, gross, druecke)
                Schreibfeld(g)
            }
        }
    }
}

@Composable
private fun RollenLeiste(g: Gespraech, stand: Stand) {
    var bearbeite by rememberSaveable { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        (listOf(Rollen.EIGENE) + Rollen.liste.map { it.name }).forEach { name ->
            Knopf(name, voll = stand.rolle == name, farbe = if (name == Rollen.EIGENE) Gelb else Gruen) {
                if (name == Rollen.EIGENE) bearbeite = true else g.waehleRolle(name)
            }
        }
    }
    if (bearbeite) EigeneRolle(g, stand) { bearbeite = false }
}

@Composable
private fun EigeneRolle(g: Gespraech, stand: Stand, zu: () -> Unit) {
    var text by rememberSaveable { mutableStateOf(stand.eigeneRolle) }
    val mikrofon = mitMikrofon(g)
    val hoert = stand.phase == Phase.HOERT || stand.phase == Phase.VERSTEHT
    AlertDialog(
        onDismissRequest = zu, containerColor = Grau,
        title = { T("Wer soll sie sein?", groesse = 26.sp, fett = true) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    text, { text = it }, Modifier.fillMaxWidth(), textStyle = TextStyle(fontSize = 22.sp), colors = feldFarben(), minLines = 3,
                    placeholder = { T("z. B. meine strenge Chefin Frau Berger", farbe = Color.LightGray) }
                )
                Knopf(if (hoert) "Ich höre … tippe, wenn fertig" else "Einsprechen", Modifier.fillMaxWidth(), farbe = Gelb) {
                    if (hoert) g.knopf() else mikrofon { g.diktiere { text = it } }
                }
            }
        },
        confirmButton = { Knopf("Fertig", an = text.isNotBlank() && !hoert) { g.waehleRolle(Rollen.EIGENE, text); zu() } },
        dismissButton = { Knopf("Zurück", voll = false, farbe = Gelb) { if (hoert) g.stopp(); zu() } }
    )
}

@Composable
private fun Verlauf(stand: Stand, modifier: Modifier) {
    val liste = rememberLazyListState()
    val anzahl = stand.zeilen.size + if (stand.antwort.isNotEmpty()) 1 else 0
    LaunchedEffect(anzahl, stand.antwort) { if (anzahl > 0) liste.scrollToItem(anzahl - 1, Int.MAX_VALUE) }
    if (anzahl == 0) {
        Box(modifier.fillMaxWidth(), Alignment.Center) {
            T(if (stand.phase == Phase.STARTET) "" else "Tippe auf das Mikrofon und rede einfach los.", groesse = 26.sp, mitte = true)
        }
        return
    }
    LazyColumn(modifier.fillMaxWidth(), liste, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        items(stand.zeilen) { Blase(it.ich, it.text) }
        if (stand.antwort.isNotEmpty()) item { Blase(false, stand.antwort) }
    }
}

@Composable
private fun Blase(ich: Boolean, text: String) = Column(Modifier.fillMaxWidth()) {
    T(if (ich) "Du" else "KI", farbe = if (ich) Gelb else Gruen, groesse = 17.sp, fett = true)
    T(text, farbe = if (ich) Gelb else Gruen, groesse = 25.sp)
}

@Composable
private fun Bedienung(stand: Stand, gross: Dp, druecke: () -> Unit) {
    var jetzt by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(stand.phase, stand.seit) { while (true) { jetzt = SystemClock.elapsedRealtime(); delay(500) } }
    val sek = ((jetzt - stand.seit) / 1000).coerceAtLeast(0)
    val dauer = if (sek >= 3) " $sek s" else ""
    val (text, farbe) = when (stand.phase) {
        Phase.STARTET -> "KI startet …$dauer" to Color.Gray
        Phase.BEREIT -> "Tippen und sprechen" to Gruen
        Phase.HOERT -> "Ich höre dir zu" to Gelb
        Phase.VERSTEHT -> "Ich verstehe …$dauer" to Rot
        Phase.DENKT -> "Ich denke nach …$dauer" to Rot
        Phase.SPRICHT -> "Tippen zum Stoppen" to Rot
        Phase.STEHT -> "Noch einmal" to Gruen
        Phase.BRAUCHT_MODELL -> "" to Color.Gray
    }
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        stand.meldung?.let { T(it, farbe = if (stand.phase == Phase.STEHT) Rot else Gelb, mitte = true) }
        Box(contentAlignment = Alignment.Center, modifier = Modifier.size(gross + 30.dp)) {
            // The ring grows with the voice, so one can see that the microphone works.
            Box(Modifier.size(gross + 30.dp * minOf(1f, stand.pegel * 5)).border(6.dp, farbe, CircleShape))
            Box(Modifier.size(gross - 10.dp).clip(CircleShape).background(farbe).clickable(onClickLabel = text, onClick = druecke), Alignment.Center) {
                val stoppt = stand.phase in listOf(Phase.VERSTEHT, Phase.DENKT, Phase.SPRICHT)
                Icon(painterResource(if (stoppt) R.drawable.stopp else R.drawable.mikro), if (stoppt) "Stopp" else "Mikrofon", Modifier.size(gross * 0.55f), Schwarz)
            }
        }
        T(text, farbe = if (farbe == Color.Gray) Gelb else farbe, groesse = 26.sp, fett = true, mitte = true)
    }
}

@Composable
private fun Schreibfeld(g: Gespraech) {
    var text by rememberSaveable { mutableStateOf("") }
    val senden = { g.schreibe(text); text = "" }
    Row(Modifier.fillMaxWidth().imePadding().padding(vertical = 8.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        OutlinedTextField(
            text, { text = it }, Modifier.weight(1f), textStyle = TextStyle(fontSize = 22.sp), colors = feldFarben(), shape = RoundedCornerShape(16.dp),
            placeholder = { T("Oder schreiben …", farbe = Color.LightGray, groesse = 20.sp) }, maxLines = 3,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send), keyboardActions = KeyboardActions(onSend = { senden() })
        )
        if (text.isNotBlank()) Knopf("Senden", tippe = senden)
    }
}

@Composable
private fun ErsterStart(laden: LadeStand?, lade: (Modell) -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), Arrangement.spacedBy(18.dp)) {
        T("Willkommen", groesse = 34.sp, fett = true, farbe = Gruen)
        if (laden == null) {
            T("Such dir eine KI aus. Sie wird einmal geladen und läuft dann ohne Internet auf deinem Gerät.", groesse = 24.sp)
            Empfehlungen.liste.forEach { ModellKarte(it, null, lade) }
            T("Mehr Auswahl findest du unten bei Modelle.")
        } else LadeKarte(laden)
    }
}

@Composable
fun LadeKarte(l: LadeStand) = Karte(if (l.fehler != null) Rot else Gruen) {
    T(if (l.fehler != null) "Laden angehalten" else "${l.name} wird geladen", groesse = 24.sp, fett = true, farbe = Gruen)
    val anteil = if (l.gesamt > 0) (l.geladen.toFloat() / l.gesamt).coerceIn(0f, 1f) else 0f
    LinearProgressIndicator({ anteil }, Modifier.fillMaxWidth().size(20.dp), color = Gruen, trackColor = Color.DarkGray, drawStopIndicator = {})
    T("${(anteil * 100).toInt()} %   ${gb(l.geladen)} von ${gb(l.gesamt)}", groesse = 24.sp, fett = true)
    l.fehler?.let { T(it, farbe = Rot) }
    l.meldung?.let { T(it) }
    if (l.proSekunde > 0) {
        val min = (l.gesamt - l.geladen) / l.proSekunde / 60
        T(if (min < 1) "Noch weniger als eine Minute" else "Noch etwa $min Minuten")
    }
    if (l.laeuft) {
        T("Du kannst das Gerät weglegen, es lädt weiter.")
        Knopf("Anhalten", voll = false, farbe = Gelb) { Lader.halt() }
    } else Knopf("In Ordnung") { Lader.vergissFehler() }
}
