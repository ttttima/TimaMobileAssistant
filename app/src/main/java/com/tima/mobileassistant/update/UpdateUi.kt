package com.tima.mobileassistant.update

import android.text.format.Formatter
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tima.mobileassistant.BuildConfig
import com.tima.mobileassistant.R

// Every colour, shape and text style here comes from MaterialTheme, so the update screens
// look like the rest of the app, in its light and its dark theme.

/**
 * For the app's first screen: checks once a day and draws nothing at all unless there is a new
 * version, a download in progress or a failed update.
 */
@Composable
fun UpdateBanner(modifier: Modifier = Modifier) {
    val updater = Updater.get(LocalContext.current)
    LaunchedEffect(updater) { updater.checkIfDue() }
    UpdateCard(showOutcome = false, modifier = modifier)
}

/** For the settings screen: the automatic check switch, "Check for updates", and its result. */
@Composable
fun UpdateSettings(modifier: Modifier = Modifier) {
    val updater = Updater.get(LocalContext.current)
    val auto by updater.autoCheck.collectAsStateWithLifecycle()
    Column(modifier) {
        ListItem(
            modifier = Modifier.toggleable(value = auto, role = Role.Switch, onValueChange = updater::setAutoCheck),
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            headlineContent = { Text(stringResource(R.string.update_auto)) },
            supportingContent = { Text(stringResource(R.string.update_auto_sub)) },
            trailingContent = { Switch(checked = auto, onCheckedChange = null) },
        )
        ListItem(
            modifier = Modifier.clickable { updater.check() },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            headlineContent = { Text(stringResource(R.string.update_check)) },
            supportingContent = { Text(stringResource(R.string.update_installed, BuildConfig.VERSION_NAME)) },
        )
        UpdateCard(showOutcome = true, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
    }
}

/** The updater's state as a card: something to act on, or with [showOutcome] only how a check went. */
@Composable
fun UpdateCard(showOutcome: Boolean, modifier: Modifier = Modifier) {
    val updater = Updater.get(LocalContext.current)
    val state by updater.state.collectAsStateWithLifecycle()
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { updater.resumeAfterPermission() }
    val visible = state !is UpdateState.Idle && showOutcome != state.isActionable
    // Keep drawing the last state while the card fades out.
    var shown by remember { mutableStateOf(state) }
    if (visible) shown = state
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = fadeIn() + expandVertically(),
        exit = fadeOut() + shrinkVertically(),
    ) {
        Card(
            Modifier.fillMaxWidth().animateContentSize(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        ) {
            Column(Modifier.padding(16.dp)) { UpdateCardContent(shown, updater) }
        }
    }
}

@Composable
private fun UpdateCardContent(state: UpdateState, updater: Updater) {
    val context = LocalContext.current
    when (state) {
        UpdateState.Idle -> Unit
        UpdateState.Checking -> Row(verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(12.dp))
            Text(stringResource(R.string.update_checking))
        }
        is UpdateState.UpToDate -> Text(
            if (state.latestTag == null) stringResource(R.string.update_none_found)
            else stringResource(R.string.update_latest, state.latestTag.removePrefix("v")),
            style = MaterialTheme.typography.bodyMedium,
        )
        is UpdateState.Available -> {
            NewVersion(state.release)
            Spacer(Modifier.height(12.dp))
            Button(onClick = { updater.downloadAndInstall(state.release) }) { Text(stringResource(R.string.update_now)) }
        }
        is UpdateState.Downloading -> {
            Text(stringResource(R.string.update_downloading, state.release.versionName), style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(8.dp))
            DownloadProgress(state.progress, state.release.apkSize)
        }
        is UpdateState.Installing -> {
            Text(stringResource(R.string.update_installing, state.release.versionName), style = MaterialTheme.typography.bodyMedium)
            state.confirm?.let { confirm ->
                Spacer(Modifier.height(12.dp))
                Button(onClick = { context.startActivity(confirm) }) { Text(stringResource(R.string.update_confirm)) }
            }
        }
        is UpdateState.NeedsInstallPermission -> {
            NewVersion(state.release)
            Spacer(Modifier.height(8.dp))
            val appName = remember { context.applicationInfo.loadLabel(context.packageManager).toString() }
            Text(stringResource(R.string.update_permission, appName), style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(12.dp))
            Button(onClick = { context.startActivity(updater.installPermissionIntent()) }) { Text(stringResource(R.string.update_allow)) }
        }
        is UpdateState.Failed -> {
            Text(stringResource(state.message, state.detail), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
            Spacer(Modifier.height(8.dp))
            TextButton(onClick = { state.release?.let(updater::downloadAndInstall) ?: updater.check() }) {
                Text(stringResource(R.string.update_retry))
            }
        }
    }
}

@Composable
private fun NewVersion(release: ReleaseInfo) {
    Text(stringResource(R.string.update_new_version, release.versionName), style = MaterialTheme.typography.titleMedium)
    if (release.apkSize > 0) {
        Text(stringResource(R.string.update_download_size, sizeText(release.apkSize)), style = MaterialTheme.typography.bodySmall)
    }
    if (release.notes.isNotBlank()) {
        Spacer(Modifier.height(6.dp))
        Text(release.notes, style = MaterialTheme.typography.bodySmall, maxLines = 6, overflow = TextOverflow.Ellipsis)
    }
}

/** A progress bar with "45% of 2.4 MB" under it; [progress] is null while the size is unknown. */
@Composable
internal fun DownloadProgress(progress: Float?, bytes: Long) {
    if (progress == null) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
        return
    }
    val shown by animateFloatAsState(progress, label = "download")
    LinearProgressIndicator(progress = { shown }, modifier = Modifier.fillMaxWidth())
    Spacer(Modifier.height(4.dp))
    Text(
        stringResource(R.string.update_progress, (progress * 100).toInt(), sizeText(bytes)),
        style = MaterialTheme.typography.bodySmall,
    )
}

@Composable
internal fun sizeText(bytes: Long): String = Formatter.formatShortFileSize(LocalContext.current, bytes)
