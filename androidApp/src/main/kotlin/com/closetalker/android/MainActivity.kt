package com.closetalker.android

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateOf
import com.closetalker.android.ui.CloseTalkerApp
import com.closetalker.core.runtime.CloseTalkerRuntime
import com.closetalker.core.runtime.RuntimeReadiness

class MainActivity : ComponentActivity() {

    private lateinit var runtime: CloseTalkerRuntime
    private lateinit var readinessState: androidx.compose.runtime.MutableState<RuntimeReadiness>

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        runtime = RadioLifecycleObserver.createDefaultRuntime(applicationContext)
        readinessState = mutableStateOf(runtime.readiness())

        lifecycle.addObserver(
            RadioLifecycleObserver(runtime = runtime) {
                readinessState.value = runtime.readiness()
            },
        )

        setContent {
            CloseTalkerApp(readiness = readinessState.value)
        }
    }
}
