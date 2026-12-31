package com.closetalker.android

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.mutableStateOf
import com.closetalker.android.ui.CloseTalkerApp
import com.closetalker.core.runtime.CloseTalkerRuntime
import com.closetalker.core.runtime.RuntimeReadiness
import com.closetalker.core.transport.LinkHealthListener
import com.closetalker.core.transport.LinkHealthSnapshot

class MainActivity : ComponentActivity() {

    private lateinit var runtime: CloseTalkerRuntime
    private lateinit var readinessState: androidx.compose.runtime.MutableState<RuntimeReadiness>

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        runtime.onForeground()
        readinessState.value = runtime.readiness()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        runtime = RadioLifecycleObserver.createDefaultRuntime(applicationContext)
        readinessState = mutableStateOf(runtime.readiness())

        runtime.transportCoordinator?.addLinkHealthListener(
            object : LinkHealthListener {
                override fun onLinkHealthChanged(snapshot: LinkHealthSnapshot) {
                    runOnUiThread {
                        readinessState.value = runtime.readiness()
                    }
                }
            },
        )

        lifecycle.addObserver(
            RadioLifecycleObserver(runtime = runtime) {
                readinessState.value = runtime.readiness()
            },
        )

        setContent {
            CloseTalkerApp(
                readiness = readinessState.value,
                onRequestPermissions = { requestMissingRadioPermissions() },
            )
        }
    }

    private fun requestMissingRadioPermissions() {
        val missing = RadioLifecycleObserver.missingRuntimePermissions(applicationContext)
        if (missing.isNotEmpty()) {
            permissionLauncher.launch(missing.toTypedArray())
        } else {
            runtime.onForeground()
            readinessState.value = runtime.readiness()
        }
    }
}
