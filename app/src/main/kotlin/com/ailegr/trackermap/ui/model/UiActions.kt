package com.ailegr.trackermap.ui.model

import com.ailegr.trackermap.core.model.AlertAction

/** Everything a screen can ask for. Implemented by the view model on the phone and by fakes in previews. */
interface UiActions {
    fun toggleVpn(on: Boolean)
    fun openApp(pkg: String)
    fun closeApp()
    fun setAppSort(sort: AppSort)
    fun setShowSystemApps(show: Boolean)

    fun blockApp(pkg: String, always: Boolean, mobile: Boolean, screenOff: Boolean)
    fun blockCompany(pkg: String?, companyId: String, name: String, block: Boolean)
    fun setQuarantine(pkg: String, on: Boolean)
    fun setBudget(pkg: String, mb: Int)

    fun alertAction(key: String, action: AlertAction, pkg: String?)
    fun dismissAlert(key: String)

    fun runScan()
    fun shareReceipt()
    fun previousDay()
    fun nextDay()
    fun exportCsv()
    fun sharePcap()
    fun openSystemSettings(which: SystemScreen, pkg: String? = null)

    fun updateSettings(change: (SettingsState) -> SettingsState)
    fun clearHistory()
    fun finishOnboarding()
    fun hidePrivateDnsNote()
    fun setNightAuto(on: Boolean)
    fun setQuietHours(fromHour: Int, toHour: Int)
    /** Phone access was just allowed or refused. */
    fun phoneAccessChanged()
}

enum class SystemScreen { APP_DETAILS, PRIVATE_DNS, VPN, USAGE_ACCESS, NOTIFICATIONS, UNINSTALL }

/** No-op actions for previews and screenshots. */
open class NoActions : UiActions {
    override fun toggleVpn(on: Boolean) {}
    override fun openApp(pkg: String) {}
    override fun closeApp() {}
    override fun setAppSort(sort: AppSort) {}
    override fun setShowSystemApps(show: Boolean) {}
    override fun blockApp(pkg: String, always: Boolean, mobile: Boolean, screenOff: Boolean) {}
    override fun blockCompany(pkg: String?, companyId: String, name: String, block: Boolean) {}
    override fun setQuarantine(pkg: String, on: Boolean) {}
    override fun setBudget(pkg: String, mb: Int) {}
    override fun alertAction(key: String, action: AlertAction, pkg: String?) {}
    override fun dismissAlert(key: String) {}
    override fun runScan() {}
    override fun shareReceipt() {}
    override fun previousDay() {}
    override fun nextDay() {}
    override fun exportCsv() {}
    override fun sharePcap() {}
    override fun openSystemSettings(which: SystemScreen, pkg: String?) {}
    override fun updateSettings(change: (SettingsState) -> SettingsState) {}
    override fun clearHistory() {}
    override fun phoneAccessChanged() {}
    override fun finishOnboarding() {}
    override fun hidePrivateDnsNote() {}
    override fun setNightAuto(on: Boolean) {}
    override fun setQuietHours(fromHour: Int, toHour: Int) {}
}
