package com.max.assistant

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AccessibilityNew
import androidx.compose.material.icons.filled.AirplanemodeActive
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.BatteryStd
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.BluetoothDisabled
import androidx.compose.material.icons.filled.BrightnessAuto
import androidx.compose.material.icons.filled.BrightnessHigh
import androidx.compose.material.icons.filled.Calculate
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DoNotDisturbOff
import androidx.compose.material.icons.filled.DoNotDisturbOn
import androidx.compose.material.icons.filled.FlashlightOff
import androidx.compose.material.icons.filled.FlashlightOn
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Sms
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material.icons.filled.WifiTethering
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.max.assistant.ui.theme.MaxBackground
import com.max.assistant.ui.theme.MaxPrimary
import com.max.assistant.ui.theme.MaxSecondary
import com.max.assistant.ui.theme.MaxStatusPink
import com.max.assistant.ui.theme.MaxSurface
import com.max.assistant.ui.theme.MaxSurfaceVariant
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Dedicated Android Device Control dashboard showing live hardware/network/battery status,
 * permission gates, direct controls, and Android 8–16 settings shortcuts.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DeviceControlScreen(
    status: DeviceControlManager.DeviceStatusSnapshot,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onToggleTorch: () -> Unit,
    onToggleWifi: () -> Unit,
    onToggleBluetooth: () -> Unit,
    onOpenHotspot: () -> Unit,
    onToggleDnd: () -> Unit,
    onMediaVolumeChange: (Int) -> Unit,
    onRingVolumeChange: (Int) -> Unit,
    onToggleMute: () -> Unit,
    onBrightnessChange: (Int) -> Unit,
    onRequestWriteSettings: () -> Unit,
    onRequestDndAccess: () -> Unit,
    onRequestBluetoothPermission: () -> Unit,
    onRequestNotificationListener: () -> Unit,
    onOpenSettings: (DeviceControlManager.SettingsTarget) -> Unit,
    onLaunchBuiltInApp: (String) -> Unit,
    onOpenInstalledApps: () -> Unit = {}
) {
    BackHandler(onBack = onBack)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(MaxBackground, MaxSurface, MaxBackground)
                )
            )
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .testTag("device_control_screen")
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 720.dp)
                .align(Alignment.TopCenter)
                .padding(horizontal = 16.dp, vertical = 10.dp)
        ) {
            // Top Bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("device_control_back_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = stringResource(R.string.cd_back_icon),
                        tint = MaterialTheme.colorScheme.onBackground
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.device_controls_title),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = stringResource(R.string.device_controls_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaxSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(
                    onClick = onRefresh,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("device_control_refresh_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Refresh,
                        contentDescription = stringResource(R.string.cd_refresh_icon),
                        tint = MaxStatusPink
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // 1. Battery, Network & Device Overview Hero Card
                BatteryAndSystemOverviewCard(status = status)

                // 2. Quick Toggles (Torch, Wi-Fi, Bluetooth, Hotspot, DND)
                Text(
                    text = stringResource(R.string.section_quick_toggles),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaxStatusPink
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    val torchStatus = when {
                        !status.hasFlashlight -> "Unavailable"
                        status.torchEnabled -> "ON"
                        else -> "OFF"
                    }
                    QuickToggleTile(
                        title = "Flashlight / टॉर्च",
                        statusLabel = torchStatus,
                        active = status.torchEnabled,
                        enabled = status.hasFlashlight,
                        icon = if (status.torchEnabled) Icons.Filled.FlashlightOn else Icons.Filled.FlashlightOff,
                        onClick = onToggleTorch,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("dc_torch_tile")
                    )

                    val wifiLabel = when (status.wifiEnabled) {
                        true -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) "ON (Panel)" else "ON"
                        false -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) "OFF (Panel)" else "OFF"
                        null -> "Open Panel"
                    }
                    QuickToggleTile(
                        title = "Wi-Fi",
                        statusLabel = wifiLabel,
                        active = status.wifiEnabled == true,
                        enabled = true,
                        icon = if (status.wifiEnabled == false) Icons.Filled.WifiOff else Icons.Filled.Wifi,
                        onClick = onToggleWifi,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("dc_wifi_tile")
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    val btLabel = when {
                        !status.bluetoothSupported -> "Unavailable"
                        !status.hasBluetoothConnectPermission -> "Needs Permission"
                        status.bluetoothEnabled == true ->
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) "ON (Settings)" else "ON"
                        status.bluetoothEnabled == false -> "OFF"
                        else -> "Settings"
                    }
                    QuickToggleTile(
                        title = "Bluetooth",
                        statusLabel = btLabel,
                        active = status.bluetoothEnabled == true,
                        enabled = status.bluetoothSupported,
                        icon = if (status.bluetoothEnabled == false) Icons.Filled.BluetoothDisabled else Icons.Filled.Bluetooth,
                        onClick = {
                            if (!status.hasBluetoothConnectPermission) {
                                onRequestBluetoothPermission()
                            } else {
                                onToggleBluetooth()
                            }
                        },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("dc_bluetooth_tile")
                    )

                    QuickToggleTile(
                        title = "Hotspot / हॉटस्पॉट",
                        statusLabel = "System Settings",
                        active = false,
                        enabled = true,
                        icon = Icons.Filled.WifiTethering,
                        onClick = onOpenHotspot,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("dc_hotspot_tile")
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    val dndLabel = when {
                        !status.hasDndAccess -> "Needs DND Access"
                        status.dndEnabled -> "ON (Silent)"
                        else -> "OFF"
                    }
                    QuickToggleTile(
                        title = "Do Not Disturb",
                        statusLabel = dndLabel,
                        active = status.dndEnabled,
                        enabled = true,
                        icon = if (status.dndEnabled) Icons.Filled.DoNotDisturbOn else Icons.Filled.DoNotDisturbOff,
                        onClick = {
                            if (!status.hasDndAccess) {
                                onRequestDndAccess()
                            } else {
                                onToggleDnd()
                            }
                        },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("dc_dnd_tile")
                    )

                    QuickToggleTile(
                        title = "Airplane / लोकेशन",
                        statusLabel = "Manual Settings",
                        active = false,
                        enabled = true,
                        icon = Icons.Filled.AirplanemodeActive,
                        onClick = { onOpenSettings(DeviceControlManager.SettingsTarget.AIRPLANE_MODE) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("dc_airplane_tile")
                    )
                }

                // 3. Volume & Brightness Sliders
                Text(
                    text = stringResource(R.string.section_volume_brightness),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaxStatusPink
                )

                VolumeAndBrightnessCard(
                    status = status,
                    onMediaVolumeChange = onMediaVolumeChange,
                    onRingVolumeChange = onRingVolumeChange,
                    onToggleMute = onToggleMute,
                    onBrightnessChange = onBrightnessChange,
                    onRequestWriteSettings = onRequestWriteSettings,
                    onOpenAutoBrightnessSettings = { onOpenSettings(DeviceControlManager.SettingsTarget.DISPLAY) }
                )

                // 4. Permissions & Android Restriction Guidance
                Text(
                    text = stringResource(R.string.section_permissions_guide),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaxStatusPink
                )

                PermissionsStatusCard(
                    status = status,
                    onRequestWriteSettings = onRequestWriteSettings,
                    onRequestDndAccess = onRequestDndAccess,
                    onRequestBluetoothPermission = onRequestBluetoothPermission,
                    onRequestNotificationListener = onRequestNotificationListener
                )

                // 5. Built-in Apps & All System Settings
                Text(
                    text = stringResource(R.string.section_apps_and_settings),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaxStatusPink
                )

                Surface(
                    color = MaxSurfaceVariant,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            ActionChipButton("Camera", Icons.Filled.CameraAlt) { onLaunchBuiltInApp("camera") }
                            ActionChipButton("Phone", Icons.Filled.Phone) { onLaunchBuiltInApp("phone") }
                            ActionChipButton("Messages", Icons.Filled.Sms) { onLaunchBuiltInApp("messages") }
                            ActionChipButton("Calculator", Icons.Filled.Calculate) { onLaunchBuiltInApp("calculator") }
                            ActionChipButton("Gallery", Icons.Filled.PhotoLibrary) { onLaunchBuiltInApp("gallery") }
                            ActionChipButton("Contacts", Icons.Filled.Apps) { onLaunchBuiltInApp("contacts") }
                        }

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            ActionChipButton("Settings", Icons.Filled.Settings) { onOpenSettings(DeviceControlManager.SettingsTarget.MAIN) }
                            ActionChipButton("Display", Icons.Filled.BrightnessHigh) { onOpenSettings(DeviceControlManager.SettingsTarget.DISPLAY) }
                            ActionChipButton("Sound", Icons.AutoMirrored.Filled.VolumeUp) { onOpenSettings(DeviceControlManager.SettingsTarget.SOUND) }
                            ActionChipButton("Battery", Icons.Filled.BatteryStd) { onOpenSettings(DeviceControlManager.SettingsTarget.BATTERY) }
                            ActionChipButton("Apps", Icons.Filled.Apps) { onOpenSettings(DeviceControlManager.SettingsTarget.APPS) }
                            ActionChipButton("Notifications", Icons.Filled.Notifications) { onOpenSettings(DeviceControlManager.SettingsTarget.NOTIFICATIONS) }
                            ActionChipButton("Storage", Icons.Filled.Storage) { onOpenSettings(DeviceControlManager.SettingsTarget.STORAGE) }
                            ActionChipButton("Date & Time", Icons.Filled.Schedule) { onOpenSettings(DeviceControlManager.SettingsTarget.DATE_TIME) }
                            ActionChipButton("Language", Icons.Filled.Translate) { onOpenSettings(DeviceControlManager.SettingsTarget.LANGUAGE) }
                            ActionChipButton("Accessibility", Icons.Filled.AccessibilityNew) { onOpenSettings(DeviceControlManager.SettingsTarget.ACCESSIBILITY) }
                            ActionChipButton("Internet", Icons.Filled.Wifi) { onOpenSettings(DeviceControlManager.SettingsTarget.INTERNET) }
                            ActionChipButton("Location", Icons.Filled.LocationOn) { onOpenSettings(DeviceControlManager.SettingsTarget.LOCATION) }
                            ActionChipButton("Security", Icons.Filled.Security) { onOpenSettings(DeviceControlManager.SettingsTarget.SECURITY) }
                            ActionChipButton("Airplane", Icons.Filled.AirplanemodeActive) { onOpenSettings(DeviceControlManager.SettingsTarget.AIRPLANE_MODE) }
                            ActionChipButton("Ringtone", Icons.Filled.MusicNote) { onOpenSettings(DeviceControlManager.SettingsTarget.RINGTONE) }
                        }

                        OutlinedButton(
                            onClick = onOpenInstalledApps,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("dc_all_installed_apps_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Apps,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(text = stringResource(R.string.btn_all_installed_apps))
                        }
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))
            }
        }
    }
}

