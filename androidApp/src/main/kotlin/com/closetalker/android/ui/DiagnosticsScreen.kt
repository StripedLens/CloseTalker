package com.closetalker.android.ui

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import com.closetalker.android.ui.theme.CloseTalkerColors
import com.closetalker.android.ui.theme.CloseTalkerSizes
import com.closetalker.android.ui.theme.CloseTalkerSpacing
import com.closetalker.core.onboarding.RadioPermissionState

@Composable
internal fun SubPageTopBar(title: String, onBack: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .windowInsetsPadding(CloseTalkerWindowInsets.topBarInsets)
            .heightIn(min = CloseTalkerSizes.topBar)
            .padding(horizontal = CloseTalkerSpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BackButton(onBack)
        Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
    }
}

@Composable
internal fun DiagnosticsScreen(state: AppUiState, onClose: () -> Unit) {
    val radio = state.radio
    val bluetooth = state.bluetooth
    Scaffold(
        containerColor = CloseTalkerColors.Background,
        contentWindowInsets = CloseTalkerWindowInsets.scaffoldContentInsets,
        topBar = { SubPageTopBar("Diagnostics", onClose) },
    ) { innerPadding ->
        SelectionContainer {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .consumeWindowInsets(innerPadding)
                    .verticalScroll(rememberScrollState())
                    .padding(CloseTalkerSpacing.lg),
                verticalArrangement = Arrangement.spacedBy(CloseTalkerSpacing.lg),
            ) {
                AppCard {
                    SectionTitle("What CloseTalker needs")
                    Fact("Bluetooth Low Energy", if (radio.hasBluetoothLe) "Available" else "Missing")
                    Fact("Permission", if (radio.permission == RadioPermissionState.GRANTED) "Allowed" else "Not allowed")
                    Fact("Bluetooth", if (radio.bluetoothOn) "On" else "Off")
                    if (radio.sdkInt < Build.VERSION_CODES.S) Fact("Location", if (radio.locationOn) "On" else "Off")
                    Fact("Visible to others", if (radio.canAdvertise) "Supported" else "Not supported")
                    Fact("Wi-Fi", "Not needed")
                }
                AppCard {
                    SectionTitle("Right now")
                    Fact("Visible to others", yesNo(bluetooth.advertising))
                    Fact("Looking for others", yesNo(bluetooth.scanning))
                    Fact("Bluetooth signals seen", bluetooth.devicesSeen.toString())
                    Fact("People nearby", state.chat.nearbyPeers.count { it.isReachable }.toString())
                    Fact("Open connections", bluetooth.openLinks.toString())
                    Fact("Messages waiting", state.chat.pendingOutboxCount.toString())
                    Fact("Last Bluetooth problem", bluetooth.lastError ?: "None")
                }
                AppCard {
                    SectionTitle("This phone")
                    Fact("App version", state.update.currentVersionName)
                    Fact("Android", "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
                    Fact("Model", "${Build.MANUFACTURER} ${Build.MODEL}")
                    Fact("Keys in secure hardware", yesNo(state.onboarding.hardwareBacked))
                }
            }
        }
    }
}

private fun yesNo(value: Boolean): String = if (value) "Yes" else "No"

@Composable
private fun Fact(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(CloseTalkerSpacing.lg),
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = CloseTalkerColors.OnSurfaceMuted,
            modifier = Modifier.weight(1f),
        )
        Text(
            value,
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1f),
        )
    }
}
