package de.plauderki.schirm

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

val Schwarz = Color.Black
val Gelb = Color(0xFFFFFF00)
val Gruen = Color(0xFF39FF14)
val Rot = Color(0xFFFF6B6B)
val Grau = Color(0xFF1A1A1A)

@Composable
fun T(text: String, modifier: Modifier = Modifier, farbe: Color = Gelb, groesse: TextUnit = 22.sp, fett: Boolean = false, mitte: Boolean = false) =
    Text(
        text, modifier, color = farbe, fontSize = groesse, lineHeight = groesse * 1.3f,
        fontWeight = if (fett) FontWeight.Bold else FontWeight.Normal, textAlign = if (mitte) TextAlign.Center else null
    )

@Composable
fun Knopf(text: String, modifier: Modifier = Modifier, voll: Boolean = true, farbe: Color = Gruen, an: Boolean = true, tippe: () -> Unit) =
    Button(
        onClick = tippe, enabled = an, modifier = modifier.heightIn(min = 64.dp), shape = RoundedCornerShape(16.dp),
        border = BorderStroke(3.dp, if (an) farbe else Color.DarkGray),
        colors = ButtonDefaults.buttonColors(
            containerColor = if (voll) farbe else Schwarz, contentColor = if (voll) Schwarz else farbe,
            disabledContainerColor = Schwarz, disabledContentColor = Color.Gray
        )
    ) { Text(text, fontSize = 21.sp, lineHeight = 26.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center) }

@Composable
fun Karte(rand: Color = Gruen, inhalt: @Composable ColumnScope.() -> Unit) =
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp), color = Schwarz, border = BorderStroke(2.dp, rand)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = inhalt)
    }

@Composable
fun feldFarben() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = Gelb, unfocusedTextColor = Gelb, cursorColor = Gruen, focusedBorderColor = Gruen,
    unfocusedBorderColor = Gruen, focusedPlaceholderColor = Color.LightGray, unfocusedPlaceholderColor = Color.LightGray
)

fun gb(bytes: Long): String = "%.1f GB".format(java.util.Locale.GERMANY, bytes / 1e9)
