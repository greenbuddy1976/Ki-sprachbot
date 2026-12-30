package de.plauderki.schirm

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.MailOutline
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import de.plauderki.gespraech.Gespraech
import de.plauderki.laden.Lader
import de.plauderki.laden.Modell

@Composable
fun Alles(g: Gespraech) {
    val stand by g.stand.collectAsStateWithLifecycle()
    val laden by Lader.stand.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var seite by rememberSaveable { mutableIntStateOf(0) }
    var kostet by remember { mutableStateOf<Modell?>(null) }
    val lade: (Modell) -> Unit = { if (Lader.kostetVolumen(context)) kostet = it else g.lade(it) }

    MaterialTheme(colorScheme = darkColorScheme(primary = Gruen, onPrimary = Schwarz, background = Schwarz, surface = Schwarz, onSurface = Gelb)) {
        BackHandler(enabled = seite != 0) { seite = 0 }
        Column(Modifier.fillMaxSize().background(Schwarz).safeDrawingPadding()) {
            Box(Modifier.weight(1f)) {
                when (seite) {
                    0 -> ChatSeite(g, stand, laden, lade)
                    1 -> StimmenSeite(g, stand)
                    2 -> ModelleSeite(g, stand, laden, lade)
                    else -> EinstellungenSeite(g, stand)
                }
            }
            NavigationBar(containerColor = Schwarz) {
                listOf("Chat" to Icons.Filled.MailOutline, "Stimmen" to Icons.Filled.Face, "Modelle" to Icons.Filled.Menu, "Optionen" to Icons.Filled.Settings)
                    .forEachIndexed { i, (name, bild) ->
                        NavigationBarItem(
                            selected = seite == i, onClick = { seite = i },
                            icon = { Icon(bild, null, Modifier.size(32.dp)) },
                            label = { Text(name, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = Schwarz, indicatorColor = Gruen, selectedTextColor = Gruen,
                                unselectedIconColor = Gelb, unselectedTextColor = Gelb
                            )
                        )
                    }
            }
        }
        kostet?.let { m ->
            AlertDialog(
                onDismissRequest = { kostet = null }, containerColor = Grau,
                title = { T("Kein WLAN", groesse = 26.sp, fett = true) },
                text = { T("Das Laden verbraucht etwa ${gb(m.groesse)} von deinem Datenvolumen.") },
                confirmButton = { Knopf("Trotzdem laden") { kostet = null; g.lade(m) } },
                dismissButton = { Knopf("Abbrechen", voll = false, farbe = Gelb) { kostet = null } }
            )
        }
    }
}
