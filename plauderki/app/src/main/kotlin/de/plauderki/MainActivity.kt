package de.plauderki

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import de.plauderki.gespraech.Gespraech
import de.plauderki.schirm.Alles

class MainActivity : ComponentActivity() {
    private val gespraech: Gespraech by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val schwarz = SystemBarStyle.dark(android.graphics.Color.BLACK)
        enableEdgeToEdge(schwarz, schwarz)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContent { Alles(gespraech) }
    }

    override fun onStart() { super.onStart(); gespraech.vordergrund() }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) gespraech.hintergrund()
    }
}
