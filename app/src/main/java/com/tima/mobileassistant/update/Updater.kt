package com.tima.mobileassistant.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.annotation.StringRes
import androidx.core.content.edit
import com.tima.mobileassistant.BuildConfig
import com.tima.mobileassistant.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data class UpToDate(val latestTag: String?) : UpdateState
    data class Available(val release: ReleaseInfo) : UpdateState
    /** [progress] 0..1, or null when the size is unknown. */
    data class Downloading(val release: ReleaseInfo, val progress: Float?) : UpdateState
    /** Android shows its own "Update this app?" screen, [confirm], and replaces the app when accepted. */
    data class Installing(val release: ReleaseInfo, val confirm: Intent? = null) : UpdateState
    /** The user must allow this app to install apps (Android setting), then it carries on. */
    data class NeedsInstallPermission(val release: ReleaseInfo) : UpdateState
    /** [message] may take [detail] as its %1$s. */
    data class Failed(@param:StringRes val message: Int, val detail: String = "", val release: ReleaseInfo? = null) : UpdateState
}

/** True when there is something to act on, not just the outcome of a check. */
val UpdateState.isActionable: Boolean
    get() = this is UpdateState.Available || this is UpdateState.Downloading || this is UpdateState.Installing ||
        this is UpdateState.NeedsInstallPermission || (this is UpdateState.Failed && release != null)

/**
 * Checks GitHub releases of [BuildConfig.UPDATE_REPO] for a newer version, downloads its APK
 * and hands it to Android's package installer. Android itself verifies that the new APK is
 * signed with the same key as the installed app, so only genuine releases can update it.
 */
