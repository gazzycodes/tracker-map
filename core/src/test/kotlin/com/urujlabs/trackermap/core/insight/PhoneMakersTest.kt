package com.urujlabs.trackermap.core.insight

import com.urujlabs.trackermap.core.insight.PhoneMakers.Maker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneMakersTest {
    @Test fun detectsMakersFromWhatPhonesReport() {
        val cases = mapOf(
            ("motorola" to "motorola") to Maker.MOTOROLA, ("LENOVO" to "Lenovo") to Maker.LENOVO,
            ("samsung" to "samsung") to Maker.SAMSUNG, ("Xiaomi" to "Redmi") to Maker.XIAOMI, ("Xiaomi" to "POCO") to Maker.XIAOMI,
            ("OnePlus" to "OnePlus") to Maker.ONEPLUS, ("OPPO" to "OPPO") to Maker.OPPO, ("realme" to "realme") to Maker.REALME,
            ("vivo" to "iQOO") to Maker.VIVO, ("HUAWEI" to "HUAWEI") to Maker.HUAWEI, ("HONOR" to "HONOR") to Maker.HONOR,
            ("TECNO MOBILE LIMITED" to "TECNO") to Maker.TRANSSION, ("INFINIX MOBILITY LIMITED" to "Infinix") to Maker.TRANSSION,
            ("asus" to "asus") to Maker.ASUS, ("HMD Global" to "Nokia") to Maker.NOKIA, ("Sony" to "Sony") to Maker.SONY,
            ("Google" to "google") to Maker.GOOGLE, ("Nothing" to "Nothing") to Maker.NOTHING, ("unknown" to "generic") to Maker.OTHER,
            (null to null) to Maker.OTHER,
        )
        cases.forEach { (k, want) -> assertEquals("${k.first}/${k.second}", want, PhoneMakers.detect(k.first, k.second)) }
    }

    @Test fun everyStepSaysWhereToGoAndHasAWayIn() {
        Maker.values().forEach { m ->
            PhoneMakers.steps(m).forEach { s ->
                assertTrue("$m step has no title", s.title.isNotBlank())
                assertTrue("$m step '${s.title}' doesn't say where to go", s.how.length > 30)
                assertTrue("$m step '${s.title}' can't be opened and doesn't say it's done by hand",
                    s.openers.isNotEmpty() || s.fallback != PhoneMakers.Fallback.NONE || "recent apps" in s.how)
                s.openers.forEach { o ->
                    assertTrue("$m opener needs a component or an action", (o.pkg != null && o.cls != null) || o.action != null)
                    o.cls?.let { assertTrue("$m class isn't fully named: $it", it.count { c -> c == '.' } >= 2) }
                }
            }
        }
    }

    @Test fun makersWithTheirOwnLimitsHaveSteps() {
        listOf(Maker.MOTOROLA, Maker.SAMSUNG, Maker.XIAOMI, Maker.ONEPLUS, Maker.OPPO, Maker.REALME, Maker.VIVO, Maker.HUAWEI,
            Maker.HONOR, Maker.TRANSSION).forEach { assertTrue("$it has no steps", PhoneMakers.steps(it).isNotEmpty()) }
        assertTrue(PhoneMakers.steps(Maker.GOOGLE).isEmpty())
        assertTrue(PhoneMakers.helpUrl(Maker.XIAOMI).startsWith("https://dontkillmyapp.com/"))
    }
}
