package com.urujlabs.trackermap.ui.model

import com.urujlabs.trackermap.core.model.AlertAction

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

    /** Bring back an alert that was ignored. */
    fun restoreAlert(key: String) {}
    /** Hear about this app or not; alerts still show in the app either way. */
    fun setAlertsMuted(pkg: String, muted: Boolean) {}
    /** The app came back to the front: re-read things the person may have changed in Android's settings. */
    fun screenResumed() {}
    /** The first-run setup was finished or skipped. */
    fun finishSetup() {}
    /** Show the first-run setup again, from Settings. */
    fun restartSetup() {}
    /** Ask Android to let Tracker Map keep running in the background. */
    fun requestBatteryExemption() {}
    /** Opens the phone maker's own screen for one of its background settings (or the nearest screen there is). */
    fun openMakerStep(index: Int) {}
    fun openWeb(url: String) {}
    /** Save blocks and settings to a file of the person's choosing. */
    fun exportBackup() {}
    /** Read blocks, settings, totals or connections back from files the person picks. */
    fun importBackup() {}
    /** The page that brings history in from the old app or from files. */
    fun openMove(open: Boolean) {}
    /** Files another app sent: bring them in, or not. */
    fun answerOffer(yes: Boolean) {}
    fun stopImport() {}
    fun clearMoveProblem() {}
    /** Put the card about the old app away; Settings still has the page. */
    fun hideMoveCard() {}
    fun openOldApp() {}
    /** Asks Android to remove the old app; Android asks the person. */
    fun removeOldApp() {}
    /** Search apps, companies and servers in the history. Blank clears it. */
    fun search(query: String) {}
    /** Share the week's summary as text. */
    fun shareWeek() {}
    /** Open the list behind one of the numbers on Pulse. */
    fun openToday(kind: TodayKind) {}
    fun closeToday() {}
    /** Pulse's numbers for today, a week, a month, a year or everything so far. */
    fun setPeriod(period: com.urujlabs.trackermap.core.insight.Period) {}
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
