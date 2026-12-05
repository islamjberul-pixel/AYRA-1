package com.example.ui.screens

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.permissions.PermissionItemState
import com.example.session.AssistantPhase
import com.example.session.AssistantSessionSnapshot
import com.example.ui.components.AyraGlassCard
import com.example.ui.components.AyraMidnightBackdrop
import com.example.ui.components.AyraOrb
import com.example.ui.theme.AyraCyanHighlight
import com.example.ui.theme.AyraGlassBorder
import com.example.ui.theme.AyraGraphiteElevated
import com.example.ui.theme.AyraMetallicPurple
import com.example.ui.theme.AyraOutline
import com.example.ui.theme.AyraSapphireBlue
import com.example.ui.theme.AyraSuccess
import com.example.ui.theme.AyraVioletDeep

@Composable
fun WelcomeSetupScreen(
    initialName: String,
    permissions: List<PermissionItemState>,
    isOnline: Boolean,
    onRefreshPermissions: () -> Unit,
    onCompleteOnboarding: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var nameDraft by rememberSaveable(initialName) { mutableStateOf(initialName) }

    val micGranted = permissions.find { it.id == "mic" }?.isGranted ?: false
    val notifGranted = permissions.find { it.id == "notifications" }?.isGranted ?: true

    val micLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        onRefreshPermissions()
    }

    val notifLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        onRefreshPermissions()
    }

    AyraMidnightBackdrop(modifier = modifier.fillMaxSize()) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 560.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 22.dp, vertical = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                AyraOrb(
                    snapshot = AssistantSessionSnapshot(isSessionActive = true, phase = AssistantPhase.IDLE),
                    isOnline = isOnline,
                    size = 168.dp,
                    modifier = Modifier.testTag("onboarding_orb")
                )

                Spacer(modifier = Modifier.height(14.dp))

                Text(
                    text = "AYRA AI",
                    style = MaterialTheme.typography.headlineLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "আপনার ব্যক্তিগত বাংলা ভয়েস অ্যাসিস্ট্যান্ট",
                    style = MaterialTheme.typography.bodyMedium,
                    color = AyraCyanHighlight,
                    textAlign = TextAlign.Center
                )

                Spacer(modifier = Modifier.height(22.dp))

                AyraGlassCard(
                    cornerRadius = 24.dp,
                    borderColor = AyraMetallicPurple.copy(alpha = 0.45f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.Person, contentDescription = null, tint = AyraCyanHighlight)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "তোমাকে কী নামে ডাকব?",
                                style = MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        Text(
                            text = "নাম দিলে আমি প্রতিবার সুন্দরভাবে তোমার নাম ধরে কথা বলতে পারব।",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        OutlinedTextField(
                            value = nameDraft,
                            onValueChange = { nameDraft = it },
                            label = { Text("তোমার নাম লিখো") },
                            placeholder = { Text("যেমন: শাহী") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(
                                onDone = { onCompleteOnboarding(nameDraft) }
                            ),
                            shape = RoundedCornerShape(16.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = AyraCyanHighlight,
                                unfocusedBorderColor = AyraOutline,
                                focusedContainerColor = AyraGraphiteElevated,
                                unfocusedContainerColor = AyraGraphiteElevated
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("onboarding_name_input")
                        )

                        // Core permissions right in onboarding
                        OnboardingPermissionRow(
                            icon = Icons.Filled.Mic,
                            title = "মাইক্রোফোন",
                            subtitle = "তোমার ভয়েস কমান্ড শোনার জন্য",
                            isGranted = micGranted,
                            onGrantClick = { micLauncher.launch(Manifest.permission.RECORD_AUDIO) },
                            testTag = "onboarding_mic_button"
                        )

                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            OnboardingPermissionRow(
                                icon = Icons.Filled.Notifications,
                                title = "নোটিফিকেশন",
                                subtitle = "রিমাইন্ডার ও কথা বলুন বাটনের জন্য",
                                isGranted = notifGranted,
                                onGrantClick = { notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) },
                                testTag = "onboarding_notif_button"
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(22.dp))

                Button(
                    onClick = { onCompleteOnboarding(nameDraft) },
                    colors = ButtonDefaults.buttonColors(containerColor = Color.Transparent),
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(56.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(
                            brush = Brush.linearGradient(
                                colors = listOf(AyraVioletDeep, AyraMetallicPurple, AyraSapphireBlue)
                            )
                        )
                        .testTag("onboarding_start_button")
                ) {
                    Text(
                        text = "শুরু করো",
                        style = MaterialTheme.typography.titleMedium,
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}

@Composable
private fun OnboardingPermissionRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    isGranted: Boolean,
    onGrantClick: () -> Unit,
    testTag: String
) {
    Surface(
        color = AyraGraphiteElevated,
        shape = RoundedCornerShape(14.dp),
        border = androidx.compose.foundation.BorderStroke(
            1.dp,
            if (isGranted) AyraSuccess.copy(alpha = 0.45f) else AyraGlassBorder
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                color = (if (isGranted) AyraSuccess else AyraCyanHighlight).copy(alpha = 0.14f),
                shape = CircleShape,
                modifier = Modifier.size(36.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = if (isGranted) AyraSuccess else AyraCyanHighlight,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.labelLarge)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(modifier = Modifier.width(8.dp))
            if (isGranted) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = AyraSuccess, modifier = Modifier.size(18.dp))
                    Text("চালু", style = MaterialTheme.typography.labelMedium, color = AyraSuccess)
                }
            } else {
                OutlinedButton(
                    onClick = onGrantClick,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag(testTag)
                ) {
                    Text("অনুমতি দিন", color = AyraCyanHighlight)
                }
            }
        }
    }
}