class Updater private constructor(private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val prefs = context.getSharedPreferences("app_update", Context.MODE_PRIVATE)
    private var job: Job? = null

    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    private val _autoCheck = MutableStateFlow(prefs.getBoolean(KEY_AUTO, true))
    /** The user's "Check automatically" switch. */
    val autoCheck: StateFlow<Boolean> = _autoCheck.asStateFlow()

    fun setAutoCheck(on: Boolean) {
        _autoCheck.value = on
        prefs.edit { putBoolean(KEY_AUTO, on) }
    }

    /** The start-up check: at most one answer from GitHub a day, and only if switched on. */
    fun checkIfDue() {
        val since = System.currentTimeMillis() - prefs.getLong(KEY_LAST, 0L)
        if (_autoCheck.value && since !in 0 until DAY_MS) check()
    }

    fun check() {
        if (job?.isActive == true) return
        job = scope.launch {
            _state.value = UpdateState.Checking
            _state.value = try {
                val release = Releases.parseLatest(withContext(Dispatchers.IO) { latestReleaseJson() })
                val newer = release != null && Releases.isNewer(release, BuildConfig.VERSION_CODE)
                // A waiting update is looked up again at the next start. Allowing installs in Android's
                // settings restarts the app, and the card must still be there afterwards.
                prefs.edit { if (newer) remove(KEY_LAST) else putLong(KEY_LAST, System.currentTimeMillis()) }
                if (release != null && newer) UpdateState.Available(release) else UpdateState.UpToDate(release?.tag)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "check failed", e)
                UpdateState.Failed(R.string.update_check_failed)
            }
        }
    }

    fun downloadAndInstall(release: ReleaseInfo) {
        if (job?.isActive == true) return
        if (!canInstall()) {
            _state.value = UpdateState.NeedsInstallPermission(release)
            return
        }
        job = scope.launch {
            _state.value = UpdateState.Downloading(release, 0f)
            try {
                withContext(Dispatchers.IO) {
                    val apk = download(release)
                    _state.value = UpdateState.Installing(release)
                    install(apk)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "update failed", e)
                _state.value = UpdateState.Failed(R.string.update_failed, e.message ?: e.javaClass.simpleName, release)
            }
        }
    }

    fun canInstall(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O || context.packageManager.canRequestPackageInstalls()

    /** The Android screen where the user allows this app to install its updates. */
    fun installPermissionIntent(): Intent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))

    /** Back from that screen: carry on if the permission was granted. */
    fun resumeAfterPermission() {
        (state.value as? UpdateState.NeedsInstallPermission)?.let { if (canInstall()) downloadAndInstall(it.release) }
    }

    /** Kept too, because Android blocks the screen when the user has left the app, and Home hides it. */
    internal fun onConfirmationNeeded(confirm: Intent) {
        (state.value as? UpdateState.Installing)?.let { _state.value = it.copy(confirm = confirm) }
    }

    /** Called by [InstallResultReceiver] with the installer's result. */
    internal fun onInstallResult(status: Int, message: String?) {
        val release = (state.value as? UpdateState.Installing)?.release
        _state.value = when (status) {
            PackageInstaller.STATUS_SUCCESS -> return // the process is replaced by the new version
            PackageInstaller.STATUS_FAILURE_ABORTED -> release?.let { UpdateState.Available(it) } ?: UpdateState.Idle
            PackageInstaller.STATUS_FAILURE_CONFLICT, PackageInstaller.STATUS_FAILURE_INCOMPATIBLE ->
                UpdateState.Failed(R.string.update_signature_conflict, release = release)
            else -> UpdateState.Failed(R.string.update_install_failed, message ?: "status $status", release)
        }
    }

    private suspend fun download(release: ReleaseInfo): File {
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() } // only ever keep one downloaded APK
        val target = File(dir, "update-${release.versionCode}.apk")
        val part = File(dir, target.name + ".part")
        val conn = Http.open(release.apkUrl)
        try {
            if (conn.responseCode != HttpURLConnection.HTTP_OK) throw IOException("HTTP ${conn.responseCode}")
            val total = conn.contentLengthLong.takeIf { it > 0 } ?: release.apkSize.takeIf { it > 0 }
            conn.inputStream.use { input ->
                part.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    var done = 0L
                    var lastPct = -1
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        val pct = total?.let { (done * 100 / it).toInt() } ?: -1
                        if (pct != lastPct) {
                            lastPct = pct
                            _state.value = UpdateState.Downloading(release, total?.let { done.toFloat() / it })
                        }
                    }
                    if (total != null && done != total) throw IOException("Download incomplete ($done of $total bytes)")
                }
            }
        } finally {
            conn.disconnect()
        }
        if (!part.renameTo(target)) throw IOException("Could not save the download")
        return target
    }

    private fun install(apk: File) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
        }
        val sessionId = installer.createSession(params)
        try {
            commit(installer.openSession(sessionId), sessionId, apk)
        } catch (e: Exception) {
            installer.abandonSession(sessionId) // otherwise the half-written copy stays on the phone
            throw e
        }
    }

    private fun commit(opened: PackageInstaller.Session, sessionId: Int, apk: File) {
        opened.use { session ->
            apk.inputStream().use { input ->
                session.openWrite("base.apk", 0, apk.length()).use { out ->
                    input.copyTo(out)
                    session.fsync(out)
                }
            }
            // Mutable, because the installer adds the result to the intent.
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
            val intent = Intent(context, InstallResultReceiver::class.java).setPackage(context.packageName)
            session.commit(PendingIntent.getBroadcast(context, sessionId, intent, flags).intentSender)
        }
    }

    private fun latestReleaseJson(): String {
        val conn = Http.open(LATEST_URL)
        try {
            conn.setRequestProperty("Accept", "application/vnd.github+json")
            return when (val code = conn.responseCode) {
                HttpURLConnection.HTTP_OK -> conn.inputStream.use { it.readBytes().decodeToString() }
                HttpURLConnection.HTTP_NOT_FOUND -> "{}" // no release published yet
                else -> throw IOException("GitHub answered HTTP $code")
            }
        } finally {
            conn.disconnect()
        }
    }

    companion object {
        private const val TAG = "Updater"
        private const val KEY_AUTO = "auto_check"
        private const val KEY_LAST = "last_check"
        private const val DAY_MS = 24 * 60 * 60 * 1000L
        private const val LATEST_URL = "https://api.github.com/repos/${BuildConfig.UPDATE_REPO}/releases/latest"

        @Volatile private var instance: Updater? = null

        /** One per process, so a download survives leaving the screen. */
        fun get(context: Context): Updater = instance ?: synchronized(this) {
            instance ?: Updater(context.applicationContext).also { instance = it }
        }
    }
}

internal object Http {
    fun open(url: String): HttpURLConnection {
        require(url.startsWith("https://")) { "Refusing a non-HTTPS URL" }
        return (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            instanceFollowRedirects = true // GitHub redirects downloads to its CDN (HTTPS → HTTPS)
            setRequestProperty("User-Agent", "TimaMobileAssistant-Android/${BuildConfig.VERSION_NAME}")
        }
    }
}

/** Receives the package installer's result and asks the user to confirm when Android needs it. */
class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            @Suppress("DEPRECATION")
            val confirm = if (Build.VERSION.SDK_INT >= 33) {
                intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
            } else {
                intent.getParcelableExtra(Intent.EXTRA_INTENT)
            }
            confirm?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)?.let {
                Updater.get(context).onConfirmationNeeded(it)
                context.startActivity(it)
            }
            return
        }
        Updater.get(context).onInstallResult(status, intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE))
    }
}
