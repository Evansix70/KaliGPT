package com.kaligpt.fullpro

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.kaligpt.fullpro.ui.KaliGptRoot
import com.kaligpt.fullpro.ui.theme.KaliGptTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            KaliGptTheme {
                KaliGptRoot()
            }
        }
    }
}
