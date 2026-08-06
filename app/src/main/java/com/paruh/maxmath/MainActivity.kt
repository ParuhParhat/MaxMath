package com.paruh.maxmath

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.paruh.maxmath.ui.AppLocale
import com.paruh.maxmath.ui.MaxMathApp
import com.paruh.maxmath.ui.theme.MaxMathTheme

class MainActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLocale.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaxMathTheme {
                MaxMathApp()
            }
        }
    }
}
