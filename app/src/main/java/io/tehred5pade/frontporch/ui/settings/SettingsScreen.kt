package io.tehred5pade.frontporch.ui.settings

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.text.font.FontWeight
import io.tehred5pade.frontporch.AppTab
import io.tehred5pade.frontporch.extractor.InnertubeVersions
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import io.tehred5pade.frontporch.data.prefs.MusicQuality
import io.tehred5pade.frontporch.util.isTvDevice
import io.tehred5pade.frontporch.util.tvFocusHighlight
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.compose.foundation.lazy.items
import io.tehred5pade.frontporch.data.db.SubscriptionEntity
import io.tehred5pade.frontporch.subscriptions.ChannelSyncMeta
import io.tehred5pade.frontporch.subscriptions.SubscriptionFeedGenerator
import io.tehred5pade.frontporch.subscriptions.SubscriptionRepository
import kotlinx.coroutines.Dispatchers
import io.tehred5pade.frontporch.data.download.DownloadSettingsStore
import io.tehred5pade.frontporch.data.importexport.FrontPorchBackupManager
import io.tehred5pade.frontporch.data.importexport.ImportCounts
import io.tehred5pade.frontporch.data.importexport.SubscriptionExporter
import io.tehred5pade.frontporch.data.local.FrontPorchDatabase
import io.tehred5pade.frontporch.data.local.RecommendationDao
import io.tehred5pade.frontporch.data.local.ShortFeedbackEntity
import io.tehred5pade.frontporch.data.playlist.PlaylistStore
import io.tehred5pade.frontporch.data.prefs.UserSettings
import io.tehred5pade.frontporch.data.sponsorblock.SponsorBlockPreferences
import io.tehred5pade.frontporch.data.sponsorblock.SponsorCategory
import io.tehred5pade.frontporch.data.sponsorblock.SponsorSkipBehavior
import io.tehred5pade.frontporch.ui.common.InlineMenu
import io.tehred5pade.frontporch.ui.theme.AppBackgroundTheme
import io.tehred5pade.frontporch.ui.theme.AppHighlightColor
import io.tehred5pade.frontporch.ui.theme.AppProgressBarTheme
import io.tehred5pade.frontporch.BuildConfig
import io.tehred5pade.frontporch.update.UpdateSettingsSection
import kotlinx.coroutines.launch

private val SettingsTextOnDark = Color(0xFFC8CDD6)
private val SettingsTextOnLight = Color(0xFF3A414B)

private fun isLightColor(color: Color): Boolean {
    val luminance = color.red * 0.299f + color.green * 0.587f + color.blue * 0.114f
    return luminance > 0.55f
}

@Composable
private fun SettingsText(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = LocalTextStyle.current,
    color: Color = Color.Unspecified,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
    textAlign: TextAlign? = null
) {
    val textColor = if (isLightColor(MaterialTheme.colorScheme.background)) {
        SettingsTextOnLight
    } else {
        SettingsTextOnDark
    }
    Text(
        text = text,
        modifier = modifier,
        style = style,
        color = textColor,
        maxLines = maxLines,
        overflow = overflow,
        textAlign = textAlign
    )
}

