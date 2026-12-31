package com.closetalker.android

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.closetalker.android.ui.CloseTalkerApp
import com.closetalker.core.messaging.DirectChatUiSnapshot
import com.closetalker.core.runtime.RuntimeReadiness
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {

    private lateinit var controller: DirectChatController
    private var readinessState by mutableStateOf<RuntimeReadiness?>(null)
    private var chatSnapshotState by mutableStateOf<DirectChatUiSnapshot?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        controller = DirectChatController.createDefault(applicationContext)
        refreshUiState()

        lifecycle.addObserver(
            object : DefaultLifecycleObserver {
                override fun onStart(owner: LifecycleOwner) {
                    controller.onForeground()
                    refreshUiState()
                }

                override fun onStop(owner: LifecycleOwner) {
                    controller.onBackground()
                    refreshUiState()
                }
            },
        )

        setContent {
            val readiness = readinessState ?: controller.readiness()
            val chatSnapshot = chatSnapshotState ?: controller.snapshot()

            // Adaptive background/foreground outbox & staleness loop respecting battery policy.
            LaunchedEffect(chatSnapshot.adaptiveScanIntervalMs) {
                while (true) {
                    delay(chatSnapshot.adaptiveScanIntervalMs)
                    controller.tickOutbox()
                    refreshUiState()
                }
            }

            CloseTalkerApp(
                readiness = readiness,
                chatSnapshot = chatSnapshot,
                onSelectPeer = { peerId ->
                    controller.selectPeer(peerId)
                    refreshUiState()
                },
                onSendMessage = { body ->
                    controller.sendMessage(body)
                    refreshUiState()
                },
                onRetryMessage = { messageId ->
                    controller.retryMessage(messageId)
                    refreshUiState()
                },
            )
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (::controller.isInitialized) {
            controller.close()
        }
    }

    private fun refreshUiState() {
        readinessState = controller.readiness()
        chatSnapshotState = controller.snapshot()
    }
}
