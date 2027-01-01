package com.urujlabs.trackermap.core

import com.urujlabs.trackermap.core.engine.Verdict
import com.urujlabs.trackermap.core.insight.Baseline
import com.urujlabs.trackermap.core.insight.Budgets
import com.urujlabs.trackermap.core.insight.Bursts
import com.urujlabs.trackermap.core.insight.CrowdReport
import com.urujlabs.trackermap.core.insight.FirstContacts
import com.urujlabs.trackermap.core.insight.Format
import com.urujlabs.trackermap.core.insight.NightTimeline
import com.urujlabs.trackermap.core.insight.PermissionGrant
import com.urujlabs.trackermap.core.insight.Plan
import com.urujlabs.trackermap.core.insight.PlanKind
import com.urujlabs.trackermap.core.insight.ReceiptBuilder
import com.urujlabs.trackermap.core.insight.SafetyRules
import com.urujlabs.trackermap.core.insight.Scores
import com.urujlabs.trackermap.core.insight.StalkerwareScan
import com.urujlabs.trackermap.core.insight.UpdateDiff
import com.urujlabs.trackermap.core.intel.StalkerwareDb
import com.urujlabs.trackermap.core.model.AlertKind
import com.urujlabs.trackermap.core.model.AppInfo
import com.urujlabs.trackermap.core.model.AppVersion
import com.urujlabs.trackermap.core.model.Flow
import com.urujlabs.trackermap.core.model.NetType
import com.urujlabs.trackermap.core.model.Perm
import com.urujlabs.trackermap.core.model.Severity
import com.urujlabs.trackermap.core.rules.BlockingLevel
import com.urujlabs.trackermap.core.rules.Context
import com.urujlabs.trackermap.core.rules.Rule
import com.urujlabs.trackermap.core.rules.RuleBook
import com.urujlabs.trackermap.core.rules.Target
import com.urujlabs.trackermap.core.rules.When
import com.urujlabs.trackermap.core.util.PcapWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.StringReader
import java.time.LocalDate
import java.time.ZoneId

class InsightsTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val day0 = LocalDate.of(2026, 12, 1).atStartOfDay(zone).toInstant().toEpochMilli()
    private val H = 3_600_000L
    private val D = 24 * H
    private var nextId = 1L

    private fun flow(
        pkg: String, at: Long, host: String, up: Long = 1000, down: Long = 5000, tracker: Boolean = false,
        owner: String = host.substringAfter('.'), company: String? = if (tracker) owner else null, cc: String? = "US",
        screenOn: Boolean = true, net: NetType = NetType.WIFI, random: Boolean = false, blocked: Boolean = false,
    ) = Flow(
        nextId++, 10001, pkg, at, at + 2000, host, "93.184.216.34", 443, 6, cc, 15169, owner, company,
        if (tracker) "advertising" else null, tracker, up, down, screenOn, net, blocked, random,
    )

    private fun label(p: String) = p.substringAfterLast('.').replaceFirstChar { it.uppercase() }
    private fun country(c: String?) = when (c) { "SG" -> "Singapore"; "US" -> "United States"; else -> c ?: "?" }

    @Test fun updateAddsTrackers() {
        val pkg = "com.example.game"
        val flows = (0 until 10).map { flow(pkg, day0 + it * D, "api.game.com") } +
            (0 until 10).map { flow(pkg, day0 + it * D + H, "x.doubleclick.net", tracker = true, owner = "Google") } +
            listOf(
                flow(pkg, day0 + 10 * D + 2 * H, "graph.facebook.com", tracker = true, owner = "Meta"),
                flow(pkg, day0 + 10 * D + 3 * H, "sdk.appsflyer.com", tracker = true, owner = "AppsFlyer"),
                flow(pkg, day0 + 10 * D + 4 * H, "x.doubleclick.net", tracker = true, owner = "Google"),
            )
        val versions = listOf(AppVersion(pkg, 1, "1.0", day0 - D), AppVersion(pkg, 2, "1.1", day0 + 10 * D))
        val changes = UpdateDiff.compute(versions, flows)
        assertEquals(1, changes.size)
        assertEquals(listOf("AppsFlyer", "Meta"), changes[0].newTrackerCompanies)
        val alert = UpdateDiff.alert(changes[0], "Game")!!
        assertEquals("Game added 2 trackers in its update", alert.title)
        assertTrue(alert.body.contains("AppsFlyer, Meta"))
    }

    @Test fun nightTimeline() {
        val pkg = "com.spy.thing"
        val night = day0 + 2 * H + 30 * 60_000 // 2:30 AM IST
        val flows = listOf(
            flow(pkg, night, "up.spy.net", up = 3_000_000, screenOn = false),
            flow(pkg, night + 60_000, "up.spy.net", up = 2_000_000, screenOn = false),
            flow("com.app.chat", day0 + 14 * H, "chat.app.com", up = 50_000),
        )
        val r = NightTimeline.build(flows, day0, zone)
        assertEquals(5_000_000L + 10_000, r.hours[2].screenOffBytes)
        assertEquals(1, r.quietHourApps.size)
        val alerts = NightTimeline.alerts(r, ::label)
        assertEquals(1, alerts.size)
        assertEquals("Thing sent 5.0 MB while you slept", alerts[0].title)
    }

    @Test fun loanAppPattern() {
        val now = day0 + 3 * D
        val app = AppInfo(10050, "com.quick.cashloan", "QuickCash", 3, "1.2", now - 2 * D, now - 2 * D, false,
            setOf(Perm.CONTACTS, Perm.SMS, Perm.LOCATION))
        val flows = listOf(
            flow(app.packageName, now - 60_000, "upload.qc-api.com", up = 2_400_000, down = 20_000, cc = "SG"),
            flow(app.packageName, now - 50_000, "upload.qc-api.com", up = 600_000, down = 5_000, cc = "SG"),
        )
        val bursts = Bursts.find(flows)
        assertEquals(1, bursts.size)
        val alerts = SafetyRules.loanAppAlerts(listOf(app), bursts, now, ::country)
        assertEquals(1, alerts.size)
        assertEquals(Severity.DANGER, alerts[0].severity)
        assertEquals("QuickCash uploaded 3.0 MB to an unknown server in Singapore", alerts[0].title)
        assertTrue(alerts[0].body.contains("Contacts, SMS"))
        // Same burst from an app installed a year ago is not the loan pattern.
        val old = app.copy(firstInstallMs = now - 365 * D)
        assertTrue(SafetyRules.loanAppAlerts(listOf(old), bursts, now, ::country).isEmpty())
    }

    @Test fun permissionThenUpload() {
        val pkg = "com.photo.edit"
        val grant = PermissionGrant(pkg, Perm.PHOTOS, day0 + H)
        val flows = listOf(flow(pkg, day0 + H + 3 * 60_000, "cdn.photoedit.io", up = 800_000))
        val a = SafetyRules.permissionThenUpload(listOf(grant), flows, ::label)
        assertEquals(1, a.size)
        assertEquals(AlertKind.PERMISSION_THEN_UPLOAD, a[0].kind)
        assertTrue(a[0].title.contains("right after you allowed Photos"))
    }

    @Test fun stalkerwareScan() {
        val db = StalkerwareDb.load(StringReader("P\tcom.spy.known\tTheSpy\tstalkerware\nS\tAABBCC\tTheSpy\tstalkerware\n").buffered())
        val now = day0
        val apps = listOf(
            AppInfo(1, "com.spy.known", "System Service", 1, "1", 0, 0, false),
            AppInfo(2, "com.hidden.thing", "Sync", 1, "1", 0, 0, false, setOf(Perm.ACCESSIBILITY, Perm.DEVICE_ADMIN), hiddenFromLauncher = true),
            AppInfo(3, "com.signed.bad", "Battery", 1, "1", 0, 0, false, certSha1 = "AA:BB:CC"),
            AppInfo(4, "com.normal.app", "Notes", 1, "1", 0, 0, false, setOf(Perm.PHOTOS), installer = "com.android.vending"),
        )
        val r = StalkerwareScan.run(apps, db, emptyList(), now)
        assertEquals("Spyware found on this phone", r.headline)
        assertEquals(Severity.DANGER, r.findings.first { it.packageName == "com.spy.known" }.severity)
        assertEquals(Severity.DANGER, r.findings.first { it.packageName == "com.signed.bad" }.severity)
        assertEquals(Severity.WARNING, r.findings.first { it.packageName == "com.hidden.thing" }.severity)
        assertTrue(r.findings.none { it.packageName == "com.normal.app" })
        assertFalse(r.clean)
    }

    @Test fun baselineFirstContactsBudgetsAndScore() {
        val pkg = "com.daily.app"
        val today = day0 + 20 * D
        val flows = (1..14).map { flow(pkg, today - it * D, "api.daily.com", up = 1_000_000L + it * 10_000L) } +
            listOf(flow(pkg, today + H, "api.daily.com", up = 30_000_000, net = NetType.MOBILE))
        assertEquals(1, Baseline.unusualVolume(flows, today, ::label).size)

        val fc = FirstContacts.find(flows + flow(pkg, today + 2 * H, "new.thing.io"), setOf(FirstContacts.key(pkg, "daily.com")))
        assertEquals(listOf("thing.io"), fc.map { it.domain })

        val b = Budgets.check(mapOf(pkg to 20_000_000L), flows, today)
        assertTrue(b[0].exceeded)
        val plan = Plan(price = 299.0, gbPerDay = 2.0, days = 28)
        assertEquals(5.34, plan.pricePerGb, 0.01)
        assertTrue(Budgets.alert(b[0], ::label, plan, today, today).body.contains("₹0.16"))

        val clean = Scores.app(null, pkg, flows)
        val trackers = (0 until 20).map { i -> flow("com.ad.game", today, "t$i.ads$i.com", tracker = true, owner = "AdCo$i") }
        val dirty = Scores.app(null, "com.ad.game", trackers)
        assertTrue(clean.score > dirty.score)
        assertEquals("A", clean.grade)
        assertEquals("F", dirty.grade)
    }

    @Test fun unlimited5gIsShownButNotCounted() {
        val pkg = "com.daily.app"
        val today = day0 + 20 * D
        val flows = listOf(
            flow(pkg, today + H, "a.daily.com", up = 10_000_000, down = 20_000_000, net = NetType.MOBILE),
            flow(pkg, today + 2 * H, "b.daily.com", up = 100_000_000, down = 400_000_000, net = NetType.MOBILE_5G),
            flow(pkg, today + 3 * H, "c.daily.com", up = 1_000_000_000, net = NetType.WIFI),
        )
        val plain = Plan(price = 349.0, gbPerDay = 2.0, days = 28)
        val free = plain.copy(unlimited5g = true)
        assertTrue(NetType.MOBILE_5G.isMobile)
        assertFalse(NetType.WIFI.isMobile)
        // Without the setting, 5G is mobile data like any other.
        assertTrue(plain.counts(NetType.MOBILE_5G))
        assertFalse(plain.free(NetType.MOBILE_5G))
        assertFalse(plain.counts(NetType.WIFI))
        // With it, 5G is left out of the allowance, the rupees and the daily limits, but still shown.
        assertFalse(free.counts(NetType.MOBILE_5G))
        assertTrue(free.free(NetType.MOBILE_5G))
        assertTrue(free.counts(NetType.MOBILE))
        assertTrue(Budgets.check(mapOf(pkg to 100_000_000L), flows, today, plain)[0].exceeded)
        assertFalse(Budgets.check(mapOf(pkg to 100_000_000L), flows, today, free)[0].exceeded)
        assertEquals(30_000_000L, Budgets.check(mapOf(pkg to 100_000_000L), flows, today, free)[0].usedBytes)
        val r = ReceiptBuilder.build("1 Dec", flows, ::label, ::country, free, 90) { false }
        assertEquals(30_000_000L, r.mobileBytes)
        assertEquals(500_000_000L, r.free5gBytes)
        assertEquals(free.cost(30_000_000L), r.mobileCost, 1e-9)
        val r2 = ReceiptBuilder.build("1 Dec", flows, ::label, ::country, plain, 90) { false }
        assertEquals(530_000_000L, r2.mobileBytes)
        assertEquals(0L, r2.free5gBytes)
        // The database stores the position: new kinds of network must stay after the older values.
        assertEquals(listOf("WIFI", "MOBILE", "OTHER", "NONE", "MOBILE_5G", "MOBILE_ROAMING", "WIFI_METERED"), NetType.entries.map { it.name })
        assertFalse(plain.free(NetType.MOBILE_5G))
        assertFalse(plain.counts(NetType.WIFI))
    }

    @Test fun plansAnywhere() {
        val zone = java.time.ZoneId.of("Asia/Kolkata")
        fun ms(y: Int, m: Int, d: Int, h: Int = 12) = java.time.LocalDateTime.of(y, m, d, h, 0).atZone(zone).toInstant().toEpochMilli()
        fun day(y: Int, m: Int, d: Int) = java.time.LocalDate.of(y, m, d).atStartOfDay(zone).toInstant().toEpochMilli()

        // A monthly plan that starts again on the 15th.
        val monthly = Plan(price = 40.0, kind = PlanKind.PER_MONTH, gbPerMonth = 20.0, resetDay = 15, currency = "$")
        assertEquals(day(2026, 12, 15), monthly.periodStart(ms(2026, 12, 20), zone))
        assertEquals(day(2026, 11, 15), monthly.periodStart(ms(2026, 12, 3), zone))
        assertEquals(day(2026, 12, 15), monthly.periodStart(ms(2026, 12, 15, 0), zone))
        // Across a year, and a reset day past the 28th is held at the 28th so February works.
        assertEquals(day(2025, 12, 15), monthly.periodStart(ms(2026, 1, 2), zone))
        assertEquals(day(2027, 2, 28), monthly.copy(resetDay = 31).periodStart(ms(2027, 3, 1), zone))
        assertEquals(20_000_000_000L, monthly.ringBytes)
        assertEquals(2.0, monthly.pricePerGb, 1e-9)
        assertEquals("$2.00", monthly.money(monthly.cost(1_000_000_000)))
        assertEquals("€1,234", Format.money(1234.4, "€"))
        assertEquals("₹1,23,457", Format.money(123456.7, "₹"))

        // A daily pack starts again at midnight.
        assertEquals(day(2026, 12, 20), Plan().periodStart(ms(2026, 12, 20), zone))

        // Unlimited: no ring, no money, nothing to warn about, and limits on single apps still count.
        val unlimited = Plan(price = 50.0, kind = PlanKind.UNLIMITED)
        assertNull(unlimited.ringBytes)
        assertFalse(unlimited.showsCost)
        assertEquals(0.0, unlimited.cost(5_000_000_000), 1e-9)
        assertFalse(Plan(price = 0.0).showsCost)

        // Roaming and hotspot Wi-Fi are shown on their own and never come out of the home plan.
        val pkg = "com.a.app"
        val flows = listOf(
            flow(pkg, day0 + H, "a.com", net = NetType.MOBILE, up = 10_000_000, down = 10_000_000),
            flow(pkg, day0 + 2 * H, "a.com", net = NetType.MOBILE_ROAMING, up = 30_000_000, down = 0),
            flow(pkg, day0 + 3 * H, "a.com", net = NetType.WIFI_METERED, up = 0, down = 70_000_000),
        )
        assertFalse(Plan().counts(NetType.MOBILE_ROAMING))
        assertFalse(Plan().counts(NetType.WIFI_METERED))
        assertTrue(NetType.MOBILE_ROAMING.isMobile)
        assertTrue(NetType.WIFI_METERED.isWifi)
        val r = ReceiptBuilder.build("1 Dec", flows, ::label, ::country, Plan(), 90) { false }
        assertEquals(20_000_000L, r.mobileBytes)
        assertEquals(30_000_000L, r.roamingBytes)
        assertEquals(70_000_000L, r.hotspotWifiBytes)
        assertEquals("₹", r.money)
        assertNull(ReceiptBuilder.build("1 Dec", flows, ::label, ::country, unlimited, 90) { false }.money)
        // A per-app limit counts roaming (it costs more), but not hotspot Wi-Fi.
        assertEquals(50_000_000L, Budgets.check(mapOf(pkg to 100_000_000L), flows, day0, Plan())[0].usedBytes)
    }

    @Test fun receiptAndCrowdReport() {
        val flows = listOf(
            flow("com.a.app", day0 + H, "x.doubleclick.net", tracker = true, owner = "Google", company = "google"),
            flow("com.a.app", day0 + 2 * H, "api.a.com", owner = "A", cc = "IN", net = NetType.MOBILE, up = 500_000_000, down = 500_000_000),
            flow("com.b.app", day0 + 3 * H, "graph.facebook.com", tracker = true, owner = "Meta", company = "facebook", blocked = true),
        )
        val r = ReceiptBuilder.build("1 Dec", flows, ::label, ::country, Plan(), 72) { false }
        assertEquals(3, r.connections)
        assertEquals(2, r.trackerConnections)
        assertEquals(1, r.blocked)
        assertEquals(2, r.countries)
        assertTrue(r.asText().contains("Privacy score: 72/100"))
        assertEquals("₹5.34", Format.rupees(r.mobileCost))
        assertEquals("₹1,23,457", Format.rupees(123456.7))

        val app = AppInfo(1, "com.a.app", "A", 7, "2.0", 0, 0, false)
        val json = CrowdReport.from(app, flows.filter { it.packageName == "com.a.app" }, 1).toJson()
        assertEquals("{\"package\":\"com.a.app\",\"versionCode\":7,\"versionName\":\"2.0\",\"trackerDomains\":[\"doubleclick.net\"]," +
            "\"companies\":[\"google\"],\"upload\":\">100MB\",\"countries\":[\"IN\",\"US\"]}", json)
    }

    @Test fun rules() {
        val ctx = Context("com.game", "ads.doubleclick.net", "google", "advertising", true, onWifi = false, onMobile = true, screenOn = true)
        val full = RuleBook(
            listOf(
                Rule(1, Target.AllTrackers, When.ALWAYS),
                Rule(2, Target.Domain("ok.doubleclick.net"), When.ALWAYS, allow = true),
                Rule(3, Target.App("com.video"), When.ON_MOBILE),
                Rule(4, Target.App("com.sync"), When.SCREEN_OFF),
            ),
            BlockingLevel.FULL, quarantined = setOf("com.new"), overBudget = setOf("com.hungry"), neverBlock = setOf("com.urujlabs.trackermap"),
        )
        assertEquals(Verdict.BLOCK, full.decide(ctx).verdict)
        assertEquals("tracker blocking", full.decide(ctx).reason)
        assertEquals(Verdict.ALLOW, full.decide(ctx.copy(host = "ok.doubleclick.net")).verdict)
        assertEquals(Verdict.BLOCK, full.decide(ctx.copy(packageName = "com.video", isTracker = false)).verdict)
        assertEquals(Verdict.ALLOW, full.decide(ctx.copy(packageName = "com.video", isTracker = false, onMobile = false, onWifi = true)).verdict)
        assertEquals(Verdict.BLOCK, full.decide(ctx.copy(packageName = "com.sync", isTracker = false, screenOn = false)).verdict)
        assertEquals("quarantine", full.decide(ctx.copy(packageName = "com.new")).reason)
        assertEquals("data budget", full.decide(ctx.copy(packageName = "com.hungry", isTracker = false)).reason)
        assertEquals(Verdict.ALLOW, full.decide(ctx.copy(packageName = "com.urujlabs.trackermap")).verdict)
        // Play build: tracker rule ignored, app rules still work.
        val play = RuleBook(full.rules, BlockingLevel.APPS_ONLY)
        assertEquals(Verdict.ALLOW, play.decide(ctx).verdict)
        assertEquals(Verdict.BLOCK, play.decide(ctx.copy(packageName = "com.video")).verdict)
    }

    @Test fun pcap() {
        val out = ByteArrayOutputStream()
        PcapWriter(out).use { it.write(ByteArray(40) { 0x45 }, 0, 40, 1_700_000_000_123) }
        val b = out.toByteArray()
        assertEquals(24 + 16 + 40, b.size)
        assertEquals(0xd4.toByte(), b[0])
        assertEquals(101, b[20].toInt())
        assertEquals(40, b[32].toInt())
    }
}
