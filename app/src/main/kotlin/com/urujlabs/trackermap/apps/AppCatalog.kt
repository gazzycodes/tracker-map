package com.urujlabs.trackermap.apps

import android.Manifest
import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import android.provider.Settings
import com.urujlabs.trackermap.core.model.AppInfo
import com.urujlabs.trackermap.core.model.Perm
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/**
 * What's installed, keyed by package and by uid. Refreshed when packages change and every few
 * minutes while the VPN runs (to notice newly granted permissions).
 */
class AppCatalog(private val context: Context) {
    private val pm = context.packageManager
    @Volatile private var byPkg: Map<String, AppInfo> = emptyMap()
    private val uidToPkg = ConcurrentHashMap<Int, String>()

    val apps: Collection<AppInfo> get() = byPkg.values
    operator fun get(pkg: String?): AppInfo? = pkg?.let { byPkg[it] }

    /**
     * The package we show for a uid. Several packages can share a uid; we pick the one with a
     * launcher icon. System uids get readable stand-ins.
     */
    fun packageFor(uid: Int): String? {
        if (uid < 0) return null
        uidToPkg[uid]?.let { return it }
        val pkg = when {
            uid == Process.ROOT_UID -> SYSTEM_ROOT
            uid == Process.SYSTEM_UID -> SYSTEM_ANDROID
            uid < Process.FIRST_APPLICATION_UID -> SYSTEM_SERVICES
            else -> {
                val pkgs = pm.getPackagesForUid(uid)?.toList().orEmpty()
                pkgs.firstOrNull { byPkg[it]?.hiddenFromLauncher == false } ?: pkgs.minOrNull()
            }
        } ?: return null
        uidToPkg[uid] = pkg
        return pkg
    }

    fun label(pkg: String?): String = when (pkg) {
        null -> "Unknown app"
        SYSTEM_ANDROID -> "Android system"
        SYSTEM_ROOT -> "Android core"
        SYSTEM_SERVICES -> "System services"
        else -> byPkg[pkg]?.label ?: pkg
    }

    fun icon(pkg: String) = runCatching { pm.getApplicationIcon(pkg) }.getOrNull()

    /** Reads every installed app. Takes ~100-300 ms on a phone with a few hundred apps. */
    fun refresh(): Map<String, AppInfo> {
        val flags = PackageManager.GET_PERMISSIONS or PackageManager.GET_SIGNING_CERTIFICATES
        val infos: List<PackageInfo> = if (Build.VERSION.SDK_INT >= 33) {
            pm.getInstalledPackages(PackageManager.PackageInfoFlags.of(flags.toLong()))
        } else {
            @Suppress("DEPRECATION") pm.getInstalledPackages(flags)
        }
        val launcher = launcherPackages()
        val a11y = secureList(Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        val listeners = secureList("enabled_notification_listeners")
        val admins = runCatching {
            (context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager).activeAdmins?.map { it.packageName }?.toSet()
        }.getOrNull().orEmpty()
        val out = HashMap<String, AppInfo>(infos.size)
        for (p in infos) {
            val ai = p.applicationInfo ?: continue
            val pkg = p.packageName
            val perms = HashSet<String>()
            val req = p.requestedPermissions
            val reqFlags = p.requestedPermissionsFlags
            if (req != null && reqFlags != null) {
                for (i in req.indices) {
                    if (reqFlags[i] and PackageInfo.REQUESTED_PERMISSION_GRANTED == 0) continue
                    PERMISSION_MAP[req[i]]?.let { perms += it }
                }
            }
            if (pkg in a11y) perms += Perm.ACCESSIBILITY
            if (pkg in listeners) perms += Perm.NOTIFICATIONS_READ
            if (pkg in admins) perms += Perm.DEVICE_ADMIN
            val system = ai.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
            out[pkg] = AppInfo(
                uid = ai.uid,
                packageName = pkg,
                label = runCatching { ai.loadLabel(pm).toString() }.getOrDefault(pkg),
                versionCode = p.longVersionCode,
                versionName = p.versionName ?: "",
                firstInstallMs = p.firstInstallTime,
                lastUpdateMs = p.lastUpdateTime,
                isSystem = system,
                permissions = perms,
                hiddenFromLauncher = pkg !in launcher,
                installer = installerOf(pkg),
                certSha1 = certSha1(p),
            )
        }
        byPkg = out
        uidToPkg.clear()
        return out
    }

    private fun launcherPackages(): Set<String> {
        val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val list = if (Build.VERSION.SDK_INT >= 33) pm.queryIntentActivities(i, PackageManager.ResolveInfoFlags.of(0))
        else @Suppress("DEPRECATION") pm.queryIntentActivities(i, 0)
        return list.map { it.activityInfo.packageName }.toSet()
    }

    private fun secureList(key: String): Set<String> =
        (Settings.Secure.getString(context.contentResolver, key) ?: "")
            .split(':').mapNotNull { it.substringBefore('/').takeIf { s -> s.isNotBlank() } }.toSet()

    private fun installerOf(pkg: String): String? = runCatching {
        if (Build.VERSION.SDK_INT >= 30) pm.getInstallSourceInfo(pkg).installingPackageName
        else @Suppress("DEPRECATION") pm.getInstallerPackageName(pkg)
    }.getOrNull()

    private fun certSha1(p: PackageInfo): String? = runCatching {
        val signers = p.signingInfo?.apkContentsSigners ?: return null
        val sig = signers.firstOrNull() ?: return null
        MessageDigest.getInstance("SHA-1").digest(sig.toByteArray()).joinToString("") { "%02X".format(it) }
    }.getOrNull()

    companion object {
        const val SYSTEM_ANDROID = "android"
        const val SYSTEM_ROOT = "android.root"
        const val SYSTEM_SERVICES = "android.services"

        val PERMISSION_MAP: Map<String, String> = mapOf(
            Manifest.permission.READ_CONTACTS to Perm.CONTACTS,
            Manifest.permission.WRITE_CONTACTS to Perm.CONTACTS,
            Manifest.permission.READ_SMS to Perm.SMS,
            Manifest.permission.RECEIVE_SMS to Perm.SMS,
            Manifest.permission.READ_CALL_LOG to Perm.CALL_LOG,
            Manifest.permission.READ_EXTERNAL_STORAGE to Perm.FILES,
            "android.permission.MANAGE_EXTERNAL_STORAGE" to Perm.FILES,
            "android.permission.READ_MEDIA_IMAGES" to Perm.PHOTOS,
            "android.permission.READ_MEDIA_VIDEO" to Perm.PHOTOS,
            Manifest.permission.ACCESS_FINE_LOCATION to Perm.LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION to Perm.LOCATION,
            Manifest.permission.ACCESS_BACKGROUND_LOCATION to Perm.LOCATION,
            Manifest.permission.RECORD_AUDIO to Perm.MICROPHONE,
            Manifest.permission.CAMERA to Perm.CAMERA,
            Manifest.permission.READ_PHONE_STATE to Perm.PHONE,
            Manifest.permission.READ_PHONE_NUMBERS to Perm.PHONE,
            Manifest.permission.GET_ACCOUNTS to Perm.ACCOUNTS,
            Manifest.permission.PACKAGE_USAGE_STATS to Perm.USAGE,
        )
    }
}