@Composable
private fun SettingsSectionHeader(title: String) {
    SettingsText(
        text = title,
        style = MaterialTheme.typography.titleLarge.copy(
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary
        ),
        modifier = Modifier.padding(top = 12.dp, bottom = 0.dp)
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    // Bumped when the Settings tab is tapped again: return to the top.
    reloadTick: Int = 0,
    userSettings: UserSettings,
    subscriptions: List<SubscriptionEntity> = emptyList(),
    backgroundTheme: AppBackgroundTheme,
    highlightColor: AppHighlightColor,
    progressBarTheme: AppProgressBarTheme,
    onBackgroundThemeSelected: (AppBackgroundTheme) -> Unit,
    onHighlightColorSelected: (AppHighlightColor) -> Unit,
    onProgressBarThemeSelected: (AppProgressBarTheme) -> Unit,
    onSponsorBlockChanged: (Boolean) -> Unit,
    onReturnYouTubeDislikeChanged: (Boolean) -> Unit = {},
    onWifiQualityChanged: (Int, Int) -> Unit = { _, _ -> },
    onMobileQualityChanged: (Int, Int) -> Unit = { _, _ -> },
    onWifiMusicQualityChanged: (MusicQuality) -> Unit = {},
    onMobileMusicQualityChanged: (MusicQuality) -> Unit = {},
    onWifiMusicDownloadQualityChanged: (MusicQuality) -> Unit = {},
    onMobileMusicDownloadQualityChanged: (MusicQuality) -> Unit = {},
    onGaplessPlaybackChanged: (Boolean) -> Unit = {},
    onCrossfadeChanged: (Boolean) -> Unit = {},
    onCrossfadeDurationChanged: (Int) -> Unit = {},
    onAudioNormalizationChanged: (Boolean) -> Unit = {},
    onWifiDownloadQualityChanged: (Int, Int) -> Unit = { _, _ -> },
    onMobileDownloadQualityChanged: (Int, Int) -> Unit = { _, _ -> },
    allowHighResContent: Boolean = true,
    onAllowHighResContentChanged: (Boolean) -> Unit = {},
    autoDeleteUnavailableDownloads: Boolean = true,
    onAutoDeleteUnavailableDownloadsChanged: (Boolean) -> Unit = {},
    onPlayerGesturesChanged: (Boolean) -> Unit = {},
    onSpeedOverlayChanged: (Boolean) -> Unit = {},
    onPreferredAudioLanguageChanged: (String) -> Unit = {},
    onEnabledTabsChanged: (Set<String>) -> Unit = {},
    onGeminiApiKeyChanged: (String) -> Unit = {},
    onPodcastAutoRefreshChanged: (Boolean) -> Unit = {},
    onPodcastAutoDownloadChanged: (Boolean) -> Unit = {},
    onAudioDownloadUriChanged: (String) -> Unit = {},
    onVideoDownloadUriChanged: (String) -> Unit = {},
    onNavigateToChannels: () -> Unit = {},
    playlistStore: PlaylistStore,
    onImportUri: suspend (Uri) -> Result<ImportCounts> = { Result.success(ImportCounts(0, 0)) },
    recommendationDao: RecommendationDao? = null,
    onDeleteShortFeedback: (String) -> Unit = {},
    onDeleteShortFeedbacks: (Set<String>) -> Unit = {},
    onUnblockShortChannel: (String) -> Unit = {},
    onClearShortsFeedback: suspend () -> Unit = {},
    onClearMusicFeedback: suspend () -> Unit = {},
    onAddManualSeedChannel: (String, (String) -> Unit) -> Unit = { _, _ -> },
    onRemoveManualSeedChannel: (String) -> Unit = {},
    topContentPadding: Dp = 0.dp,
    bottomContentPadding: Dp = 0.dp,
    startContentPadding: Dp = 0.dp,
    endContentPadding: Dp = 0.dp,
    onBackOverlayChanged: (String, Boolean) -> Unit = { _, _ -> }
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val isTv = remember(context) { context.isTvDevice() }

    LaunchedEffect(reloadTick) {
        if (reloadTick > 0) listState.scrollToItem(0)
    }

    var showSponsorBlockSubMenu by remember { mutableStateOf(false) }
    var showManageShortsDialog by remember { mutableStateOf(false) }
    var showClearShortsConfirmation by remember { mutableStateOf(false) }
    var showClearMusicFeedbackDialog by remember { mutableStateOf(false) }

    val speedOverlayPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        val granted = result[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            result[Manifest.permission.ACCESS_COARSE_LOCATION] == true ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        onSpeedOverlayChanged(granted)
        if (!granted) {
            Toast.makeText(
                context,
                "Location permission is needed for the speed and speed limit overlay.",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    fun setSpeedOverlayEnabled(enabled: Boolean) {
        if (!enabled) {
            onSpeedOverlayChanged(false)
            return
        }
        val alreadyGranted =
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (alreadyGranted) {
            onSpeedOverlayChanged(true)
        } else {
            speedOverlayPermissionLauncher.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                )
            )
        }
    }

    LazyColumn(
        state = listState,
        contentPadding = PaddingValues(
            start = 16.dp + startContentPadding,
            end = 16.dp + endContentPadding,
            top = topContentPadding,
            bottom = bottomContentPadding
        ),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        // --- 1. Video Settings ---
        item { SettingsSectionHeader("Video Settings") }
        item {
            QualitySettingsCard(
                wifiQualityHeight = userSettings.wifiStreamMaxHeight,
                wifiStreamTargetFps = userSettings.wifiStreamTargetFps,
                mobileQualityHeight = userSettings.mobileStreamMaxHeight,
                mobileStreamTargetFps = userSettings.mobileStreamTargetFps,
                wifiDownloadHeight = userSettings.wifiDownloadMaxHeight,
                wifiDownloadTargetFps = userSettings.wifiDownloadTargetFps,
                mobileDownloadHeight = userSettings.mobileDownloadMaxHeight,
                mobileDownloadTargetFps = userSettings.mobileDownloadTargetFps,
                allowHighResContent = allowHighResContent,
                onWifiQualitySelected = onWifiQualityChanged,
                onMobileQualitySelected = onMobileQualityChanged,
                onWifiDownloadSelected = onWifiDownloadQualityChanged,
                onMobileDownloadSelected = onMobileDownloadQualityChanged,
                onAllowHighResContentChanged = onAllowHighResContentChanged
            )
        }
        if (!isTv) {
            item {
                AutoDeleteDownloadsSettingsCard(
                    autoDeleteEnabled = userSettings.autoDeleteUnavailableDownloads,
                    onAutoDeleteChanged = onAutoDeleteUnavailableDownloadsChanged
                )
            }
            item {
                VideoFolderSelectionCard(
                    currentUri = userSettings.videoDownloadTreeUri,
                    onUriSelected = onVideoDownloadUriChanged
                )
            }
        }

        // --- 2. Music Settings ---
        item { SettingsSectionHeader("Music Settings") }
        item {
            MusicQualityCard(
                wifiStreamQuality = userSettings.wifiMusicQuality,
                mobileStreamQuality = userSettings.mobileMusicQuality,
                wifiDownloadQuality = userSettings.wifiMusicDownloadQuality,
                mobileDownloadQuality = userSettings.mobileMusicDownloadQuality,
                onWifiStreamQualitySelected = onWifiMusicQualityChanged,
                onMobileStreamQualitySelected = onMobileMusicQualityChanged,
                onWifiDownloadQualitySelected = onWifiMusicDownloadQualityChanged,
                onMobileDownloadQualitySelected = onMobileMusicDownloadQualityChanged,
                gaplessEnabled = userSettings.gaplessPlaybackEnabled,
                onGaplessEnabledChange = onGaplessPlaybackChanged,
                crossfadeEnabled = userSettings.crossfadeEnabled,
                onCrossfadeEnabledChange = onCrossfadeChanged,
                crossfadeDurationSeconds = userSettings.crossfadeDurationSeconds,
                onCrossfadeDurationChange = onCrossfadeDurationChanged,
                audioNormalizationEnabled = userSettings.audioNormalizationEnabled,
                onAudioNormalizationEnabledChange = onAudioNormalizationChanged
            )
        }
        if (!isTv) {
            item {
                MusicFolderSelectionCard(
                    currentUri = userSettings.audioDownloadTreeUri,
                    onUriSelected = onAudioDownloadUriChanged
                )
            }
        }
        item {
            GeminiSettingsCard(
                apiKey = userSettings.geminiApiKey,
                usageCount = userSettings.geminiApiUsageCount,
                onApiKeyChanged = onGeminiApiKeyChanged
            )
        }
        item {
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    SettingsText(
                        text = "Music likes & artist skip blocks",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    val likedCount = userSettings.likedSongIds.size
                    SettingsText(
                        text = "Reset all $likedCount hearted song(s) and any blocked artist skip rules from AI radio or playlists.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Button(
                        onClick = { showClearMusicFeedbackDialog = true },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        SettingsText("Clear Hearted Songs & Skipped Artists")
                    }
                }
            }
        }

        // --- 3. YouTube Shorts settings ---
        if (!isTv) {
            item { SettingsSectionHeader("YouTube Shorts settings") }
            item {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        SettingsText(
                            text = "Shorts likes and dislike management",
                            style = MaterialTheme.typography.titleMedium
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        val feedbackCount = userSettings.likedShortIds.size + userSettings.dislikedShortIds.size
                        SettingsText(
                            text = "Manage or delete individual Shorts you've liked or disliked, or reset your learned Shorts recommendation profile ($feedbackCount item${if (feedbackCount == 1) "" else "s"}).",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(12.dp))

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            OutlinedButton(
                                onClick = { showManageShortsDialog = true },
                                modifier = Modifier.weight(1f)
                            ) {
                                SettingsText(
                                    text = "Manage Likes & Dislikes",
                                    modifier = Modifier.fillMaxWidth(),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    textAlign = TextAlign.Center
                                )
                            }

                            OutlinedButton(
                                onClick = { showClearShortsConfirmation = true },
                                modifier = Modifier.weight(1f)
                            ) {
                                SettingsText(
                                    text = "Clear All Feedback",
                                    modifier = Modifier.fillMaxWidth(),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                    }
                }
            }
            item {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        SettingsText(
                            text = "Seed Channels",
                            style = MaterialTheme.typography.titleMedium
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        SettingsText(
                            text = "Manually add a creator handle or URL to seed 1-hop recommendations.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(8.dp))

                        var seedInput by remember { mutableStateOf("") }
                        var isAddingSeed by remember { mutableStateOf(false) }

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            OutlinedTextField(
                                value = seedInput,
                                onValueChange = { seedInput = it },
                                placeholder = { Text("@handle or URL") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            Button(
                                onClick = {
                                    val input = seedInput.trim()
                                    if (input.isNotBlank()) {
                                        isAddingSeed = true
                                        onAddManualSeedChannel(input) { _ ->
                                            isAddingSeed = false
                                            seedInput = ""
                                        }
                                    }
                                },
                                enabled = seedInput.isNotBlank() && !isAddingSeed
                            ) {
                                Text(if (isAddingSeed) "Adding..." else "Add Seed")
                            }
                        }

                        val seedChannels = userSettings.manualSeedChannels
                        if (seedChannels.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(12.dp))
                            SettingsText(
                                text = "Active Seed Channels:",
                                style = MaterialTheme.typography.titleSmall
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            seedChannels.forEach { entry ->
                                val parts = entry.split("|")
                                val channelId = parts.getOrNull(0).orEmpty()
                                val title = parts.getOrNull(1)?.takeIf { it.isNotBlank() } ?: channelId
                                val handle = parts.getOrNull(2).orEmpty()
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 4.dp)
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        SettingsText(title, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold))
                                        if (handle.isNotBlank()) {
                                            SettingsText(handle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                    IconButton(onClick = { onRemoveManualSeedChannel(channelId) }) {
                                        Icon(Icons.Filled.Delete, contentDescription = "Remove seed", tint = MaterialTheme.colorScheme.error)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // --- 4. Podcast Settings ---
        item { SettingsSectionHeader("Podcast Settings") }
        item {
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    SettingsText(
                        text = "Podcast Updates",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    SettingsText(
                        text = "Automatically refresh subscribed podcasts at 12:00 AM and 12:00 PM.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { onPodcastAutoRefreshChanged(!userSettings.podcastAutoRefreshEnabled) }
                            .padding(vertical = 4.dp, horizontal = 4.dp)
                    ) {
                        SettingsText(
                            text = "Auto-update every 12 hours",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f)
                        )
                        Switch(
                            checked = userSettings.podcastAutoRefreshEnabled,
                            onCheckedChange = null
                        )
                    }
                    if (!isTv) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { onPodcastAutoDownloadChanged(!userSettings.podcastAutoDownloadEnabled) }
                                .padding(vertical = 4.dp, horizontal = 4.dp)
                        ) {
                            SettingsText(
                                text = "Auto-download new episodes",
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f)
                            )
                            Switch(
                                checked = userSettings.podcastAutoDownloadEnabled,
                                onCheckedChange = null
                            )
                        }
                    }
                }
            }
        }

        // --- 5. Theme Settings ---
        item { SettingsSectionHeader("Theme Settings") }
        item {
            ThemeSelectorCard(
                selectedBackground = backgroundTheme,
                selectedHighlight = highlightColor,
                selectedProgressBarTheme = progressBarTheme,
                onBackgroundSelected = onBackgroundThemeSelected,
                onHighlightSelected = onHighlightColorSelected,
                onProgressBarThemeSelected = onProgressBarThemeSelected
            )
        }

        // --- 6. App Settings ---
        item { SettingsSectionHeader("App Settings") }
        item {
            SponsorBlockMainCard(
                onSponsorBlockChanged = onSponsorBlockChanged,
                onClickMakeAdjustments = { showSponsorBlockSubMenu = true }
            )
        }
        item {
            ReturnYouTubeDislikeSettingsCard(
                enabled = userSettings.returnYouTubeDislikeEnabled,
                onEnabledChanged = onReturnYouTubeDislikeChanged
            )
        }
        if (!isTv) {
            item {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        SettingsText(
                            text = "Player & Gesture Controls",
                            style = MaterialTheme.typography.titleMedium
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        SettingsText(
                            text = "Enable touch gestures during playback (brightness, 1% volume steps, double-tap seek & play/pause, progressive swipe seeking).",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { onPlayerGesturesChanged(!userSettings.playerGesturesEnabled) }
                                .padding(vertical = 4.dp, horizontal = 4.dp)
                        ) {
                            SettingsText(
                                text = "Enable Player Gestures",
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f)
                            )
                            Switch(
                                checked = userSettings.playerGesturesEnabled,
                                onCheckedChange = null
                            )
                        }
                    }
                }
            }
        }
        if (!isTv) {
            item {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        SettingsText(
                            text = "Speed & Speed Limit Overlay",
                            style = MaterialTheme.typography.titleMedium
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        SettingsText(
                            text = "Show your current speed and the road's speed limit on the Android Auto car display. Uses GPS/vehicle speed and requires location permission; speed limits come from OpenStreetMap.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { setSpeedOverlayEnabled(!userSettings.speedOverlayEnabled) }
                                .padding(vertical = 4.dp, horizontal = 4.dp)
                        ) {
                            SettingsText(
                                text = "Show Speed Overlay",
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f)
                            )
                            Switch(
                                checked = userSettings.speedOverlayEnabled,
                                onCheckedChange = null
                            )
                        }
                    }
                }
            }
        }
        item {
            AudioLanguageSettingsCard(
                selectedLanguage = userSettings.preferredAudioLanguage,
                onLanguageSelected = onPreferredAudioLanguageChanged
            )
        }
        item {
            TabBarSettingsCard(
                enabledTabs = userSettings.enabledTabs,
                onEnabledTabsChanged = onEnabledTabsChanged
            )
        }
        item {
            NewPipeImportSettingsSection(
                subscriptions = subscriptions,
                highlightColor = highlightColor,
                onImportUri = onImportUri,
                onNavigateToChannels = onNavigateToChannels
            )
        }
        item {
            FullBackupSettingsSection(
                userSettings = userSettings,
                highlightColor = highlightColor,
                playlistStore = playlistStore
            )
        }
        item {
            PlaybackFallbackSettingsCard()
        }
        if (BuildConfig.ENABLE_SELF_UPDATER) {
            item {
                Spacer(modifier = Modifier.height(8.dp))
                UpdateSettingsSection()
            }
        }
    }

    // Sub Menu: SponsorBlock Adjustments
    if (showSponsorBlockSubMenu) {
        SponsorBlockSubMenuDialog(
            onDismiss = { showSponsorBlockSubMenu = false }
        )
    }

    if (showManageShortsDialog) {
        ShortsFeedbackManagementDialog(
            userSettings = userSettings,
            recommendationDao = recommendationDao,
            onDeleteFeedback = onDeleteShortFeedback,
            onDeleteMultipleFeedback = onDeleteShortFeedbacks,
            onUnblockChannel = onUnblockShortChannel,
            onDismiss = { showManageShortsDialog = false }
        )
    }

    if (showClearMusicFeedbackDialog) {
        AlertDialog(
            onDismissRequest = { showClearMusicFeedbackDialog = false },
            title = { Text("Clear Hearted Songs & Skipped Artists?") },
            text = {
                Text("Removes all hearted songs and clears any artist skip blocks from AI radio and playlists.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        showClearMusicFeedbackDialog = false
                        scope.launch {
                            onClearMusicFeedback()
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                ) {
                    Text("Clear All")
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearMusicFeedbackDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showClearShortsConfirmation) {
        AlertDialog(
            onDismissRequest = { showClearShortsConfirmation = false },
            title = { Text("Clear Shorts feedback?") },
            text = {
                Text(
                    "Removes every liked or disliked Short, unblocks Shorts channels, and resets " +
                        "the learned Shorts recommendations. This cannot be undone."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showClearShortsConfirmation = false
                        scope.launch {
                            runCatching { onClearShortsFeedback() }
                        }
                    }
                ) {
                    Text("Clear")
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearShortsConfirmation = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}

private data class QualityOption(val height: Int, val fps: Int, val label: String)

/** Auto is stream-only; height 0 tells the resolver to adapt to the current link speed. */
private fun streamQualityOptions(allowHighRes: Boolean): List<QualityOption> = buildList {
    add(QualityOption(0, 0, "Auto"))
    if (allowHighRes) {
        add(QualityOption(4320, 0, "Best Available"))
        add(QualityOption(2160, 0, "2160p (4K)"))
        add(QualityOption(1440, 0, "1440p (2K)"))
    }
    add(QualityOption(1080, 60, "1080p 60fps"))
    add(QualityOption(1080, 0, "1080p"))
    add(QualityOption(720, 60, "720p 60fps"))
    add(QualityOption(720, 0, "720p"))
    add(QualityOption(480, 0, "480p"))
    add(QualityOption(360, 0, "360p"))
    add(QualityOption(240, 0, "240p"))
    add(QualityOption(144, 0, "144p"))
}

/** Downloads keep the same 60fps choices but never expose Auto. */
private fun downloadQualityOptions(allowHighRes: Boolean): List<QualityOption> = buildList {
    if (allowHighRes) {
        add(QualityOption(4320, 0, "Best Available"))
        add(QualityOption(2160, 0, "2160p (4K)"))
        add(QualityOption(1440, 0, "1440p (2K)"))
    }
    add(QualityOption(1080, 60, "1080p 60fps"))
    add(QualityOption(1080, 0, "1080p"))
    add(QualityOption(720, 60, "720p 60fps"))
    add(QualityOption(720, 0, "720p"))
    add(QualityOption(480, 0, "480p"))
    add(QualityOption(360, 0, "360p"))
    add(QualityOption(240, 0, "240p"))
    add(QualityOption(144, 0, "144p"))
}

@Composable
fun QualitySettingsCard(
    wifiQualityHeight: Int,
    wifiStreamTargetFps: Int,
    mobileQualityHeight: Int,
    mobileStreamTargetFps: Int,
    wifiDownloadHeight: Int,
    wifiDownloadTargetFps: Int,
    mobileDownloadHeight: Int,
    mobileDownloadTargetFps: Int,
    allowHighResContent: Boolean,
    onWifiQualitySelected: (Int, Int) -> Unit,
    onMobileQualitySelected: (Int, Int) -> Unit,
    onWifiDownloadSelected: (Int, Int) -> Unit,
    onMobileDownloadSelected: (Int, Int) -> Unit,
    onAllowHighResContentChanged: (Boolean) -> Unit
) {
    val context = LocalContext.current
    val isTv = remember(context) { context.isTvDevice() }

    val streamOptions = streamQualityOptions(allowHighResContent)
    val downloadOptions = downloadQualityOptions(allowHighResContent)

    var wifiStreamExpanded by remember { mutableStateOf(false) }
    var wifiDownloadExpanded by remember { mutableStateOf(false) }
    var mobileStreamExpanded by remember { mutableStateOf(false) }
    var mobileDownloadExpanded by remember { mutableStateOf(false) }
    var tvStreamExpanded by remember { mutableStateOf(false) }

    fun labelFor(options: List<QualityOption>, height: Int, fps: Int): String {
        val normalizedHeight = if (!allowHighResContent && height > 1080) 1080 else height
        return options.firstOrNull { it.height == normalizedHeight && it.fps == fps }?.label
            ?: when {
                normalizedHeight <= 0 -> "Auto"
                else -> "${normalizedHeight}p" + if (fps >= 60) " 60fps" else ""
            }
    }

    val wifiStreamLabel = labelFor(streamOptions, wifiQualityHeight, wifiStreamTargetFps)
    val wifiDownloadLabel = labelFor(downloadOptions, wifiDownloadHeight, wifiDownloadTargetFps)
    val mobileStreamLabel = labelFor(streamOptions, mobileQualityHeight, mobileStreamTargetFps)
    val mobileDownloadLabel = labelFor(downloadOptions, mobileDownloadHeight, mobileDownloadTargetFps)
    val tvStreamLabel = labelFor(streamOptions, wifiQualityHeight, wifiStreamTargetFps)

    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.padding(16.dp)
        ) {
            SettingsText(
                text = if (isTv) "Stream Quality" else "Stream & Download Quality",
                style = MaterialTheme.typography.titleMedium
            )

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { onAllowHighResContentChanged(!allowHighResContent) }
                    .then(if (isTv) Modifier.tvFocusHighlight(shape = RoundedCornerShape(8.dp)) else Modifier)
                    .padding(vertical = 4.dp, horizontal = 4.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    SettingsText(
                        text = "Allow 2K / 4K",
                        style = MaterialTheme.typography.titleSmall
                    )
                    SettingsText(
                        text = if (isTv) "Offer 1440p and 2160p options for streams" else "Offer 1440p and 2160p options for streams and downloads",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = allowHighResContent,
                    onCheckedChange = null
                )
            }

            if (isTv) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    SettingsText(text = "Stream Quality", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Box(modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(
                            onClick = { tvStreamExpanded = true },
                            modifier = Modifier.fillMaxWidth().then(Modifier.tvFocusHighlight(shape = RoundedCornerShape(8.dp))),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                        ) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                SettingsText(text = tvStreamLabel, style = MaterialTheme.typography.bodyMedium)
                                Icon(Icons.Default.ArrowDropDown, contentDescription = null, modifier = Modifier.size(20.dp))
                            }
                        }
                        Box(modifier = Modifier.align(Alignment.TopEnd).padding(top = 48.dp).zIndex(2f)) {
                            InlineMenu(expanded = tvStreamExpanded, onDismiss = { tvStreamExpanded = false }) {
                                streamOptions.forEach { option ->
                                    DropdownMenuItem(
                                        text = { SettingsText(option.label, style = MaterialTheme.typography.bodyMedium) },
                                        onClick = {
                                            onWifiQualitySelected(option.height, option.fps)
                                            tvStreamExpanded = false
                                        },
                                        modifier = Modifier.tvFocusHighlight(shape = RoundedCornerShape(4.dp)),
                                        trailingIcon = {
                                            if (option.height == wifiQualityHeight && option.fps == wifiStreamTargetFps) {
                                                Icon(Icons.Default.Check, contentDescription = null)
                                            }
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    // Column 1: Wi-Fi
                    Column(
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        SettingsText(
                            text = "Wi-Fi",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary
                        )

                        // Wi-Fi Stream
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            SettingsText(text = "Stream", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Box(modifier = Modifier.fillMaxWidth()) {
                                OutlinedButton(
                                    onClick = { wifiStreamExpanded = true },
                                    modifier = Modifier.fillMaxWidth(),
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                                ) {
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                        SettingsText(text = wifiStreamLabel, style = MaterialTheme.typography.bodySmall)
                                        Icon(Icons.Default.ArrowDropDown, contentDescription = null, modifier = Modifier.size(16.dp))
                                    }
                                }
                                Box(modifier = Modifier.align(Alignment.TopEnd).padding(top = 40.dp).zIndex(2f)) {
                                    InlineMenu(expanded = wifiStreamExpanded, onDismiss = { wifiStreamExpanded = false }) {
                                        streamOptions.forEach { option ->
                                            DropdownMenuItem(
                                                text = { SettingsText(option.label, style = MaterialTheme.typography.bodySmall) },
                                                onClick = {
                                                    onWifiQualitySelected(option.height, option.fps)
                                                    wifiStreamExpanded = false
                                                },
                                                trailingIcon = {
                                                    if (option.height == wifiQualityHeight && option.fps == wifiStreamTargetFps) {
                                                        Icon(Icons.Default.Check, contentDescription = null)
                                                    }
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        // Wi-Fi Download
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            SettingsText(text = "Download", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Box(modifier = Modifier.fillMaxWidth()) {
                                OutlinedButton(
                                    onClick = { wifiDownloadExpanded = true },
                                    modifier = Modifier.fillMaxWidth(),
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                                ) {
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                        SettingsText(text = wifiDownloadLabel, style = MaterialTheme.typography.bodySmall)
                                        Icon(Icons.Default.ArrowDropDown, contentDescription = null, modifier = Modifier.size(16.dp))
                                    }
                                }
                                Box(modifier = Modifier.align(Alignment.TopEnd).padding(top = 40.dp).zIndex(2f)) {
                                    InlineMenu(expanded = wifiDownloadExpanded, onDismiss = { wifiDownloadExpanded = false }) {
                                        downloadOptions.forEach { option ->
                                            DropdownMenuItem(
                                                text = { SettingsText(option.label, style = MaterialTheme.typography.bodySmall) },
                                                onClick = {
                                                    onWifiDownloadSelected(option.height, option.fps)
                                                    wifiDownloadExpanded = false
                                                },
                                                trailingIcon = {
                                                    if (option.height == wifiDownloadHeight && option.fps == wifiDownloadTargetFps) {
                                                        Icon(Icons.Default.Check, contentDescription = null)
                                                    }
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Column 2: Mobile Data
                    Column(
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        SettingsText(
                            text = "Mobile Data",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary
                        )

                        // Mobile Stream
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            SettingsText(text = "Stream", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Box(modifier = Modifier.fillMaxWidth()) {
                                OutlinedButton(
                                    onClick = { mobileStreamExpanded = true },
                                    modifier = Modifier.fillMaxWidth(),
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                                ) {
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                        SettingsText(text = mobileStreamLabel, style = MaterialTheme.typography.bodySmall)
                                        Icon(Icons.Default.ArrowDropDown, contentDescription = null, modifier = Modifier.size(16.dp))
                                    }
                                }
                                Box(modifier = Modifier.align(Alignment.TopEnd).padding(top = 40.dp).zIndex(2f)) {
                                    InlineMenu(expanded = mobileStreamExpanded, onDismiss = { mobileStreamExpanded = false }) {
                                        streamOptions.forEach { option ->
                                            DropdownMenuItem(
                                                text = { SettingsText(option.label, style = MaterialTheme.typography.bodySmall) },
                                                onClick = {
                                                    onMobileQualitySelected(option.height, option.fps)
                                                    mobileStreamExpanded = false
                                                },
                                                trailingIcon = {
                                                    if (option.height == mobileQualityHeight && option.fps == mobileStreamTargetFps) {
                                                        Icon(Icons.Default.Check, contentDescription = null)
                                                    }
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        // Mobile Download
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            SettingsText(text = "Download", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Box(modifier = Modifier.fillMaxWidth()) {
                                OutlinedButton(
                                    onClick = { mobileDownloadExpanded = true },
                                    modifier = Modifier.fillMaxWidth(),
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                                ) {
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                        SettingsText(text = mobileDownloadLabel, style = MaterialTheme.typography.bodySmall)
                                        Icon(Icons.Default.ArrowDropDown, contentDescription = null, modifier = Modifier.size(16.dp))
                                    }
                                }
                                Box(modifier = Modifier.align(Alignment.TopEnd).padding(top = 40.dp).zIndex(2f)) {
                                    InlineMenu(expanded = mobileDownloadExpanded, onDismiss = { mobileDownloadExpanded = false }) {
                                        downloadOptions.forEach { option ->
                                            DropdownMenuItem(
                                                text = { SettingsText(option.label, style = MaterialTheme.typography.bodySmall) },
                                                onClick = {
                                                    onMobileDownloadSelected(option.height, option.fps)
                                                    mobileDownloadExpanded = false
                                                },
                                                trailingIcon = {
                                                    if (option.height == mobileDownloadHeight && option.fps == mobileDownloadTargetFps) {
                                                        Icon(Icons.Default.Check, contentDescription = null)
                                                    }
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MusicQualitySelector(
    title: String,
    selected: MusicQuality,
    expanded: Boolean,
    onExpand: () -> Unit,
    onDismiss: () -> Unit,
    onSelected: (MusicQuality) -> Unit
) {
    val context = LocalContext.current
    val isTv = remember(context) { context.isTvDevice() }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SettingsText(
            text = title,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Box(modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(
                onClick = onExpand,
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (isTv) Modifier.tvFocusHighlight(shape = RoundedCornerShape(8.dp)) else Modifier),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    SettingsText(text = selected.label, style = MaterialTheme.typography.bodySmall)
                    Icon(Icons.Default.ArrowDropDown, contentDescription = null, modifier = Modifier.size(16.dp))
                }
            }
            Box(modifier = Modifier.align(Alignment.TopEnd).padding(top = 40.dp).zIndex(2f)) {
                InlineMenu(expanded = expanded, onDismiss = onDismiss) {
                    MusicQuality.values().forEach { quality ->
                        DropdownMenuItem(
                            text = {
                                Column {
                                    SettingsText(quality.label, style = MaterialTheme.typography.bodySmall)
                                    SettingsText(
                                        quality.description,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            },
                            onClick = {
                                onSelected(quality)
                                onDismiss()
                            },
                            modifier = if (isTv) Modifier.tvFocusHighlight(shape = RoundedCornerShape(4.dp)) else Modifier,
                            trailingIcon = {
                                if (quality == selected) {
                                    Icon(Icons.Default.Check, contentDescription = null)
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun MusicQualityCard(
    wifiStreamQuality: MusicQuality,
    mobileStreamQuality: MusicQuality,
    wifiDownloadQuality: MusicQuality,
    mobileDownloadQuality: MusicQuality,
    onWifiStreamQualitySelected: (MusicQuality) -> Unit,
    onMobileStreamQualitySelected: (MusicQuality) -> Unit,
    onWifiDownloadQualitySelected: (MusicQuality) -> Unit,
    onMobileDownloadQualitySelected: (MusicQuality) -> Unit,
    gaplessEnabled: Boolean = true,
    onGaplessEnabledChange: (Boolean) -> Unit = {},
    crossfadeEnabled: Boolean = true,
    onCrossfadeEnabledChange: (Boolean) -> Unit = {},
    crossfadeDurationSeconds: Int = 2,
    onCrossfadeDurationChange: (Int) -> Unit = {},
    audioNormalizationEnabled: Boolean = false,
    onAudioNormalizationEnabledChange: (Boolean) -> Unit = {}
) {
    val context = LocalContext.current
    val isTv = remember(context) { context.isTvDevice() }

    var wifiStreamExpanded by remember { mutableStateOf(false) }
    var wifiDownloadExpanded by remember { mutableStateOf(false) }
    var mobileStreamExpanded by remember { mutableStateOf(false) }
    var mobileDownloadExpanded by remember { mutableStateOf(false) }

    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.padding(16.dp)
        ) {
            SettingsText(
                text = if (isTv) "Music Stream Quality" else "Music Stream & Download Quality",
                style = MaterialTheme.typography.titleMedium
            )
            SettingsText(
                text = if (isTv) {
                    "Audio quality for YouTube Music streaming; podcasts and video are unaffected."
                } else {
                    "Audio quality for YouTube Music. Configure streaming and downloading preferences separately for Wi-Fi and mobile data; podcasts and video are unaffected."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (isTv) {
                MusicQualitySelector(
                    title = "Stream",
                    selected = wifiStreamQuality,
                    expanded = wifiStreamExpanded,
                    onExpand = { wifiStreamExpanded = true },
                    onDismiss = { wifiStreamExpanded = false },
                    onSelected = onWifiStreamQualitySelected
                )
            } else {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    // Column 1: Wi-Fi
                    Column(
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        SettingsText(
                            text = "Wi-Fi",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        MusicQualitySelector(
                            title = "Stream",
                            selected = wifiStreamQuality,
                            expanded = wifiStreamExpanded,
                            onExpand = { wifiStreamExpanded = true },
                            onDismiss = { wifiStreamExpanded = false },
                            onSelected = onWifiStreamQualitySelected
                        )
                        MusicQualitySelector(
                            title = "Download",
                            selected = wifiDownloadQuality,
                            expanded = wifiDownloadExpanded,
                            onExpand = { wifiDownloadExpanded = true },
                            onDismiss = { wifiDownloadExpanded = false },
                            onSelected = onWifiDownloadQualitySelected
                        )
                    }

                    // Column 2: Mobile Data
                    Column(
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        SettingsText(
                            text = "Mobile Data",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        MusicQualitySelector(
                            title = "Stream",
                            selected = mobileStreamQuality,
                            expanded = mobileStreamExpanded,
                            onExpand = { mobileStreamExpanded = true },
                            onDismiss = { mobileStreamExpanded = false },
                            onSelected = onMobileStreamQualitySelected
                        )
                        MusicQualitySelector(
                            title = "Download",
                            selected = mobileDownloadQuality,
                            expanded = mobileDownloadExpanded,
                            onExpand = { mobileDownloadExpanded = true },
                            onDismiss = { mobileDownloadExpanded = false },
                            onSelected = onMobileDownloadQualitySelected
                        )
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            MusicTransitionToggleRow(
                title = "Gapless playback",
                description = "Start the next song immediately on a prepared player, with no silence gap between tracks.",
                checked = gaplessEnabled,
                onCheckedChange = onGaplessEnabledChange
            )
            MusicTransitionToggleRow(
                title = "Crossfade",
                description = "Blend the end of one song into the start of the next (2-second crossfade). Turn this off for true gapless album playback.",
                checked = crossfadeEnabled,
                enabled = gaplessEnabled,
                onCheckedChange = onCrossfadeEnabledChange
            )
            MusicTransitionToggleRow(
                title = "Normalize volume",
                description = "Even out loudness between songs so quiet tracks play louder and loud tracks play softer.",
                checked = audioNormalizationEnabled,
                onCheckedChange = onAudioNormalizationEnabledChange
            )
        }
    }
}

@Composable
private fun MusicTransitionToggleRow(
    title: String,
    description: String,
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .then(if (enabled) Modifier.clickable { onCheckedChange(!checked) } else Modifier)
            .padding(vertical = 4.dp, horizontal = 4.dp)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            SettingsText(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                color = if (enabled) scheme.onSurface else scheme.onSurfaceVariant
            )
            SettingsText(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = null,
            enabled = enabled,
            colors = SwitchDefaults.colors(
                checkedThumbColor = scheme.onPrimary,
                checkedTrackColor = scheme.primary
            )
        )
    }
}

/** Human-readable short path for a SAF tree uri picked in a download-folder card. */
private fun formatDownloadFolderDisplay(currentUri: String?): String {
    if (currentUri.isNullOrBlank()) return "No custom folder selected (App Storage)"
    val decoded = Uri.decode(currentUri)
    return when {
        decoded.contains("primary%3A") || decoded.contains("primary:") -> {
            val sub = decoded.substringAfter("primary:").substringAfter("primary%3A").trim('/')
            if (sub.isNotBlank()) "Internal Storage > ${sub.replace("%2F", " > ").replace("/", " > ")}"
            else "Internal Storage"
        }
        decoded.contains("tree/") -> {
            val sub = decoded.substringAfter("tree/").substringBefore(":")
            "External Storage ($sub)"
        }
        else -> "Custom Folder"
    }
}

/**
 * Shared SAF folder picker behind both download-location cards. Selecting a folder persists
 * read/write access and reports the tree uri; "Use App Storage" clears it (blank uri) so new
 * downloads fall back to the app-specific Music/Movies folder. A failed permission grant is
 * surfaced instead of silently saving a folder the app cannot write to later.
 */
@Composable
private fun DownloadFolderSelectionCard(
    title: String,
    description: String,
    currentUri: String?,
    onUriSelected: (String) -> Unit
) {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            val granted = runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            }.isSuccess
            if (granted) {
                onUriSelected(uri.toString())
            } else {
                Toast.makeText(
                    context,
                    "Couldn't save access to that folder. Pick another folder.",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    val displayFolder = remember(currentUri) { formatDownloadFolderDisplay(currentUri) }

    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            SettingsText(
                text = title,
                style = MaterialTheme.typography.titleMedium
            )
            SettingsText(
                text = "Selected: $displayFolder",
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.primary
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { launcher.launch(null) },
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text("Select Folder")
                }
                if (!currentUri.isNullOrBlank()) {
                    OutlinedButton(
                        onClick = { onUriSelected("") },
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text("Use App Storage")
                    }
                }
            }
            SettingsText(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
fun MusicFolderSelectionCard(
    currentUri: String?,
    onUriSelected: (String) -> Unit
) {
    DownloadFolderSelectionCard(
        title = "Music Download Folder",
        description = "How to add music files:\n" +
            "• Supported formats: .mp3, .m4a, .aac\n" +
            "• Naming structure: \"Artist - Song Title.mp3\" (or \"Song Title.mp3\")\n" +
            "The app automatically scans this folder, parses artist/title, and fetches album artwork. " +
            "New music downloads are saved here too; with no folder selected they use App Storage (Music/FrontPorch).",
        currentUri = currentUri,
        onUriSelected = onUriSelected
    )
}

@Composable
fun VideoFolderSelectionCard(
    currentUri: String?,
    onUriSelected: (String) -> Unit
) {
    DownloadFolderSelectionCard(
        title = "Video Download Folder",
        description = "New video downloads (.mp4/.webm) are saved to this folder. " +
            "With no folder selected they use App Storage (Movies/FrontPorch). " +
            "Downloads already made stay where they are; this only changes where new ones go.",
        currentUri = currentUri,
        onUriSelected = onUriSelected
    )
}

@Composable
fun SponsorBlockMainCard(
    onSponsorBlockChanged: (Boolean) -> Unit,
    onClickMakeAdjustments: () -> Unit
) {
    val context = LocalContext.current
    val isTv = remember(context) { context.isTvDevice() }
    val scheme = MaterialTheme.colorScheme
    val sbEnabled by SponsorBlockPreferences.isEnabled.collectAsState()

    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.padding(16.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .clickable {
                        val enabled = !sbEnabled
                        SponsorBlockPreferences.setEnabled(context, enabled)
                        onSponsorBlockChanged(enabled)
                    }
                    .then(if (isTv) Modifier.tvFocusHighlight(shape = RoundedCornerShape(8.dp)) else Modifier)
                    .padding(vertical = 4.dp, horizontal = 4.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    SettingsText(
                        text = "SponsorBlock",
                        style = MaterialTheme.typography.titleMedium,
                        color = scheme.onSurface
                    )
                    SettingsText(
                        text = "Skip or prompt on crowdsourced video segments.",
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = sbEnabled,
                    onCheckedChange = null,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = scheme.onPrimary,
                        checkedTrackColor = scheme.primary
                    )
                )
            }

            if (sbEnabled) {
                OutlinedButton(
                    onClick = onClickMakeAdjustments,
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(if (isTv) Modifier.tvFocusHighlight(shape = RoundedCornerShape(8.dp)) else Modifier)
                ) {
                    SettingsText("Make Adjustments")
                }
            }
        }
    }
}

@Composable
fun ReturnYouTubeDislikeSettingsCard(
    enabled: Boolean,
    onEnabledChanged: (Boolean) -> Unit
) {
    val context = LocalContext.current
    val isTv = remember(context) { context.isTvDevice() }
    val scheme = MaterialTheme.colorScheme

    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .clickable { onEnabledChanged(!enabled) }
                .then(if (isTv) Modifier.tvFocusHighlight(shape = RoundedCornerShape(8.dp)) else Modifier)
                .padding(16.dp)
        ) {
            Column(modifier = Modifier.weight(1f)) {
                SettingsText(
                    text = "Return YouTube Dislike",
                    style = MaterialTheme.typography.titleMedium,
                    color = scheme.onSurface
                )
                SettingsText(
                    text = "Show like/dislike counts and send votes with an anonymous RYD ID (not linked to your YouTube account).",
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant
                )
            }
            Switch(
                checked = enabled,
                onCheckedChange = null,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = scheme.onPrimary,
                    checkedTrackColor = scheme.primary
                )
            )
        }
    }
}

@Composable
fun SponsorBlockSubMenuDialog(
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val isTv = remember(context) { context.isTvDevice() }
    val scheme = MaterialTheme.colorScheme
    val behaviors by SponsorBlockPreferences.categoryBehaviors.collectAsState()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { SettingsText("SponsorBlock Adjustments") },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
            ) {
                // Quick-Set Preset Buttons
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    SponsorSkipBehavior.entries.forEach { preset ->
                        OutlinedButton(
                            onClick = { SponsorBlockPreferences.setAllCategories(context, preset) },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier
                                .weight(1f)
                                .then(if (isTv) Modifier.tvFocusHighlight(shape = RoundedCornerShape(8.dp)) else Modifier)
                        ) {
                            SettingsText(
                                text = "All: ${preset.label}",
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1
                            )
                        }
                    }
                }

                HorizontalDivider(color = scheme.outlineVariant)

                // Every category with an Auto-Skip / Disabled selector
                SponsorCategory.entries.forEach { category ->
                    val currentBehavior = behaviors[category] ?: category.defaultBehavior

                    Column(
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(10.dp)
                                    .clip(CircleShape)
                                    .background(category.badgeColor)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            SettingsText(
                                text = category.title,
                                style = MaterialTheme.typography.bodyMedium,
                                color = scheme.onSurface
                            )
                        }

                        SettingsText(
                            text = category.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.onSurfaceVariant
                        )

                        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                            SponsorSkipBehavior.entries.forEachIndexed { index, option ->
                                val selected = currentBehavior == option
                                SegmentedButton(
                                    selected = selected,
                                    onClick = {
                                        SponsorBlockPreferences.setCategoryBehavior(
                                            context = context,
                                            category = category,
                                            behavior = option
                                        )
                                    },
                                    shape = SegmentedButtonDefaults.itemShape(
                                        index = index,
                                        count = SponsorSkipBehavior.entries.size
                                    ),
                                    colors = SegmentedButtonDefaults.colors(
                                        activeContainerColor = scheme.primary,
                                        activeContentColor = scheme.onPrimary,
                                        inactiveContainerColor = scheme.surfaceContainer,
                                        inactiveContentColor = scheme.onSurfaceVariant
                                    ),
                                    icon = {}
                                ) {
                                    SettingsText(
                                        text = option.label,
                                        style = MaterialTheme.typography.labelSmall,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { SettingsText("Done") }
        }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ThemeSelectorCard(
    selectedBackground: AppBackgroundTheme,
    selectedHighlight: AppHighlightColor,
    selectedProgressBarTheme: AppProgressBarTheme,
    onBackgroundSelected: (AppBackgroundTheme) -> Unit,
    onHighlightSelected: (AppHighlightColor) -> Unit,
    onProgressBarThemeSelected: (AppProgressBarTheme) -> Unit
) {
    val context = LocalContext.current
    val isTv = remember(context) { context.isTvDevice() }
    val scheme = MaterialTheme.colorScheme
    Surface(
        color = scheme.surfaceVariant,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.padding(14.dp)
        ) {
            SettingsText(
                text = "Appearance & Theme",
                style = MaterialTheme.typography.titleMedium
            )

            SettingsText(
                text = "Background",
                style = MaterialTheme.typography.labelMedium
            )

            AppBackgroundTheme.entries.forEach { theme ->
                val isSelected = theme == selectedBackground
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { onBackgroundSelected(theme) }
                        .then(if (isTv) Modifier.tvFocusHighlight(shape = RoundedCornerShape(10.dp)) else Modifier)
                        .padding(vertical = 6.dp, horizontal = 4.dp)
                ) {
                    RadioButton(
                        selected = isSelected,
                        onClick = null,
                        colors = RadioButtonDefaults.colors(
                            selectedColor = selectedHighlight.color,
                            unselectedColor = scheme.onSurfaceVariant
                        )
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        SettingsText(
                            text = theme.label,
                            style = MaterialTheme.typography.bodyLarge
                        )
                        SettingsText(
                            text = theme.subtitle,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }

            HorizontalDivider(color = scheme.outlineVariant)

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.fillMaxWidth()
            ) {
                SettingsText(
                    text = "Highlight color",
                    style = MaterialTheme.typography.labelMedium,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(2.dp))
                SettingsText(
                    text = "Used for buttons, toggles, and selected controls",
                    style = MaterialTheme.typography.bodySmall,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(8.dp))

                if (isTv) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        AppHighlightColor.entries.chunked(6).forEach { rowColors ->
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                rowColors.forEach { highlight ->
                                    val isSelected = highlight == selectedHighlight
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                        modifier = Modifier
                                            .width(62.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                            .clickable { onHighlightSelected(highlight) }
                                            .then(Modifier.tvFocusHighlight(shape = RoundedCornerShape(10.dp)))
                                            .padding(vertical = 4.dp, horizontal = 2.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(26.dp)
                                                .clip(CircleShape)
                                                .background(if (isSelected) scheme.onSurface else Color.Transparent)
                                                .padding(3.dp)
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxSize()
                                                    .clip(CircleShape)
                                                    .background(highlight.color)
                                            )
                                        }
                                        SettingsText(
                                            text = highlight.label,
                                            style = MaterialTheme.typography.labelSmall,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            textAlign = TextAlign.Center
                                        )
                                    }
                                }
                            }
                        }
                    }
                } else {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        AppHighlightColor.entries.forEach { highlight ->
                            val isSelected = highlight == selectedHighlight
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier
                                    .width(76.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { onHighlightSelected(highlight) }
                                    .then(if (isTv) Modifier.tvFocusHighlight(shape = RoundedCornerShape(10.dp)) else Modifier)
                                    .padding(vertical = 6.dp, horizontal = 2.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(30.dp)
                                        .clip(CircleShape)
                                        .background(if (isSelected) scheme.onSurface else Color.Transparent)
                                        .padding(3.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .clip(CircleShape)
                                            .background(highlight.color)
                                    )
                                }
                                SettingsText(
                                    text = highlight.label,
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                    }
                }
            }

            if (!isTv) {
                HorizontalDivider(color = scheme.outlineVariant)

                SettingsText(
                    text = "Progress bar theme",
                    style = MaterialTheme.typography.labelMedium
                )
                SettingsText(
                    text = "Choose between animated wavy lines or gyro water wave progress",
                    style = MaterialTheme.typography.bodySmall
                )

                AppProgressBarTheme.entries.forEach { barTheme ->
                    val isSelected = barTheme == selectedProgressBarTheme
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { onProgressBarThemeSelected(barTheme) }
                            .then(if (isTv) Modifier.tvFocusHighlight(shape = RoundedCornerShape(10.dp)) else Modifier)
                            .padding(vertical = 6.dp, horizontal = 4.dp)
                    ) {
                        RadioButton(
                            selected = isSelected,
                            onClick = null,
                            colors = RadioButtonDefaults.colors(
                                selectedColor = selectedHighlight.color,
                                unselectedColor = scheme.onSurfaceVariant
                            )
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            SettingsText(
                                text = barTheme.label,
                                style = MaterialTheme.typography.bodyLarge
                            )
                            SettingsText(
                                text = barTheme.description,
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun NewPipeImportSettingsSection(
    subscriptions: List<SubscriptionEntity>,
    highlightColor: AppHighlightColor,
    onImportUri: suspend (Uri) -> Result<ImportCounts>,
    onNavigateToChannels: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var showTakeoutInstructions by remember { mutableStateOf(false) }

    val filePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            val displayName = uri.lastPathSegment.orEmpty()
            scope.launch {
                runCatching {
                    val db = FrontPorchDatabase.getDatabase(context)
                    val feedGenerator = SubscriptionFeedGenerator(context)
                    val subscriptionRepo = SubscriptionRepository(db.subscriptionsDao(), feedGenerator)
                    val count = context.contentResolver.openInputStream(uri)?.use { stream ->
                        subscriptionRepo.importSubscriptions(displayName, stream)
                    } ?: 0
                    "Imported $count YouTube channels."
                }.onSuccess { msg ->
                    statusMessage = msg
                }.onFailure { err ->
                    statusMessage = "Import failed: ${err.message}"
                }
            }
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                runCatching {
                    val json = SubscriptionExporter.toNewPipeJson(subscriptions)
                    context.contentResolver.openOutputStream(uri)?.use { output ->
                        output.write(json.toByteArray(Charsets.UTF_8))
                    } ?: error("Unable to open file for writing")
                }.onSuccess {
                    statusMessage = "Exported ${subscriptions.size} channels."
                }.onFailure { err ->
                    statusMessage = "Export failed: ${err.message}"
                }
            }
        }
    }

    fun regenerateOpml() {
        scope.launch {
            val result = runCatching {
                kotlinx.coroutines.withContext(Dispatchers.IO) {
                    val db = FrontPorchDatabase.getDatabase(context)
                    val feedGenerator = SubscriptionFeedGenerator(context)
                    val allChannels = db.subscriptionsDao().getAllOnce().map { ChannelSyncMeta(it.channelId, it.name) }
                    feedGenerator.updateOnDeviceOpmlFeed(
                        channels = allChannels,
                        notifyUser = true
                    )
                }
            }
            result.onSuccess {
                statusMessage = "OPML regenerated."
            }.onFailure { err ->
                statusMessage = "OPML regenerate failed: ${err.message}"
            }
        }
    }

    val isTv = remember(context) { context.isTvDevice() }

    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    SettingsText(
                        text = "Subscriptions",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    SettingsText(
                        text = "${subscriptions.size} channels imported",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                TextButton(
                    onClick = { showTakeoutInstructions = true },
                    modifier = if (isTv) Modifier.tvFocusHighlight(shape = RoundedCornerShape(8.dp)) else Modifier
                ) {
                    SettingsText(
                        text = "Google Takeout",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
            Spacer(modifier = Modifier.height(12.dp))

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                OutlinedButton(
                    onClick = {
                        filePickerLauncher.launch(
                            arrayOf(
                                "application/json",
                                "text/csv",
                                "text/comma-separated-values",
                                "text/plain",
                                "application/zip",
                                "*/*"
                            )
                        )
                    },
                    modifier = Modifier.weight(1f).then(if (isTv) Modifier.tvFocusHighlight(shape = RoundedCornerShape(8.dp)) else Modifier)
                ) {
                    SettingsText(
                        text = "Import Subscriptions",
                        modifier = Modifier.fillMaxWidth(),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center
                    )
                }

                OutlinedButton(
                    onClick = { exportLauncher.launch("frontporch_subscriptions.json") },
                    modifier = Modifier.weight(1f).then(if (isTv) Modifier.tvFocusHighlight(shape = RoundedCornerShape(8.dp)) else Modifier)
                ) {
                    SettingsText(
                        text = "Export Subscriptions",
                        modifier = Modifier.fillMaxWidth(),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                OutlinedButton(
                    onClick = onNavigateToChannels,
                    modifier = Modifier.weight(1f).then(if (isTv) Modifier.tvFocusHighlight(shape = RoundedCornerShape(8.dp)) else Modifier)
                ) {
                    SettingsText(
                        text = "Manage Channels",
                        modifier = Modifier.fillMaxWidth(),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center
                    )
                }

                OutlinedButton(
                    onClick = { regenerateOpml() },
                    modifier = Modifier.weight(1f).then(if (isTv) Modifier.tvFocusHighlight(shape = RoundedCornerShape(8.dp)) else Modifier)
                ) {
                    SettingsText(
                        text = "Regenerate OPML",
                        modifier = Modifier.fillMaxWidth(),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center
                    )
                }
            }

            if (statusMessage != null) {
                Spacer(modifier = Modifier.height(8.dp))
                SettingsText(
                    text = statusMessage!!,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
    }

    if (showTakeoutInstructions) {
        AlertDialog(
            onDismissRequest = { showTakeoutInstructions = false },
            title = { Text("Google Takeout instructions") },
            text = {
                Column {
                    SettingsText(
                        text = "1. Open the Google Takeout link using the button below.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    SettingsText(
                        text = "2. Click \"All YouTube data included\" to expand the list of data to export.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    SettingsText(
                        text = "3. Only select \"subscriptions\" and/or \"playlists\". Deselect everything else, then create your export. Both will be imported.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showTakeoutInstructions = false
                        val intent = Intent(
                            Intent.ACTION_VIEW,
                            Uri.parse("https://takeout.google.com/settings/takeout/custom/youtube")
                        ).apply {
                            flags = Intent.FLAG_ACTIVITY_NEW_TASK
                        }
                        val ctx = context as android.content.Context
                        ctx.startActivity(intent)
                    }
                ) {
                    Text("Open link")
                }
            },
            dismissButton = {
                TextButton(onClick = { showTakeoutInstructions = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
fun FullBackupSettingsSection(
    userSettings: UserSettings,
    highlightColor: AppHighlightColor,
    playlistStore: PlaylistStore
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var statusMessage by remember { mutableStateOf<String?>(null) }
    val db = FrontPorchDatabase.getDatabase(context)
    val subscriptionDao = db.subscriptionsDao()

    val exportFullLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                runCatching {
                    val json = FrontPorchBackupManager.exportBackup(context, db, subscriptionDao, playlistStore)
                    context.contentResolver.openOutputStream(uri, "rwt")?.use { output ->
                        output.write(json.toByteArray(Charsets.UTF_8))
                        output.flush()
                    } ?: context.contentResolver.openOutputStream(uri)?.use { output ->
                        output.write(json.toByteArray(Charsets.UTF_8))
                        output.flush()
                    } ?: error("Unable to open backup file for writing")
                }.onSuccess {
                    statusMessage = "Full backup exported successfully."
                }.onFailure { err ->
                    statusMessage = "Backup export failed: ${err.message}"
                }
            }
        }
    }

    val importFullLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                runCatching {
                    context.contentResolver.openInputStream(uri)?.use { stream ->
                        FrontPorchBackupManager.importBackupFromStream(context, db, subscriptionDao, playlistStore, stream).getOrThrow()
                    } ?: error("Unable to read backup file")
                }.onSuccess { summary ->
                    statusMessage = "Restored: ${summary.channelsImported} channels, ${summary.podcastsImported} podcasts, ${summary.playlistsImported} playlists, ${summary.historyEntriesImported} watch history items, ${summary.algorithmEntriesImported} shorts seed/block algorithm entries."
                }.onFailure { err ->
                    statusMessage = "Backup import failed: ${err.message}"
                }
            }
        }
    }

    val isTv = remember(context) { context.isTvDevice() }

    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            SettingsText(
                text = "Full App Backup & Restore",
                style = MaterialTheme.typography.titleMedium
            )
            Spacer(modifier = Modifier.height(4.dp))
            SettingsText(
                text = "Backup or restore system settings, playlists, subscribed channels, and your YouTube Shorts recommendation profile.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(12.dp))

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                OutlinedButton(
                    onClick = { importFullLauncher.launch(arrayOf("application/json", "*/*")) },
                    modifier = Modifier.weight(1f).then(if (isTv) Modifier.tvFocusHighlight(shape = RoundedCornerShape(8.dp)) else Modifier)
                ) {
                    SettingsText(
                        text = "Import Backup",
                        modifier = Modifier.fillMaxWidth(),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center
                    )
                }

                OutlinedButton(
                    onClick = { exportFullLauncher.launch("frontporch_full_backup.json") },
                    modifier = Modifier.weight(1f).then(if (isTv) Modifier.tvFocusHighlight(shape = RoundedCornerShape(8.dp)) else Modifier)
                ) {
                    SettingsText(
                        text = "Export Backup",
                        modifier = Modifier.fillMaxWidth(),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
    }

    if (statusMessage != null) {
        Spacer(modifier = Modifier.height(8.dp))
        SettingsText(
            text = statusMessage!!,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary
        )
    }
}

@Composable
fun PlaybackFallbackSettingsCard() {
    val context = LocalContext.current
    val app = context.applicationContext as? io.tehred5pade.frontporch.FrontPorchApp
    val scope = rememberCoroutineScope()
    var versions by remember { mutableStateOf(InnertubeVersions.currentMap()) }
    var lastCheckedMs by remember { mutableLongStateOf(InnertubeVersions.lastScrapeMs) }
    var checking by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }

    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            SettingsText(
                text = "Playback Fallbacks",
                style = MaterialTheme.typography.titleMedium
            )
            Spacer(modifier = Modifier.height(4.dp))
            SettingsText(
                text = "If videos fail to load with bot-detection errors, refresh the Innertube client versions used by the built-in playback fallbacks (Shorts, long videos, downloads, music and metadata).",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(12.dp))
            SettingsText(
                text = versions.entries.joinToString("\n") { "${it.key} ${it.value}" },
                style = MaterialTheme.typography.bodySmall
            )
            Spacer(modifier = Modifier.height(4.dp))
            SettingsText(
                text = if (lastCheckedMs > 0L) {
                    "Last checked: " + SimpleDateFormat("MMM d, yyyy HH:mm", Locale.US).format(Date(lastCheckedMs))
                } else {
                    "Not checked yet — built-in versions are used until the first check."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(12.dp))
            Button(
                onClick = {
                    if (checking || app == null) return@Button
                    checking = true
                    statusMessage = null
                    scope.launch {
                        val result = InnertubeVersions.checkForUpdates(context, app.apiHttpClient, force = true)
                        checking = false
                        result.onSuccess { summary ->
                            versions = summary.current
                            lastCheckedMs = summary.lastScrapeMs
                            statusMessage = if (summary.changed.isEmpty()) {
                                "Already up to date."
                            } else {
                                "Updated: " + summary.changed.entries.joinToString(", ") { entry ->
                                    "${entry.key.uppercase(Locale.US)} → ${entry.value}"
                                }
                            }
                        }.onFailure { err ->
                            statusMessage = "Check failed: ${err.message ?: "network error"}"
                        }
                    }
                },
                enabled = !checking
            ) {
                SettingsText(if (checking) "Checking…" else "Check for updated fallbacks")
            }
            statusMessage?.let { message ->
                Spacer(modifier = Modifier.height(12.dp))
                SettingsText(
                    text = message,
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ShortsFeedbackManagementDialog(
    userSettings: UserSettings,
    recommendationDao: RecommendationDao?,
    onDeleteFeedback: (String) -> Unit,
    onDeleteMultipleFeedback: (Set<String>) -> Unit,
    onUnblockChannel: (String) -> Unit = {},
    onDismiss: () -> Unit
) {
    var selectedFilter by remember { mutableStateOf("ALL") }
    var selectedVideoIds by remember { mutableStateOf(setOf<String>()) }
    var searchQuery by remember { mutableStateOf("") }
    var statusMessage by remember { mutableStateOf<String?>(null) }

    val roomFeedbackList by (recommendationDao?.observeAllFeedback()
        ?.collectAsState(initial = emptyList())
        ?: remember { mutableStateOf(emptyList()) })
    val blockedChannels by (recommendationDao?.observeBlockedChannels()
        ?.collectAsState(initial = emptyList())
        ?: remember { mutableStateOf(emptyList()) })

    val feedbackItems = remember(roomFeedbackList, userSettings.likedShortIds, userSettings.dislikedShortIds) {
        val roomMap = roomFeedbackList.associateBy { it.videoId }
        val list = roomFeedbackList.toMutableList()

        userSettings.likedShortIds.forEach { id ->
            if (!roomMap.containsKey(id)) {
                list.add(
                    ShortFeedbackEntity(
                        videoId = id,
                        channelId = "",
                        channelName = "",
                        title = "Short ($id)",
                        tags = "",
                        feedbackType = "LIKE",
                        timestamp = 0L
                    )
                )
            }
        }
        userSettings.dislikedShortIds.forEach { id ->
            if (!roomMap.containsKey(id)) {
                list.add(
                    ShortFeedbackEntity(
                        videoId = id,
                        channelId = "",
                        channelName = "",
                        title = "Short ($id)",
                        tags = "",
                        feedbackType = "DISLIKE",
                        timestamp = 0L
                    )
                )
            }
        }
        list.sortedByDescending { it.timestamp }
    }

    val filteredItems = remember(feedbackItems, selectedFilter, searchQuery) {
        feedbackItems.filter { item ->
            val matchesFilter = when (selectedFilter) {
                "LIKE" -> item.feedbackType == "LIKE"
                "DISLIKE" -> item.feedbackType == "DISLIKE"
                else -> true
            }
            val matchesSearch = if (searchQuery.isBlank()) true else {
                item.title.contains(searchQuery, ignoreCase = true) ||
                    item.channelName.contains(searchQuery, ignoreCase = true) ||
                    item.videoId.contains(searchQuery, ignoreCase = true)
            }
            matchesFilter && matchesSearch
        }
    }

    val filteredBlockedChannels = remember(blockedChannels, searchQuery) {
        if (searchQuery.isBlank()) blockedChannels
        else blockedChannels.filter { ch ->
            ch.channelName.contains(searchQuery, ignoreCase = true) ||
                ch.channelId.contains(searchQuery, ignoreCase = true)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Close")
            }
        },
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "Manage Shorts Likes & Dislikes",
                    style = MaterialTheme.typography.titleLarge
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 480.dp)
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    FilterChip(
                        selected = selectedFilter == "ALL",
                        onClick = { selectedFilter = "ALL" },
                        label = { Text("All (${feedbackItems.size})") }
                    )
                    FilterChip(
                        selected = selectedFilter == "LIKE",
                        onClick = { selectedFilter = "LIKE" },
                        label = { Text("Liked (${feedbackItems.count { it.feedbackType == "LIKE" }})") }
                    )
                    FilterChip(
                        selected = selectedFilter == "DISLIKE",
                        onClick = { selectedFilter = "DISLIKE" },
                        label = { Text("Disliked (${feedbackItems.count { it.feedbackType == "DISLIKE" }})") }
                    )
                    FilterChip(
                        selected = selectedFilter == "BLOCKED",
                        onClick = { selectedFilter = "BLOCKED" },
                        label = { Text("Blocked (${blockedChannels.size})") }
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))

                if (feedbackItems.isNotEmpty() || blockedChannels.isNotEmpty()) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = { Text("Search by title or channel...") },
                        singleLine = true,
                        leadingIcon = { Icon(imageVector = Icons.Default.Search, contentDescription = null) },
                        trailingIcon = {
                            if (searchQuery.isNotEmpty()) {
                                IconButton(onClick = { searchQuery = "" }) {
                                    Icon(imageVector = Icons.Default.Close, contentDescription = "Clear search")
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )

                    Spacer(modifier = Modifier.height(8.dp))
                }

                if (selectedFilter != "BLOCKED" && filteredItems.isNotEmpty()) {
                    Row(
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        val allSelected = selectedVideoIds.size == filteredItems.size && filteredItems.isNotEmpty()
                        TextButton(
                            onClick = {
                                selectedVideoIds = if (allSelected) {
                                    emptySet()
                                } else {
                                    filteredItems.mapTo(HashSet()) { it.videoId }
                                }
                            }
                        ) {
                            Text(if (allSelected) "Deselect All" else "Select All")
                        }

                        if (selectedVideoIds.isNotEmpty()) {
                            Button(
                                onClick = {
                                    onDeleteMultipleFeedback(selectedVideoIds)
                                    statusMessage = "Deleted ${selectedVideoIds.size} Short feedback entry(s)."
                                    selectedVideoIds = emptySet()
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.error,
                                    contentColor = MaterialTheme.colorScheme.onError
                                )
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Delete,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Delete (${selectedVideoIds.size})")
                            }
                        }
                    }
                }

                if (statusMessage != null) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = statusMessage!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                Spacer(modifier = Modifier.height(4.dp))

                if (selectedFilter == "BLOCKED") {
                    if (filteredBlockedChannels.isEmpty()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(160.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = if (searchQuery.isNotBlank()) "No matching blocked channels" else "No blocked channels",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    } else {
                        LazyColumn(
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                        ) {
                            items(filteredBlockedChannels, key = { it.channelId }) { ch ->
                                Surface(
                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = ch.channelName.ifBlank { ch.channelId },
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.Medium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            if (ch.channelName.isNotBlank() && ch.channelName != ch.channelId) {
                                                Text(
                                                    text = ch.channelId,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                        TextButton(
                                            onClick = {
                                                onUnblockChannel(ch.channelId)
                                                statusMessage = "Unblocked \"${ch.channelName.ifBlank { ch.channelId }}\""
                                            }
                                        ) {
                                            Text("Unblock")
                                        }
                                    }
                                }
                            }
                        }
                    }
                } else if (filteredItems.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(160.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (searchQuery.isNotBlank()) "No matching Shorts found" else "No liked or disliked Shorts found",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    ) {
                        items(filteredItems, key = { it.videoId }) { item ->
                            val isChecked = selectedVideoIds.contains(item.videoId)
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        selectedVideoIds = if (isChecked) {
                                            selectedVideoIds - item.videoId
                                        } else {
                                            selectedVideoIds + item.videoId
                                        }
                                    }
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                                ) {
                                    Checkbox(
                                        checked = isChecked,
                                        onCheckedChange = { checked ->
                                            selectedVideoIds = if (checked) {
                                                selectedVideoIds + item.videoId
                                            } else {
                                                selectedVideoIds - item.videoId
                                            }
                                        }
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = item.title.ifBlank { "Short ${item.videoId}" },
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (item.channelName.isNotBlank()) {
                                            Text(
                                                text = item.channelName,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                    Spacer(modifier = Modifier.width(6.dp))

                                    val isLiked = item.feedbackType == "LIKE"
                                    Surface(
                                        color = if (isLiked) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.errorContainer,
                                        shape = RoundedCornerShape(12.dp)
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Favorite,
                                                contentDescription = null,
                                                tint = if (isLiked) Color(0xFFFA243C) else MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(14.dp)
                                            )
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text(
                                                text = if (isLiked) "Liked" else "Disliked",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = if (isLiked) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onErrorContainer
                                            )
                                        }
                                    }

                                    Spacer(modifier = Modifier.width(4.dp))

                                    IconButton(
                                        onClick = {
                                            onDeleteFeedback(item.videoId)
                                            selectedVideoIds = selectedVideoIds - item.videoId
                                            statusMessage = "Deleted feedback for \"${item.title.ifBlank { item.videoId }}\""
                                        }
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Delete,
                                            contentDescription = "Delete",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        dismissButton = null
    )
}

@Composable
fun TabBarSettingsCard(
    enabledTabs: Set<String>,
    onEnabledTabsChanged: (Set<String>) -> Unit
) {
    val context = LocalContext.current
    val isTv = remember(context) { context.isTvDevice() }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            SettingsText(
                text = "Tab Bar Sections",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
            )
            SettingsText(
                text = "Show or hide sections on the bottom navigation bar.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            val configurableTabs = buildList {
                add(AppTab.SUBSCRIPTIONS to "Subscriptions")
                add(AppTab.TRENDING to "Trending")
                if (!isTv) add(AppTab.DOWNLOADS to "Video Downloads")
                if (!isTv) add(AppTab.SHORTS to "Shorts")
                add(AppTab.SEARCH to "Search")
                add(AppTab.MUSIC to "Music")
                if (!isTv) add(AppTab.MUSIC_DOWNLOADS to "Music Downloads")
                add(AppTab.PODCASTS to "Podcasts")
            }

            configurableTabs.forEach { (tab, label) ->
                val isEnabled = enabledTabs.contains(tab.name)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable {
                            val updated = enabledTabs.toMutableSet()
                            if (!isEnabled) {
                                updated.add(tab.name)
                            } else {
                                updated.remove(tab.name)
                            }
                            // Settings must always remain available.
                            updated.add(AppTab.SETTINGS.name)
                            onEnabledTabsChanged(updated)
                        }
                        .then(if (isTv) Modifier.tvFocusHighlight(shape = RoundedCornerShape(8.dp)) else Modifier)
                        .padding(vertical = 4.dp, horizontal = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    SettingsText(text = label, style = MaterialTheme.typography.bodyMedium)
                    Switch(
                        checked = isEnabled,
                        onCheckedChange = null
                    )
                }
            }
        }
    }
}

@Composable
fun GeminiSettingsCard(
    apiKey: String?,
    usageCount: Int,
    onApiKeyChanged: (String) -> Unit
) {
    val uriHandler = androidx.compose.ui.platform.LocalUriHandler.current
    var textInput by remember(apiKey) { mutableStateOf(apiKey ?: "") }
    val context = LocalContext.current
    val isTv = remember(context) { context.isTvDevice() }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            SettingsText(
                text = "AI Radio",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
            )
            SettingsText(
                text = "Note: This is optional and only used for the AI radio station. Likes/dislikes are sent as taste signals to pick similar songs.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable {
                        runCatching { uriHandler.openUri("https://aistudio.google.com/app/apikey") }
                    }
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SettingsText(
                    text = "Get a Gemini API Key (aistudio.google.com)",
                    style = MaterialTheme.typography.bodyMedium.copy(
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold
                    )
                )
            }

            OutlinedTextField(
                value = textInput,
                onValueChange = { newVal ->
                    textInput = newVal
                    onApiKeyChanged(newVal)
                },
                label = { Text("Gemini API Key") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            val maxLimit = 500
            val progress = (usageCount.toFloat() / maxLimit.toFloat()).coerceIn(0f, 1f)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    SettingsText(
                        text = "API Key Usage (In-App)",
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium)
                    )
                    SettingsText(
                        text = "$usageCount / $maxLimit requests today (500 RPD limit)",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(4.dp))
                )
                SettingsText(
                    text = "Note: This progress bar tracks usage generated by this app for this API key against the 500 RPD limit. It does not show actual total usage of all other keys or usage of this key outside of this app.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

private data class AudioLanguageOption(val code: String, val label: String)

private val AudioLanguageOptions = listOf(
    AudioLanguageOption("auto", "Default / Original Track"),
    AudioLanguageOption("en", "English"),
    AudioLanguageOption("es", "Spanish (Español)"),
    AudioLanguageOption("fr", "French (Français)"),
    AudioLanguageOption("de", "German (Deutsch)"),
    AudioLanguageOption("ja", "Japanese (日本語)"),
    AudioLanguageOption("pt", "Portuguese (Português)"),
    AudioLanguageOption("it", "Italian (Italiano)"),
    AudioLanguageOption("ru", "Russian (Русский)"),
    AudioLanguageOption("ko", "Korean (한국어)"),
    AudioLanguageOption("hi", "Hindi (हिंदी)"),
    AudioLanguageOption("zh", "Chinese (中文)"),
    AudioLanguageOption("ar", "Arabic (العربية)"),
    AudioLanguageOption("bn", "Bengali (বাংলা)"),
    AudioLanguageOption("id", "Indonesian (Bahasa Indonesia)"),
    AudioLanguageOption("mr", "Marathi (मराठी)"),
    AudioLanguageOption("pa", "Punjabi (ਪੰਜਾਬੀ)"),
    AudioLanguageOption("pl", "Polish (Polski)"),
    AudioLanguageOption("ta", "Tamil (தமிழ்)"),
    AudioLanguageOption("te", "Telugu (తెలుగు)"),
    AudioLanguageOption("th", "Thai (ไทย)"),
    AudioLanguageOption("tr", "Turkish (Türkçe)"),
    AudioLanguageOption("vi", "Vietnamese (Tiếng Việt)")
)

@Composable
private fun AudioLanguageSettingsCard(
    selectedLanguage: String,
    onLanguageSelected: (String) -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }

    val currentLabel = AudioLanguageOptions.firstOrNull {
        it.code.equals(selectedLanguage, ignoreCase = true)
    }?.label ?: AudioLanguageOptions.first().label

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant
        )
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            SettingsText(
                text = "Audio Language Selection",
                style = MaterialTheme.typography.titleMedium
            )
            Spacer(modifier = Modifier.height(4.dp))
            SettingsText(
                text = "Select your preferred audio language for YouTube videos, Shorts, and downloaded videos. If unavailable on a video, the default original audio track is used. Note: YouTube Music tracks will always use their default original audio.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(12.dp))

            Box(modifier = Modifier.fillMaxWidth()) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .tvFocusHighlight(shape = RoundedCornerShape(8.dp))
                        .clickable { menuExpanded = true }
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        SettingsText(
                            text = currentLabel,
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium)
                        )
                        Icon(
                            Icons.Default.ArrowDropDown,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 44.dp)
                        .zIndex(2f)
                ) {
                    InlineMenu(expanded = menuExpanded, onDismiss = { menuExpanded = false }) {
                        AudioLanguageOptions.forEach { option ->
                            DropdownMenuItem(
                                text = {
                                    SettingsText(
                                        text = option.label,
                                        style = MaterialTheme.typography.bodyMedium,
                                        modifier = Modifier.padding(start = 4.dp, end = 8.dp)
                                    )
                                },
                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                                onClick = {
                                    onLanguageSelected(option.code)
                                    menuExpanded = false
                                },
                                modifier = Modifier.tvFocusHighlight(shape = RoundedCornerShape(4.dp)),
                                trailingIcon = {
                                    if (selectedLanguage.equals(option.code, ignoreCase = true)) {
                                        Icon(Icons.Default.Check, contentDescription = null)
                                    }
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AutoDeleteDownloadsSettingsCard(
    autoDeleteEnabled: Boolean,
    onAutoDeleteChanged: (Boolean) -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                SettingsText(
                    text = "Auto-Delete Video Downloads After Watching Video",
                    style = MaterialTheme.typography.titleMedium
                )
                Spacer(modifier = Modifier.height(4.dp))
                SettingsText(
                    text = "Automatically removes video after viewing 90% or more of video when closing video or continuing playlist.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = autoDeleteEnabled,
                onCheckedChange = onAutoDeleteChanged
            )
        }
    }
}
