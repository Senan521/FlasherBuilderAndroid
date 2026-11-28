package app.flasherbuilder

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import app.flasherbuilder.ui.App

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Tema (sistem/koyu mod) App() içinde, kullanıcının Ayarlar'daki anahtarına göre uygulanır.
        setContent { App() }
    }
}
