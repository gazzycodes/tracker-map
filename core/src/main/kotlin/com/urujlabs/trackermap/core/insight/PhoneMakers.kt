package com.urujlabs.trackermap.core.insight

/**
 * Phone makers add their own background limits on top of Android's, each in its own place. For each maker:
 * the extra steps a person takes so Tracker Map keeps running, and the maker's own screens to try opening.
 * Screens move between software versions, so every step also says in words where to find it.
 */
object PhoneMakers {
    enum class Maker(val label: String, val helpSlug: String?) {
        MOTOROLA("Motorola", "motorola"), LENOVO("Lenovo", "lenovo"), SAMSUNG("Samsung", "samsung"),
        XIAOMI("Xiaomi", "xiaomi"), ONEPLUS("OnePlus", "oneplus"), OPPO("Oppo", "oppo"), REALME("Realme", "realme"),
        VIVO("Vivo", "vivo"), HUAWEI("Huawei", "huawei"), HONOR("Honor", "huawei"), TRANSSION("Tecno, Infinix or itel", "tecno"),
        ASUS("Asus", "asus"), NOKIA("Nokia", "nokia"), SONY("Sony", "sony"), MEIZU("Meizu", "meizu"),
        GOOGLE("Pixel", "google"), NOTHING("Nothing", null), OTHER("", null),
    }

    /** A way to open a screen: a component (package + class), or an action. */
    data class Opener(val pkg: String? = null, val cls: String? = null, val action: String? = null, val passPackage: Boolean = false)

    /** Where to send the person when none of the maker's screens open. */
    enum class Fallback { APP_DETAILS, SETTINGS, NONE }

    data class Step(val title: String, val how: String, val openers: List<Opener>, val fallback: Fallback)

    fun detect(manufacturer: String?, brand: String?): Maker {
        val m = (manufacturer.orEmpty() + " " + brand.orEmpty()).lowercase()
        return when {
            "motorola" in m || "moto" in m -> Maker.MOTOROLA
            "lenovo" in m -> Maker.LENOVO
            "samsung" in m -> Maker.SAMSUNG
            "xiaomi" in m || "redmi" in m || "poco" in m -> Maker.XIAOMI
            "oneplus" in m -> Maker.ONEPLUS
            "realme" in m -> Maker.REALME
            "oppo" in m -> Maker.OPPO
            "vivo" in m || "iqoo" in m -> Maker.VIVO
            "honor" in m -> Maker.HONOR
            "huawei" in m -> Maker.HUAWEI
            "tecno" in m || "infinix" in m || "itel" in m || "transsion" in m -> Maker.TRANSSION
            "asus" in m -> Maker.ASUS
            "nokia" in m || "hmd" in m -> Maker.NOKIA
            "sony" in m -> Maker.SONY
            "meizu" in m -> Maker.MEIZU
            "google" in m -> Maker.GOOGLE
            "nothing" in m -> Maker.NOTHING
            else -> Maker.OTHER
        }
    }

    private const val POWER_USAGE = "android.intent.action.POWER_USAGE_SUMMARY"

    private val lockInRecents = Step(
        "Lock it in recent apps",
        "Open recent apps, press and hold Tracker Map (or tap its icon at the top) and choose Lock, so clearing recent apps leaves it alone.",
        emptyList(), Fallback.NONE,
    )

    private val colorOsAutoLaunch = listOf(
        Opener("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"),
        Opener("com.coloros.safecenter", "com.coloros.safecenter.startupapp.StartupAppListActivity"),
        Opener("com.oppo.safe", "com.oppo.safe.permission.startup.StartupAppListActivity"),
    )

