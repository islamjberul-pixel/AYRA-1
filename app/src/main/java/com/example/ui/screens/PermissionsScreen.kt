package com.example.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccessibilityNew
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Contacts
import androidx.compose.material.icons.filled.Hearing
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.PhoneCallback
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.ScreenshotMonitor
import androidx.compose.material.icons.filled.Security
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.permissions.PermissionItemState
import com.example.permissions.PermissionKind
import com.example.permissions.PermissionStatusBadge
import com.example.ui.components.AyraGlassCard
import com.example.ui.components.AyraMidnightBackdrop
import com.example.ui.theme.AyraCyanHighlight
import com.example.ui.theme.AyraError
import com.example.ui.theme.AyraGlassBorder
import com.example.ui.theme.AyraMetallicPurple
import com.example.ui.theme.AyraSuccess
import com.example.ui.theme.AyraVioletDeep
import com.example.ui.theme.AyraWarning

@Composable
fun PermissionsScreen(
    permissions: List<PermissionItemState>,
    onOpenSettings: (PermissionKind) -> Unit,
    onRequestScreenCapture: () -> Unit,
    onStopScreenCapture: () -> Unit,
    onRefreshStatuses: () -> Unit,
    onOpenBatteryOptimization: () -> Unit = { onOpenSettings(PermissionKind.BATTERY_OPTIMIZATION_SETTINGS) },
    modifier: Modifier = Modifier
) {
    val runtimePermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        onRefreshStatuses()
    }

    AyraMidnightBackdrop(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 720.dp),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "অনুমতি সমূহ",
                                style = MaterialTheme.typography.headlineMedium,
                                color = MaterialTheme.colorScheme.onBackground
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = "AYRA AI শুধুমাত্র আপনার প্রয়োজনীয় কাজের সময়ই অনুমতি ব্যবহার করে এবং প্রতিটি অনুমতির প্রকৃত অবস্থা দেখায়।",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        IconButton(
                            onClick = onRefreshStatuses,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("refresh_permissions_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Refresh,
                                contentDescription = "স্ট্যাটাস রিফ্রেশ করুন",
                                tint = AyraCyanHighlight
                            )
                        }
                    }
                }

                items(permissions, key = { it.id }) { item ->
                    val icon = iconForPermission(item.id)
                    val accent = when (item.statusBadge) {
                        PermissionStatusBadge.GRANTED -> AyraSuccess
                        PermissionStatusBadge.NOT_GRANTED -> AyraWarning
                        PermissionStatusBadge.NEEDS_USER_ACTION -> AyraCyanHighlight
                        PermissionStatusBadge.RESTRICTED -> AyraWarning
                        PermissionStatusBadge.UNSUPPORTED -> AyraError
                    }

                    AyraGlassCard(
                        cornerRadius = 20.dp,
                        borderColor = if (item.isGranted) AyraSuccess.copy(alpha = 0.45f) else AyraGlassBorder,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("permission_card_${item.id}")
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Surface(
                                    color = accent.copy(alpha = 0.14f),
                                    shape = CircleShape,
                                    modifier = Modifier.size(44.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = icon,
                                            contentDescription = null,
                                            tint = accent,
                                            modifier = Modifier.size(22.dp)
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = item.title,
                                        style = MaterialTheme.typography.titleMedium,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        if (item.isGranted) {
                                            Icon(
                                                imageVector = Icons.Filled.CheckCircle,
                                                contentDescription = null,
                                                tint = AyraSuccess,
                                                modifier = Modifier.size(14.dp)
                                            )
                                        }
                                        Text(
                                            text = item.statusBadge.label,
                                            style = MaterialTheme.typography.labelLarge,
                                            color = accent,
                                            modifier = Modifier.testTag("perm_badge_${item.id}")
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.width(8.dp))
                                if (item.statusBadge != PermissionStatusBadge.UNSUPPORTED) {
                                    if (!item.isGranted) {
                                        Button(
                                            onClick = {
                                                when {
                                                    item.kind == PermissionKind.SCREEN_CAPTURE_CONSENT ->
                                                        onRequestScreenCapture()
                                                     item.kind == PermissionKind.RUNTIME && item.manifestPermission != null ->
                                                        runtimePermissionLauncher.launch(item.manifestPermission)
                                                    item.kind == PermissionKind.BATTERY_OPTIMIZATION_SETTINGS ->
                                                        onOpenBatteryOptimization()
                                                    else ->
                                                        onOpenSettings(item.kind)
                                                }
                                            },
                                            colors = ButtonDefaults.buttonColors(containerColor = AyraVioletDeep),
                                            shape = RoundedCornerShape(14.dp),
                                            modifier = Modifier
                                                .minimumInteractiveComponentSize()
                                                .testTag("enable_perm_${item.id}")
                                        ) {
                                            Text(
                                                if (item.kind == PermissionKind.RUNTIME || item.kind == PermissionKind.SCREEN_CAPTURE_CONSENT) {
                                                    "চালু করুন"
                                                } else {
                                                    "সেটিংস"
                                                }
                                            )
                                        }
                                    } else {
                                        OutlinedButton(
                                            onClick = {
                                                if (item.kind == PermissionKind.SCREEN_CAPTURE_CONSENT) {
                                                    onStopScreenCapture()
                                                } else if (item.kind == PermissionKind.BATTERY_OPTIMIZATION_SETTINGS) {
                                                    onOpenBatteryOptimization()
                                                } else {
                                                    onOpenSettings(item.kind)
                                                }
                                            },
                                            shape = RoundedCornerShape(14.dp),
                                            modifier = Modifier
                                                .minimumInteractiveComponentSize()
                                                .testTag("manage_perm_${item.id}")
                                        ) {
                                            Text(
                                                text = if (item.kind == PermissionKind.SCREEN_CAPTURE_CONSENT) "বন্ধ করুন" else "পরিচালনা",
                                                color = AyraMetallicPurple
                                            )
                                        }
                                    }
                                }
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = item.reason,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (item.supportNote.isNotBlank()) {
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = item.supportNote,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = AyraWarning
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun iconForPermission(id: String): ImageVector {
    return when (id) {
        "mic" -> Icons.Filled.Mic
        "contacts" -> Icons.Filled.Contacts
        "call_phone" -> Icons.Filled.Call
        "notifications" -> Icons.Filled.Notifications
        "overlay" -> Icons.Filled.Layers
        "accessibility" -> Icons.Filled.AccessibilityNew
        "screen_capture" -> Icons.Filled.ScreenshotMonitor
        "location" -> Icons.Filled.LocationOn
        "notification_access" -> Icons.Filled.NotificationsActive
        "exact_alarm" -> Icons.Filled.Alarm
        "battery_optimization" -> Icons.Filled.BatteryChargingFull
        "answer_calls" -> Icons.Filled.PhoneCallback
        "wake_word_ambient" -> Icons.Filled.Hearing
        "media_photo_picker" -> Icons.Filled.PhotoLibrary
        else -> Icons.Filled.Security
    }
}