@Composable
private fun BatteryAndSystemOverviewCard(status: DeviceControlManager.DeviceStatusSnapshot) {
    Surface(
        color = MaxSurfaceVariant,
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("dc_battery_card")
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = if (status.battery.isCharging) {
                            Icons.Filled.BatteryChargingFull
                        } else {
                            Icons.Filled.BatteryStd
                        },
                        contentDescription = null,
                        tint = MaxStatusPink,
                        modifier = Modifier.size(24.dp)
                    )
                    Column {
                        val batteryTitle = if (status.battery.levelPercent >= 0) {
                            "Battery ${status.battery.levelPercent}% · ${status.battery.chargeSourceLabelEn}"
                        } else {
                            "Battery Status Unavailable"
                        }
                        Text(
                            text = batteryTitle,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "${status.network.transportLabelEn} · ${status.deviceInfo.manufacturer} ${status.deviceInfo.model}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaxSecondary
                        )
                    }
                }
                if (status.battery.temperatureCelsius != null) {
                    Text(
                        text = String.format(Locale.ENGLISH, "%.1f°C", status.battery.temperatureCelsius),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaxStatusPink
                    )
                }
            }
            val storageLine = if (status.deviceInfo.totalStorageGb > 0.1) {
                String.format(
                    Locale.ENGLISH,
                    "Android %s (API %d) · %.1f / %.1f GB free",
                    status.deviceInfo.androidVersion,
                    status.deviceInfo.sdkInt,
                    status.deviceInfo.freeStorageGb,
                    status.deviceInfo.totalStorageGb
                )
            } else {
                "Android ${status.deviceInfo.androidVersion} (API ${status.deviceInfo.sdkInt})"
            }
            Text(
                text = storageLine,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun QuickToggleTile(
    title: String,
    statusLabel: String,
    active: Boolean,
    enabled: Boolean,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        color = if (active) MaterialTheme.colorScheme.primaryContainer else MaxSurfaceVariant,
        shape = RoundedCornerShape(16.dp),
        modifier = modifier.heightIn(min = 68.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = title,
                tint = if (active) MaxStatusPink else MaxSecondary,
                modifier = Modifier.size(22.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = statusLabel,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (active) MaxStatusPink else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun VolumeAndBrightnessCard(
    status: DeviceControlManager.DeviceStatusSnapshot,
    onMediaVolumeChange: (Int) -> Unit,
    onRingVolumeChange: (Int) -> Unit,
    onToggleMute: () -> Unit,
    onBrightnessChange: (Int) -> Unit,
    onRequestWriteSettings: () -> Unit,
    onOpenAutoBrightnessSettings: () -> Unit
) {
    var mediaSlider by remember(status.mediaVolumePercent) {
        mutableFloatStateOf(status.mediaVolumePercent.toFloat())
    }
    var ringSlider by remember(status.ringVolumePercent) {
        mutableFloatStateOf(status.ringVolumePercent.toFloat())
    }
    var brightnessSlider by remember(status.brightnessPercent) {
        mutableFloatStateOf(status.brightnessPercent.toFloat())
    }

    Surface(
        color = MaxSurfaceVariant,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("dc_sliders_card")
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Media Volume
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Media Volume: ${mediaSlider.roundToInt()}%",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium
                )
                OutlinedButton(
                    onClick = onToggleMute,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("dc_mute_button")
                ) {
                    Icon(
                        imageVector = if (status.isMediaMuted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(if (status.isMediaMuted) "Unmute" else "Mute")
                }
            }
            Slider(
                value = mediaSlider,
                onValueChange = { mediaSlider = it },
                onValueChangeFinished = { onMediaVolumeChange(mediaSlider.roundToInt()) },
                valueRange = 0f..100f
            )

            // Ringtone Volume
            Text(
                text = "Ringtone Volume: ${ringSlider.roundToInt()}%",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium
            )
            Slider(
                value = ringSlider,
                onValueChange = { ringSlider = it },
                onValueChangeFinished = { onRingVolumeChange(ringSlider.roundToInt()) },
                valueRange = 0f..100f
            )

            // Brightness
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Brightness: ${brightnessSlider.roundToInt()}%" +
                        if (status.autoBrightnessEnabled) " (Auto)" else "",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium
                )
                OutlinedButton(
                    onClick = onOpenAutoBrightnessSettings,
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Icon(Icons.Filled.BrightnessAuto, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Auto Settings")
                }
            }
            if (status.canWriteSettings) {
                Slider(
                    value = brightnessSlider,
                    onValueChange = { brightnessSlider = it },
                    onValueChangeFinished = { onBrightnessChange(brightnessSlider.roundToInt()) },
                    valueRange = 5f..100f
                )
            } else {
                Surface(
                    color = MaxSurface,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Grant 'Modify system settings' (WRITE_SETTINGS) so MAX can adjust screen brightness directly.",
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f)
                        )
                        Button(
                            onClick = onRequestWriteSettings,
                            colors = ButtonDefaults.buttonColors(containerColor = MaxPrimary),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("dc_grant_write_settings_button")
                        ) {
                            Text("Allow")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PermissionsStatusCard(
    status: DeviceControlManager.DeviceStatusSnapshot,
    onRequestWriteSettings: () -> Unit,
    onRequestDndAccess: () -> Unit,
    onRequestBluetoothPermission: () -> Unit,
    onRequestNotificationListener: () -> Unit
) {
    Surface(
        color = MaxSurfaceVariant,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("dc_permissions_card")
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            PermissionRow(
                label = "Modify System Settings (Brightness)",
                granted = status.canWriteSettings,
                onAction = onRequestWriteSettings
            )
            PermissionRow(
                label = "Do Not Disturb Access",
                granted = status.hasDndAccess,
                onAction = onRequestDndAccess
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                PermissionRow(
                    label = "Nearby Devices (Bluetooth Connect)",
                    granted = status.hasBluetoothConnectPermission,
                    onAction = onRequestBluetoothPermission
                )
            }
            PermissionRow(
                label = "Notification Reader Access",
                granted = status.hasNotificationListenerAccess,
                onAction = onRequestNotificationListener
            )
            Text(
                text = stringResource(R.string.restricted_controls_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun PermissionRow(
    label: String,
    granted: Boolean,
    onAction: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(
            imageVector = if (granted) Icons.Filled.CheckCircle else Icons.Filled.WarningAmber,
            contentDescription = null,
            tint = if (granted) MaxStatusPink else MaterialTheme.colorScheme.tertiary,
            modifier = Modifier.size(18.dp)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.weight(1f)
        )
        if (!granted) {
            OutlinedButton(
                onClick = onAction,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text("Enable")
            }
        } else {
            Text(
                text = "Granted",
                style = MaterialTheme.typography.labelSmall,
                color = MaxStatusPink
            )
        }
    }
}

@Composable
private fun ActionChipButton(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit
) {
    OutlinedButton(
        onClick = onClick,
        modifier = Modifier.heightIn(min = 48.dp)
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp))
        Spacer(modifier = Modifier.width(6.dp))
        Text(label, maxLines = 1)
    }
}