    private val huaweiLaunch = listOf(
        Opener("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
        Opener("com.huawei.systemmanager", "com.huawei.systemmanager.appcontrol.activity.StartupAppControlActivity"),
        Opener("com.huawei.systemmanager", "com.huawei.systemmanager.optimize.process.ProtectActivity"),
    )

    private fun launchStep(where: String, openers: List<Opener>) = Step(
        "App launch: manage by hand, all on",
        "$where Find Tracker Map, turn off Manage automatically, then turn on Auto-launch, Secondary launch and Run in background.",
        openers, Fallback.SETTINGS,
    )

    fun steps(maker: Maker): List<Step> = when (maker) {
        Maker.MOTOROLA, Maker.LENOVO -> listOf(
            Step(
                "Background app use: Always allow",
                "In Settings, search for Background app use. Add Tracker Map with + if it isn't listed, then pick Always allow. " +
                    "This is separate from Allow background usage in App settings.",
                listOf(Opener(action = POWER_USAGE)), Fallback.SETTINGS,
            ),
        )
        Maker.SAMSUNG -> listOf(
            Step(
                "Never sleeping apps: add Tracker Map",
                "Settings > Battery > Background usage limits > Never sleeping apps, tap + and pick Tracker Map. " +
                    "Also make sure Put unused apps to sleep doesn't include it.",
                listOf(
                    Opener("com.samsung.android.lool", "com.samsung.android.sm.battery.ui.BatteryActivity"),
                    Opener("com.samsung.android.lool", "com.samsung.android.sm.ui.battery.BatteryActivity"),
                    Opener(action = POWER_USAGE),
                ),
                Fallback.SETTINGS,
            ),
        )
        Maker.XIAOMI -> listOf(
            Step(
                "Autostart: on",
                "Security app > Permissions (or Manage apps) > Autostart, and turn it on for Tracker Map.",
                listOf(
                    Opener("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
                    Opener("com.miui.securitycenter", "com.miui.permcenter.permissions.PermissionsEditorActivity", passPackage = true),
                ),
                Fallback.APP_DETAILS,
            ),
            Step(
                "Battery saver: No restrictions",
                "App settings > Battery saver (or Battery), and pick No restrictions for Tracker Map.",
                listOf(Opener("com.miui.powerkeeper", "com.miui.powerkeeper.ui.HiddenAppsConfigActivity", passPackage = true)),
                Fallback.APP_DETAILS,
            ),
            lockInRecents,
        )
        Maker.ONEPLUS -> listOf(
            Step(
                "Auto launch: on",
                "Settings > Apps > Auto launch (or App management > Auto launch), and turn it on for Tracker Map.",
                listOf(Opener("com.oneplus.security", "com.oneplus.security.chainlaunch.view.ChainLaunchAppListActivity")) + colorOsAutoLaunch,
                Fallback.SETTINGS,
            ),
            Step(
                "Battery: allow background activity",
                "App settings > Battery usage, turn on Allow background activity and, if shown, Allow auto launch.",
                emptyList(), Fallback.APP_DETAILS,
            ),
            lockInRecents,
        )
        Maker.OPPO, Maker.REALME -> listOf(
            Step(
                "Auto launch: on",
                "Settings > Apps > Auto launch (or Startup manager), and turn it on for Tracker Map.",
                colorOsAutoLaunch, Fallback.SETTINGS,
            ),
            Step(
                "Battery: allow background activity",
                "App settings > Battery usage, turn on Allow background activity, Allow foreground activity and Allow auto launch.",
                emptyList(), Fallback.APP_DETAILS,
            ),
            lockInRecents,
        )
        Maker.VIVO -> listOf(
            Step(
                "Background power use: allow",
                "Settings > Battery > Background power consumption management, and pick Allow for Tracker Map. " +
                    "On older phones: i Manager > App manager > Autostart manager.",
                listOf(
                    Opener("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"),
                    Opener("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager"),
                    Opener("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity"),
                    Opener(action = POWER_USAGE),
                ),
                Fallback.SETTINGS,
            ),
            lockInRecents,
        )
        Maker.HUAWEI -> listOf(launchStep("Settings > Battery > App launch.", huaweiLaunch), lockInRecents)
        Maker.HONOR -> listOf(
            launchStep(
                "Settings > Battery > App launch (or Apps > App launch).",
                listOf(Opener("com.hihonor.systemmanager", "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity")) + huaweiLaunch,
            ),
            lockInRecents,
        )
        Maker.TRANSSION -> listOf(
            Step(
                "Auto-start: on",
                "Phone Master > App management (or Toolbox) > Auto-start, and turn it on for Tracker Map. " +
                    "Also turn off any Power saving for it in Settings > Battery.",
                listOf(Opener("com.transsion.phonemaster", "com.cyin.himgr.autostart.AutoStartActivity")),
                Fallback.SETTINGS,
            ),
            lockInRecents,
        )
        Maker.ASUS -> listOf(
            Step(
                "Auto-start: allow",
                "Mobile Manager > Auto-start manager (or Settings > Battery > Auto-start manager), and allow Tracker Map.",
                listOf(
                    Opener("com.asus.mobilemanager", "com.asus.mobilemanager.autostart.AutoStartActivity"),
                    Opener("com.asus.mobilemanager", "com.asus.mobilemanager.entry.FunctionActivity"),
                ),
                Fallback.SETTINGS,
            ),
        )
        Maker.NOKIA -> listOf(
            Step(
                "Battery protection: leave it out",
                "Settings > Battery > Battery protection (on older phones), and leave Tracker Map out of it.",
                listOf(Opener("com.evenwell.powersaving.g3", "com.evenwell.powersaving.g3.exception.PowerSaverExceptionActivity")),
                Fallback.SETTINGS,
            ),
        )
        Maker.SONY -> listOf(
            Step(
                "STAMINA mode: add an exception",
                "Settings > Battery > STAMINA mode, and add Tracker Map to the apps that keep running, or leave STAMINA off.",
                listOf(Opener(action = POWER_USAGE)), Fallback.SETTINGS,
            ),
        )
        Maker.MEIZU -> listOf(
            Step(
                "Background management: allow",
                "Security app > Permissions > Background management, and allow Tracker Map to keep running.",
                listOf(Opener("com.meizu.safe", "com.meizu.safe.permission.SmartBGActivity")), Fallback.SETTINGS,
            ),
            lockInRecents,
        )
        Maker.GOOGLE, Maker.NOTHING, Maker.OTHER -> emptyList()
    }

    /** A page with more help for this maker's phones, kept up to date by others. */
    fun helpUrl(maker: Maker): String = "https://dontkillmyapp.com/" + (maker.helpSlug ?: "")
}
