package com.ailegr.trackermap.ui.screens

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ailegr.trackermap.core.insight.PlanKind
import com.ailegr.trackermap.ui.components.ActionButton
import com.ailegr.trackermap.ui.components.Dot
import com.ailegr.trackermap.ui.components.GlassCard
import com.ailegr.trackermap.ui.components.KeyValue
import com.ailegr.trackermap.ui.components.Pill
import com.ailegr.trackermap.ui.model.SettingsState
import com.ailegr.trackermap.ui.model.SystemScreen
import com.ailegr.trackermap.ui.model.UiActions
import com.ailegr.trackermap.ui.theme.Palette

/**
 * Three short steps after the first screens, so the numbers are right from day one: the SIM,
 * the data plan, and keeping the app alive in the background. Every step can be skipped, and
 * Settings can run it again.
 */
@Composable
fun SetupScreen(s: SettingsState, actions: UiActions) {
    var step by rememberSaveable { mutableIntStateOf(0) }
    fun set(f: (SettingsState) -> SettingsState) = actions.updateSettings(f)
    val askPhone = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { actions.phoneAccessChanged() }
    val askNotify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { actions.screenResumed() }

    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 24.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Setup ${step + 1} of 3", color = Palette.Muted, fontSize = 13.sp)
            Spacer(Modifier.weight(1f))
            Text("Skip setup", color = Palette.Muted, fontSize = 14.sp, modifier = Modifier.clickable { actions.finishSetup() }.padding(8.dp))
        }
        AnimatedContent(step, label = "setup", modifier = Modifier.weight(1f)) { p ->
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                when (p) {
                    0 -> {
                        Title("Your phone company")
                        Body("Tracker Map counts mobile data apart from Wi-Fi, hotspots and roaming. This is what your SIM says:")
                        GlassCard(Modifier.fillMaxWidth().padding(top = 14.dp)) {
                            KeyValue("Phone company", s.carrier.ifBlank { "No SIM found" })
                            KeyValue("Country", s.simCountry.ifBlank { "Unknown" })
                            KeyValue("Money shown in", s.currency)
                        }
                        Body("Does your plan give you unlimited data on 5G? Some do (Jio and Airtel in India, for example). Data used on 5G is then shown on its own and not counted against your limit.")
                        Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Pill("Yes, unlimited 5G", s.unlimited5g) {
                                set { it.copy(unlimited5g = true) }
                                if (!s.phoneAccess) askPhone.launch(Manifest.permission.READ_PHONE_STATE)
                            }
                            Pill("No or not sure", !s.unlimited5g) { set { it.copy(unlimited5g = false) } }
                        }
                        if (s.unlimited5g && !s.phoneAccess) {
                            Body("Allow phone access so Tracker Map can tell 5G from 4G. It reads only the network type, never calls or numbers.")
                            ActionButton("Allow phone access", modifier = Modifier.padding(top = 8.dp)) { askPhone.launch(Manifest.permission.READ_PHONE_STATE) }
                        }
                    }
                    1 -> {
                        Title("Your data plan")
                        Body("So Tracker Map can show what your data costs and warn you before you run out. If you don't know your plan, it just shows how much you use.")
                        Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Pill("Per day", s.planKind == PlanKind.PER_DAY) { set { it.copy(planKind = PlanKind.PER_DAY) } }
                            Pill("Per month", s.planKind == PlanKind.PER_MONTH) { set { it.copy(planKind = PlanKind.PER_MONTH) } }
                        }
                        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Pill("Unlimited", s.planKind == PlanKind.UNLIMITED) { set { it.copy(planKind = PlanKind.UNLIMITED) } }
                            Pill("Not sure", false) { set { it.copy(planKind = PlanKind.UNLIMITED) }; step = 2 }
                        }
                        when (s.planKind) {
                            PlanKind.PER_DAY -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                NumberField("GB a day", s.planGbPerDay, Modifier.weight(1f), min = 0.1) { v -> set { it.copy(planGbPerDay = v) } }
                                NumberField("Days the pack lasts", s.planDays.toDouble(), Modifier.weight(1f), min = 1.0, whole = true) { v -> set { it.copy(planDays = v.toInt()) } }
                            }
                            PlanKind.PER_MONTH -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                NumberField("GB a month", s.planGbPerMonth, Modifier.weight(1f), min = 0.1) { v -> set { it.copy(planGbPerMonth = v) } }
                                NumberField("Starts again on day", s.planResetDay.toDouble(), Modifier.weight(1f), min = 1.0, max = 28.0, whole = true) { v -> set { it.copy(planResetDay = v.toInt()) } }
                            }
                            PlanKind.UNLIMITED -> Body("No plan warnings. You'll still see how much each app uses.")
                        }
                        if (s.planKind != PlanKind.UNLIMITED) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            NumberField(if (s.planKind == PlanKind.PER_DAY) "Price of the pack" else "Price a month", s.planRupees, Modifier.weight(2f), min = 0.0) { v -> set { it.copy(planRupees = v) } }
                            TextSetting("Currency", s.currency, Modifier.weight(1f)) { v -> set { it.copy(currency = v) } }
                        }
                        Body("You can change this any time in Settings.")
                    }
                    else -> {
                        Title("Keep it running")
                        Body("Android may stop apps in the background to save battery. Then Tracker Map misses what apps do at night, which is when it matters most.")
                        GlassCard(Modifier.fillMaxWidth().padding(top = 14.dp)) {
                            Status("Runs without battery limits", s.batteryExempt)
                            if (!s.batteryExempt) ActionButton("Allow", modifier = Modifier.padding(top = 6.dp, bottom = 6.dp)) { actions.requestBatteryExemption() }
                            Status("Notifications", s.notificationsAllowed)
                            if (!s.notificationsAllowed) ActionButton("Allow notifications", modifier = Modifier.padding(top = 6.dp)) {
                                if (Build.VERSION.SDK_INT >= 33) askNotify.launch(Manifest.permission.POST_NOTIFICATIONS)
                                else actions.openSystemSettings(SystemScreen.NOTIFICATIONS)
                            }
                        }
                        Body("In the app's own settings page, also set Battery to Unrestricted (or turn on Allow background usage).")
                        ActionButton("Open app settings", Palette.Muted, modifier = Modifier.padding(top = 8.dp)) { actions.openSystemSettings(SystemScreen.APP_DETAILS) }
                        MakerSteps(s, actions)
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { for (i in 0..2) Dot(if (i == step) Palette.Cyan else Palette.Faint, 7.dp) }
            Spacer(Modifier.weight(1f))
            if (step > 0) ActionButton("Back", Palette.Muted, modifier = Modifier.padding(end = 8.dp)) { step-- }
            if (step < 2) ActionButton("Next", filled = true) { step++ }
            else ActionButton("Done", filled = true) { actions.finishSetup() }
        }
    }
}

@Composable
private fun Title(t: String) =
    Text(t, color = Palette.Text, fontSize = 26.sp, fontWeight = FontWeight.SemiBold, lineHeight = 32.sp, modifier = Modifier.padding(top = 16.dp))

@Composable
private fun Body(t: String) =
    Text(t, color = Palette.Muted, fontSize = 15.sp, lineHeight = 22.sp, modifier = Modifier.padding(top = 12.dp))

@Composable
private fun Status(what: String, ok: Boolean) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Dot(if (ok) Palette.Cyan else Palette.Amber, 8.dp)
        Text(what, color = Palette.Text, fontSize = 14.sp, modifier = Modifier.padding(start = 10.dp).weight(1f))
        Text(if (ok) "Yes" else "Not yet", color = if (ok) Palette.Cyan else Palette.Amber, fontSize = 13.sp)
    }
}
