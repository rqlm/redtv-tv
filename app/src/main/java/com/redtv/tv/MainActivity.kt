package com.redtv.tv

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.redtv.tv.ui.AppNav
import com.redtv.tv.ui.theme.RedtvTheme

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            RedtvTheme {
                AppNav()
            }
        }
    }
}
