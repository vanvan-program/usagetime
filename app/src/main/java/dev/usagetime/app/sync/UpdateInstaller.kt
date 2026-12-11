package dev.usagetime.app.sync

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import dev.usagetime.app.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

internal sealed interface InstallResult {
    data object Started : InstallResult
    data object NeedsPermission : InstallResult
    data class Rejected(val message: String) : InstallResult
    data class Failed(val message: String) : InstallResult
}

/** Hands a downloaded APK to the system package installer. */
internal object UpdateInstaller {
    internal const val MIME_APK = "application/vnd.android.package-archive"
    private const val AUTHORITY_SUFFIX = ".fileprovider"

    fun canInstallPackages(context: Context): Boolean =
        context.packageManager.canRequestPackageInstalls()

    fun unknownSourcesSettingsIntent(context: Context): Intent =
        Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            "package:${context.packageName}".toUri()
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    suspend fun installAsync(context: Context, file: File): InstallResult {
        if (!canInstallPackages(context)) return InstallResult.NeedsPermission
        val rejected = withContext(Dispatchers.IO) { validateApk(context.applicationContext, file) }
        if (rejected != null) return rejected
        return launchInstaller(context, file)
    }

    fun install(context: Context, file: File): InstallResult {
        if (!canInstallPackages(context)) return InstallResult.NeedsPermission
        validateApk(context, file)?.let { return it }
        return launchInstaller(context, file)
    }

    @Suppress("DEPRECATION")
    private fun validateApk(context: Context, file: File): InstallResult.Rejected? {
        if (!file.isFile || file.length() <= 0L) return InstallResult.Rejected("安装包文件不存在，请重新下载")

        val pm = context.packageManager
        val flags = PackageManager.GET_SIGNING_CERTIFICATES
        val archive = try {
            pm.getPackageArchiveInfo(file.absolutePath, flags)
        } catch (_: RuntimeException) {
            null
        } ?: return InstallResult.Rejected("安装包格式无效，请重新下载")
        if (archive.packageName != context.packageName) {
            return InstallResult.Rejected("安装包不是用时记，已拒绝安装")
        }
        if (archive.longVersionCode <= BuildConfig.VERSION_CODE.toLong()) {
            return InstallResult.Rejected("安装包版本不高于当前版本，已拒绝安装")
        }

        val installed = try {
            pm.getPackageInfo(context.packageName, flags).signingInfo
        } catch (_: Exception) {
            null
        }
        val current = installed?.apkContentsSigners?.toSet().orEmpty()
        val signing = archive.signingInfo
        val incoming = signing?.apkContentsSigners?.toSet().orEmpty()
        val authorizedRotation = current.size == 1 && incoming.size == 1 &&
            signing?.signingCertificateHistory.orEmpty().contains(current.single())
        if (current.isEmpty() || incoming.isEmpty() || (current != incoming && !authorizedRotation)) {
            return InstallResult.Rejected("安装包签名与当前用时记不匹配，请重新下载")
        }
        return null
    }

    private fun launchInstaller(context: Context, file: File): InstallResult = try {
        val uri = FileProvider.getUriForFile(context, context.packageName + AUTHORITY_SUFFIX, file)
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, MIME_APK)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        InstallResult.Started
    } catch (_: ActivityNotFoundException) {
        InstallResult.Failed("未找到系统安装程序")
    } catch (error: Exception) {
        InstallResult.Failed(error.message?.takeIf { it.isNotBlank() } ?: "无法启动系统安装程序")
    }
}
