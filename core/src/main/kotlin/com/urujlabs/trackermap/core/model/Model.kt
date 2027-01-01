package com.urujlabs.trackermap.core.model

/**
 * How the phone was online when a connection happened. Mobile data is the one that costs money.
 * MOBILE_5G is mobile data while the phone showed 5G; many plans (Jio, Airtel and others) don't count it.
 * New values go at the end: the database stores the position.
 */
enum class NetType { WIFI, MOBILE, OTHER, NONE, MOBILE_5G,
    /** Mobile data while roaming: usually billed apart from the home plan. */
    MOBILE_ROAMING,
    /** A Wi-Fi that Android marks as metered, such as another phone's hotspot: someone's data plan pays. */
    WIFI_METERED;
    val isMobile: Boolean get() = this == MOBILE || this == MOBILE_5G || this == MOBILE_ROAMING
    val isWifi: Boolean get() = this == WIFI || this == WIFI_METERED
}

/** Permissions we care about because they expose personal data. Stored as short keys. */
object Perm {
    const val CONTACTS = "contacts"
    const val SMS = "sms"
    const val CALL_LOG = "call_log"
    const val PHOTOS = "photos"
    const val LOCATION = "location"
    const val MICROPHONE = "microphone"
    const val CAMERA = "camera"
    const val PHONE = "phone"
    const val FILES = "files"
    const val ACCOUNTS = "accounts"
    const val NOTIFICATIONS_READ = "notification_access"
    const val ACCESSIBILITY = "accessibility"
    const val DEVICE_ADMIN = "device_admin"
    const val USAGE = "usage_access"

    /** The ones loan-shark and spy apps go after. */
    val PERSONAL = setOf(CONTACTS, SMS, CALL_LOG, PHOTOS, FILES, LOCATION, MICROPHONE, ACCOUNTS)

    fun label(p: String) = when (p) {
        CONTACTS -> "Contacts"; SMS -> "SMS"; CALL_LOG -> "Call log"; PHOTOS -> "Photos"; LOCATION -> "Location"
        MICROPHONE -> "Microphone"; CAMERA -> "Camera"; PHONE -> "Phone"; FILES -> "Files"; ACCOUNTS -> "Accounts"
        NOTIFICATIONS_READ -> "Notification access"; ACCESSIBILITY -> "Accessibility"; DEVICE_ADMIN -> "Device admin"
        USAGE -> "Usage access"; else -> p
    }
}

/** An installed app as the phone reports it. */
data class AppInfo(
    val uid: Int,
    val packageName: String,
    val label: String,
    val versionCode: Long,
    val versionName: String,
    val firstInstallMs: Long,
    val lastUpdateMs: Long,
    val isSystem: Boolean,
    /** Granted personal-data permissions and special access, as [Perm] keys. */
    val permissions: Set<String> = emptySet(),
    /** No icon in the app drawer: common for spy apps. */
    val hiddenFromLauncher: Boolean = false,
    val installer: String? = null,
    /** SHA-1 of the signing certificate, hex upper case. */
    val certSha1: String? = null,
)

/** One connection, after we know who made it and where it went. */
data class Flow(
    val id: Long,
    val uid: Int,
    val packageName: String?,
    val startMs: Long,
    val endMs: Long,
    val host: String?,
    val ip: String,
    val port: Int,
    val protocol: Int,
    val countryCode: String?,
    val asn: Int,
    val owner: String,
    val companyId: String?,
    val category: String?,
    val isTracker: Boolean,
    val bytesUp: Long,
    val bytesDown: Long,
    val screenOn: Boolean,
    val net: NetType,
    val blocked: Boolean,
    val randomName: Boolean = false,
    val stalkerware: Boolean = false,
) {
    val bytes get() = bytesUp + bytesDown
    /** The name we show: the host, or the bare IP when the app hid its name. */
    val label get() = host ?: ip
    /**
     * Opened but never said which server it wants or sent a byte: the slower half of an app trying IPv6 and IPv4 at once.
     * Not counted anywhere. Same test as Db.COUNTED.
     */
    val neverUsed get() = host == null && bytesUp == 0L && !blocked
    /** Multicast or broadcast to devices on the local network: no company, no country, never a tracker. */
    val isLocalNetwork get() = category == com.urujlabs.trackermap.core.intel.LocalNet.CATEGORY
}

/** A version of an app and when we first saw it. */
data class AppVersion(val packageName: String, val versionCode: Long, val versionName: String, val sinceMs: Long)

enum class Severity { INFO, NOTICE, WARNING, DANGER }

enum class AlertKind {
    NEW_TRACKERS_AFTER_UPDATE,
    LOAN_APP_PATTERN,
    UPLOAD_BURST,
    PERMISSION_THEN_UPLOAD,
    NIGHT_ACTIVITY,
    STALKERWARE_KNOWN,
    STALKERWARE_SIGNS,
    KNOWN_BAD_SERVER,
    RANDOM_DOMAIN,
    UNUSUAL_VOLUME,
    DATA_BUDGET,
    NEW_APP_QUARANTINED,
    FIRST_CONTACT,
}

enum class AlertAction { BLOCK_APP, BLOCK_COMPANY, QUARANTINE, IGNORE, OPEN_APP_DETAIL, UNINSTALL, OPEN_SETTINGS }

/**
 * Something worth telling the person. [title] and [body] are plain sentences, ready to show.
 * [key] is stable for the same finding so we don't alert twice.
 */
data class Alert(
    val key: String,
    val kind: AlertKind,
    val severity: Severity,
    val atMs: Long,
    val packageName: String?,
    val title: String,
    val body: String,
    val actions: List<AlertAction> = emptyList(),
    val companyId: String? = null,
)
