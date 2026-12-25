package com.kaligpt.fullpro

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.kaligpt.fullpro.ui.KaliGptRoot
import com.kaligpt.fullpro.ui.theme.KaliGptTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        requestRunTransportPermission()
        setContent {
            KaliGptTheme {
                KaliGptRoot()
            }
        }
    }

    /**
     * Needed on Android 10-12 to read run logs written by Termux into the
     * shared Documents/KaliGPT folder (apps have distinct UIDs). On Android 13+
     * the app can read files it created in its own public Documents folder
     * without this runtime permission.
     */
    private fun requestRunTransportPermission() {
        if (Build.VERSION.SDK_INT > 32) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE) ==
            PackageManager.PERMISSION_GRANTED
        ) return
        ActivityCompat.requestPermissions(
            this,
            arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE),
            REQUEST_RUN_TRANSPORT
        )
    }

    companion object {
        private const val REQUEST_RUN_TRANSPORT = 4101
    }
}
