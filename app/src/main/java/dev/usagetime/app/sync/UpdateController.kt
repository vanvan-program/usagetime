package dev.usagetime.app.sync

import android.content.Context
import dev.usagetime.app.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

internal data class UpdateSession(
    val checking: Boolean = false,
    val status: String = "手动查询最新正式版本",
    val release: AppUpdateInfo? = null,
    val showRelease: Boolean = false,
    val download: UpdateDownloadState = UpdateDownloadState.Idle,
)

/** User-initiated checks and downloads survive navigation within the current process. */
internal object UpdateController {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mutable = MutableStateFlow(UpdateSession())
    val state = mutable.asStateFlow()
    private var downloadJob: Job? = null

    fun check(mode: UpdateSourceMode) {
        if (mutable.value.checking || downloadJob?.isActive == true) return
        mutable.value = UpdateSession(checking = true)
        scope.launch {
            var sourceLabel = mode.label
            try {
                val result = UpdateService.checkLatest(BuildConfig.VERSION_NAME, mode, onSource = { source ->
                    sourceLabel = source.label
                    mutable.update { it.copy(status = "正在通过 ${source.label} 检查…") }
                })
                val release = (result as? UpdateCheckResult.UpdateAvailable)?.release
                val summary = when (result) {
                    is UpdateCheckResult.UpdateAvailable -> "发现新版本 ${result.release.tagName}"
                    is UpdateCheckResult.UpToDate -> if (AppUpdateChecker.isNewerVersion(BuildConfig.VERSION_NAME, result.latestVersion))
                        "最新发布 v${result.latestVersion}，低于当前版本" else "已是最新版本 v${result.latestVersion}"
                    UpdateCheckResult.NoReleaseYet -> "仓库暂未发布正式版本"
                }
                mutable.value = UpdateSession(status = "$summary · $sourceLabel", release = release, showRelease = release != null)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                mutable.value = UpdateSession(status = "$sourceLabel · ${AppUpdateChecker.friendlyErrorMessage(error)}")
            }
        }
    }

    fun dismissPrompt() = mutable.update { it.copy(showRelease = false) }

    fun clearDownload() {
        downloadJob?.cancel()
        downloadJob = null
        mutable.update { it.copy(download = UpdateDownloadState.Idle) }
    }

    fun start(context: Context, release: AppUpdateInfo, mode: UpdateSourceMode) {
        if (mutable.value.checking || downloadJob?.isActive == true) return
        val app = context.applicationContext
        val preparing = UpdateDownloadState.Running(DownloadProgress(0, release.apkSizeBytes), "准备中", 1, 1)
        mutable.update { it.copy(release = release, download = preparing) }
        lateinit var currentJob: Job
        currentJob = scope.launch {
            try {
                ApkDownloader.download(app, release, mode) { next ->
                    mutable.update { if (isActive && downloadJob === currentJob) it.copy(download = next) else it }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (!isActive || downloadJob !== currentJob) return@launch
                mutable.update {
                    if (it.download is UpdateDownloadState.Failed) it
                    else it.copy(download = UpdateDownloadState.Failed(ApkDownloader.friendlyError(error)))
                }
            }
        }
        downloadJob = currentJob
    }
}
