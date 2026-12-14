package com.helm.app

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

class MainActivity : ComponentActivity() {
    private val viewModel: HelmViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val defaults = ConnectionConfig(
            baseUrl = getString(R.string.default_base_url),
            frontWhepUrl = getString(R.string.default_front_whep),
            rearWhepUrl = getString(R.string.default_rear_whep),
        )
        viewModel.attachPreferences(
            sp = getSharedPreferences("helm_app", MODE_PRIVATE),
            defaults = defaults,
            defaultToken = getString(R.string.default_session_token),
        )
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        hideSystemBars()
        setContent {
            HelmApp(viewModel)
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.setForeground(true)
        hideSystemBars()
    }

    override fun onPause() {
        super.onPause()
        viewModel.setForeground(false)
    }

    private fun hideSystemBars() {
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }
}
