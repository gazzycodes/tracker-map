#!/usr/bin/env bash
# The switch from the app under its earlier ID to this one, on a booted emulator, as a person does it:
#   switch.sh <released old apk>
# The old app gets a history, both are installed side by side, SwitchTest brings everything across on screen, and the two
# databases are compared day by day. Called by .github/workflows/switch.yml. Pictures and figures end up in e2e-out.
set -u
PART="${PART:-main rest}"; OLDAPK=$1; API="${API:-unknown}"; OUT="e2e-out/api$API"; mkdir -p "$OUT"
OLD=com.uruj.trackermap.debug; OLDPKG=com.uruj.trackermap
NEW=com.urujlabs.trackermap; TT=com.urujlabs.trackermap.testtraffic
FAILED=0
note() { echo "== $*" | tee -a "$OUT/summary.txt"; }
fail() { note "FAIL: $*"; FAILED=1; }
tunnel() { for _ in $(seq 1 60); do adb shell ip -o link | grep -q tun && return 0; sleep 1; done; return 1; }
openold() { adb shell am start -W -n $OLD/$OLDPKG.MainActivity >/dev/null 2>&1; }

dbout() { # $1 package, $2 file: a copy of its database (the app must be stopped)
  rm -f "$2" "$2-wal" "$2-shm"
  for x in "" -wal -shm; do adb shell run-as "$1" ls databases/trackermap.db$x >/dev/null 2>&1 && adb exec-out run-as "$1" cat databases/trackermap.db$x > "$2$x"; done
}
dbin() { # $1 file, into the old app
  adb push "$1" /data/local/tmp/tm.db >/dev/null; adb shell chmod 644 /data/local/tmp/tm.db
  adb shell run-as $OLD rm -f databases/trackermap.db-wal databases/trackermap.db-shm
  adb shell run-as $OLD cp /data/local/tmp/tm.db databases/trackermap.db
}
step() { # $1 test, $2 extra arguments, $3 minutes
  timeout "$(( ${3:-8} * 60 ))" adb shell am instrument -w -r ${2:-} -e class "com.urujlabs.trackermap.e2e.SwitchTest#$1" "$NEW.test/androidx.test.runner.AndroidJUnitRunner" > "$OUT/$1$TAG.txt" 2>&1
  if grep -q "^OK (" "$OUT/$1$TAG.txt"; then note "$1$TAG passed"; return 0; fi
  fail "$1$TAG"
  awk '/^INSTRUMENTATION_STATUS: stack=/{n=10} n>0{print; n--}' "$OUT/$1$TAG.txt" | head -12
  adb logcat -d | grep -E "TrackerMapE2E: (on screen|FAILED|STATE)" | tail -4 | cut -c1-900
  return 1
}
fresh() { # both apps new again, the old one set up as someone who used it: $1 rows, plus "aged" or "empty"
  for p in $OLD $NEW $NEW.test; do adb uninstall $p >/dev/null 2>&1; done
  adb shell "rm -f /sdcard/Download/tracker-map-backup* /sdcard/Download/trackermap*"
  adb install -r -t "$OLDAPK" >/dev/null || { fail "the released old app did not install"; exit 1; }
  adb shell appops set $OLD ACTIVATE_VPN allow
  adb shell pm grant $OLD android.permission.POST_NOTIFICATIONS 2>/dev/null
  adb shell dumpsys deviceidle whitelist +$OLD >/dev/null
  cat > /tmp/settings.xml <<X
<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map>
<boolean name="onboarded" value="true" /><boolean name="disclosure" value="true" /><boolean name="setup_done" value="true" />
<boolean name="vpn_wanted" value="$([ "$1" = 0 ] && echo false || echo true)" /><boolean name="night_auto" value="false" /><int name="quiet_from" value="2" /><int name="quiet_to" value="6" />
<float name="plan_rupees" value="349.0" /><string name="plan_kind">PER_DAY</string><float name="plan_gb_day" value="2.0" /><boolean name="unlimited_5g" value="true" /><string name="look">LIGHT</string>
</map>
X
  adb push /tmp/settings.xml /data/local/tmp/settings.xml >/dev/null; adb shell chmod 644 /data/local/tmp/settings.xml
  adb shell run-as $OLD mkdir -p shared_prefs; adb shell run-as $OLD cp /data/local/tmp/settings.xml shared_prefs/settings.xml
  openold; sleep 5
  if [ "$1" != 0 ]; then
    tunnel || fail "the old app did not start watching"
    adb shell am broadcast -f 32 -n $TT/.TrafficReceiver --es run m1 --es urls https://www.google.com/generate_204,https://graph.facebook.com/,http://example.com/ >/dev/null; sleep 6
    adb shell am force-stop $OLD; sleep 1; dbout $OLD /tmp/old.db
    python3 tools/e2e/history.py more /tmp/old.db "$1" && python3 tools/e2e/history.py choices /tmp/old.db || fail "could not fill the history"
    if [ "${2:-}" = aged ]; then
      python3 tools/e2e/history.py age /tmp/old.db; dbin /tmp/old.db; openold; tunnel; sleep 4
      adb shell cmd jobscheduler run -f $OLD 4201 >/dev/null; sleep 10 # its own clean-up moves these into the permanent totals
    else dbin /tmp/old.db; openold; tunnel; sleep 3; fi
  fi
  adb install -r -t app/build/outputs/apk/foss/debug/app-foss-debug.apk >/dev/null || { fail "the new app did not install beside the old one"; exit 1; }
  adb install -r -t app/build/outputs/apk/androidTest/foss/debug/app-foss-debug-androidTest.apk >/dev/null
  note "installed side by side: $(adb shell pm list packages | tr -d '\r' | grep -E "package:($OLD|$NEW)$" | sed 's/package://' | sort | tr '\n' ' ')"
}
compare() { # $1 words
  adb shell am force-stop $NEW; adb shell am force-stop $OLD; sleep 1
  dbout $NEW /tmp/new.db
  python3 tools/e2e/history.py same /tmp/old-end.db /tmp/new.db | sed "s/^== /== $1: /" | tee -a "$OUT/summary.txt"; [ "${PIPESTATUS[0]}" = 0 ] || FAILED=1
}
pics() { # the pictures so far, before the app that took them goes
  adb pull "/sdcard/Android/data/$NEW/files/e2e" /tmp/pics >/dev/null 2>&1 || return 0
  for f in /tmp/pics/*.png; do [ -f "$f" ] && mv "$f" "$OUT/$(basename "$f" .png | sed 's/^review-switch-//')$TAG.png"; done; rm -rf /tmp/pics
}
keepold() { adb shell am force-stop $OLD; sleep 1; dbout $OLD /tmp/old-end.db; }

adb shell settings put global hide_error_dialogs 1
adb shell settings put system screen_off_timeout 1800000
adb shell svc power stayon true
for s in window_animation_scale transition_animation_scale animator_duration_scale; do adb shell settings put global $s 0; done
adb logcat -c; adb logcat -G 16M
adb install -r -t testtraffic/build/outputs/apk/debug/testtraffic-debug.apk >/dev/null
note "Android $(adb shell getprop ro.build.version.release | tr -d '\r') (API $API), old app: $(basename "$OLDAPK")"

if [[ "$PART" = *main* ]]; then
# A. Someone with two months of history, older days in the permanent totals, blocks and settings.
TAG=-a; fresh 9000 aged
if step s1_bringAcross; then
  keepold; compare "after bringing it across"
  # The old app was watching until now: this one takes over.
  openold; sleep 3
  step s2_turnOnHere
  W=$(adb shell run-as $OLD cat shared_prefs/settings.xml | tr -d '\r' | sed -n 's/.*name="vpn_wanted" value="\([a-z]*\)".*/\1/p')
  [ "$W" = false ] && note "the old app knows it was turned off" || fail "the old app still wants to watch (vpn_wanted=$W)"
  compare "after turning on here"
  step s3_filesAgainAndBadOnes; compare "after the same and bad files"
  step s7_pictures
  step s5_removeTheOldApp; compare "after removing the old app"
  step s4_stoppedAndFinished
fi
pics
fi

if [[ "$PART" = *rest* ]]; then
# B. Someone who never turned it on: nothing to bring, and that is fine.
TAG=-empty; fresh 0
step s1_bringAcross && { keepold; adb shell am force-stop $NEW; note "empty history: both files accepted"; }

pics
# C. More connections than the old app puts in one file (100,000): the rest must be in the totals.
if [ "$API" = 34 ] || [ "$API" = 29 ]; then
  TAG=-big; fresh 130000
  if step s1_bringAcross "-e big true" 15; then keepold; compare "big history"; fi; pics
fi

# D. The old app is Android's Always-on VPN. That setting is read at start-up, so this one restarts the phone.
if [ "$API" = 34 ]; then
  TAG=-always; fresh 200
  adb shell settings put secure always_on_vpn_app $OLD
  adb reboot; adb wait-for-device; for _ in $(seq 1 120); do [ "$(adb shell getprop sys.boot_completed | tr -d '\r')" = 1 ] && break; sleep 2; done
  adb shell input keyevent 82; adb shell wm dismiss-keyguard; adb shell svc power stayon true
  tunnel && note "the old app started with the phone as Always-on VPN" || note "the old app did not start with the phone"
  step s6_oldAppIsAlwaysOn; pics
fi
fi

adb logcat -d | grep -E "== switch|TrackerMap *: (backup|history) in" | sed 's/.*TrackerMap[A-Za-z0-9]* *: //' | tee -a "$OUT/summary.txt"
adb logcat -d | grep -E "FATAL EXCEPTION|ANR in ($NEW|$OLD)" -A14 | grep -B1 -A13 -E "(Process:|ANR in) $NEW([, ]|$)" | head -60 > /tmp/crash.txt
[ -s /tmp/crash.txt ] && { cat /tmp/crash.txt; fail "a crash or freeze of the new app"; }
echo; cat "$OUT/summary.txt"
exit $FAILED
