package com.example

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import com.example.ui.ApexConnectApp
import com.example.ui.ApexConnectViewModel

class MainActivity : ComponentActivity() {
    private val viewModel: ApexConnectViewModel by viewModels()
    private val requestedTabState = androidx.compose.runtime.mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleIncomingIntent(intent)
        setContent {
            ApexConnectApp(
                viewModel = viewModel,
                requestedTab = requestedTabState.value,
                onTabRequestHandled = { requestedTabState.value = null }
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        val tab = intent?.getStringExtra(EXTRA_START_TAB)
        if (!tab.isNullOrBlank()) {
            requestedTabState.value = tab
        }
        if (intent?.action != Intent.ACTION_SEND) return
        if (intent.type == "text/plain") {
            intent.getStringExtra(Intent.EXTRA_TEXT)?.let { shared ->
                viewModel.handleIncomingShareText(shared)
            }
        } else {
            val uri: Uri? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(Intent.EXTRA_STREAM)
            }
            if (uri != null) {
                viewModel.stageFileFromUri(uri)
            }
        }
    }

    companion object {
        const val EXTRA_START_TAB = "com.example.EXTRA_START_TAB"
    }
}
