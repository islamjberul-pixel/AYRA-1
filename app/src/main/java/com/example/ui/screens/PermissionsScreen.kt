package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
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
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Description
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
import androidx.compose.material.icons.filled.VideoLibrary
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
import com.example.session.FileMetadataInfo
import com.example.system.ShizukuDiagnosticsState
import com.example.system.ShizukuStatus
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
    lastPickedFileMeta: FileMetadataInfo? = null,
    onPickedGalleryMedia: (Uri, Boolean) -> Unit = { _, _ -> },
    onAttachDocument: (Uri) -> Unit = {},
    onDeleteLastPickedFile: () -> Unit = {},
    shizukuState: ShizukuDiagnosticsState? = null,
    onOpenShizukuApp: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val runtimePermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        onRefreshStatuses()
    }
    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            onPickedGalleryMedia(uri, false)
        }
    }
    val videoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            onPickedGalleryMedia(uri, true)
        }
    }
    val safDocLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            onAttachDocument(uri)
        }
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

                if (shizukuState != null) {
                    item {
                        val shizukuAccent = when (shizukuState.status) {
                            ShizukuStatus.READY -> AyraSuccess
                            ShizukuStatus.DISABLED_BY_USER -> AyraMetallicPurple
                            ShizukuStatus.UNAVAILABLE -> MaterialTheme.colorScheme.onSurfaceVariant
                            ShizukuStatus.NOT_RUNNING, ShizukuStatus.PERMISSION_REQUIRED -> AyraWarning
                        }
                        AyraGlassCard(
                            cornerRadius = 20.dp,
                            borderColor = shizukuAccent.copy(alpha = 0.4f),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("shizuku_status_card")
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "ঐচ্ছিক Shizuku অ্যাডভান্সড মডিউল",
                                            style = MaterialTheme.typography.titleMedium,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        Text(
                                            text = shizukuState.status.labelBn,
                                            style = MaterialTheme.typography.labelLarge,
                                            color = shizukuAccent,
                                            modifier = Modifier.testTag("shizuku_status_badge")
                                        )
                                    }
                                    if (shizukuState.packageInstalled) {
                                        OutlinedButton(
                                            onClick = onOpenShizukuApp,
                                            shape = RoundedCornerShape(14.dp),
                                            modifier = Modifier
                                                .minimumInteractiveComponentSize()
                                                .testTag("open_shizuku_button")
                                        ) {
                                            Text("Shizuku খুলুন", color = AyraCyanHighlight)
                                        }
                                    }
                                }
                                Text(
                                    text = shizukuState.detailBn,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

                item {
                    AyraGlassCard(
                        cornerRadius = 20.dp,
                        borderColor = AyraCyanHighlight.copy(alpha = 0.45f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("file_access_control_card")
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = "নিরাপদ ফাইল ও মিডিয়া অ্যাক্সেস (Photo Picker ও SAF)",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "গুগল প্লে নীতি মেনে কোনো ব্রড স্টোরেজ অনুমতি ছাড়াই ছবি, ভিডিও ও ডকুমেন্ট নির্বাচন করুন এবং নিশ্চিতকরণের পর Delete করুন।",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Button(
                                    onClick = {
                                        photoPickerLauncher.launch(
                                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                        )
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = AyraVioletDeep),
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .minimumInteractiveComponentSize()
                                        .testTag("pick_image_button")
                                ) {
                                    Icon(Icons.Filled.PhotoLibrary, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("ছবি")
                                }
                                Button(
                                    onClick = {
                                        videoPickerLauncher.launch(
                                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)
                                        )
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = AyraVioletDeep),
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .minimumInteractiveComponentSize()
                                        .testTag("pick_video_button")
                                ) {
                                    Icon(Icons.Filled.VideoLibrary, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("ভিডিও")
                                }
                                OutlinedButton(
                                    onClick = { safDocLauncher.launch(arrayOf("*/*")) },
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .minimumInteractiveComponentSize()
                                        .testTag("pick_document_button")
                                ) {
                                    Icon(Icons.Filled.Description, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("ডকুমেন্ট")
                                }
                            }
                            if (lastPickedFileMeta != null) {
                                Surface(
                                    color = AyraSuccess.copy(alpha = 0.12f),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("picked_file_metadata_text")
                                ) {
                                    Column(modifier = Modifier.padding(10.dp)) {
                                        Text(
                                            text = "নির্বাচিত ফাইল: ${lastPickedFileMeta.displayName}",
                                            style = MaterialTheme.typography.labelLarge,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        val sizeStr = if (lastPickedFileMeta.sizeBytes >= 0L) {
                                            FileMetadataInfo.formatFileSize(lastPickedFileMeta.sizeBytes)
                                        } else {
                                            "অজানা"
                                        }
                                        val mimeStr = lastPickedFileMeta.mimeType.ifBlank { "অজানা" }
                                        Text(
                                            text = "সাইজ: $sizeStr • ধরন: $mimeStr",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                            OutlinedButton(
                                onClick = onDeleteLastPickedFile,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .minimumInteractiveComponentSize()
                                    .testTag("delete_picked_file_button")
                            ) {
                                Icon(
                                    Icons.Filled.DeleteOutline,
                                    contentDescription = null,
                                    tint = AyraError,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("নির্বাচিত ফাইল Delete করুন", color = AyraError)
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
