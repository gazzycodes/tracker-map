#!/usr/bin/env bash
# Called by .github/workflows/measure.yml on a booted emulator: measure.sh <released apk> <new apk>
set -u
BEFORE=$1; AFTER=$2; OUT=measure-out; mkdir -p $OUT
APP=com.urujlabs.trackermap; TT=com.urujlabs.trackermap.testtraffic
FAILED=0
note() { echo "== $*" | tee -a $OUT/figures.txt; }
fail() { note "FAIL: $*"; FAILED=1; }
open() { adb shell am start -W -n $APP/com.urujlabs.trackermap.MainActivity "$@" >/dev/null 2>&1; }
shot() { adb exec-out screencap -p > "$OUT/$1.png"; }
pid() { adb shell pidof $APP | tr -d '\r'; }
ticks() { adb shell cat /proc/"$(pid)"/stat | tr -d '\r' | sed 's/.*) //' | awk '{print $12+$13}'; } # processor time so far, in 1/100 s
frames() { adb shell dumpsys gfxinfo $APP | tr -d '\r' | awk '/Total frames rendered/{print $4; exit}'; }
tunnel() { for _ in $(seq 1 60); do adb shell ip -o link | grep -q tun && return 0; sleep 1; done; return 1; }
sample() { # $1 name, $2 seconds
  adb shell dumpsys gfxinfo $APP reset >/dev/null
  local t0 t1 f; t0=$(ticks); sleep "$2"; t1=$(ticks); f=$(frames)
  note "$BUILD | $1 | $2 s | frames $f | processor $(awk -v a="$t0" -v b="$t1" -v s="$2" 'BEGIN{printf "%.1f%% of one core (%.2f s)", (b-a)/s, (b-a)/100}')"
}
prefs() { # $1 extra lines
  cat > /tmp/settings.xml <<X
<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map>
<boolean name="onboarded" value="true" /><boolean name="disclosure" value="true" /><boolean name="setup_done" value="true" />
<boolean name="vpn_wanted" value="true" /><boolean name="night_auto" value="false" />$1
</map>
X
  adb push /tmp/settings.xml /data/local/tmp/settings.xml >/dev/null
  adb shell chmod 644 /data/local/tmp/settings.xml
  adb shell run-as $APP mkdir -p shared_prefs; adb shell run-as $APP cp /data/local/tmp/settings.xml shared_prefs/settings.xml
}
dbout() { # copies the app's database here (the app must be stopped)
  rm -f /tmp/tm.db*
  for x in "" -wal -shm; do adb shell run-as $APP ls databases/trackermap.db$x >/dev/null 2>&1 && adb exec-out run-as $APP cat databases/trackermap.db$x > /tmp/tm.db$x; done
}
dbin() {
  adb push /tmp/tm.db /data/local/tmp/tm.db >/dev/null; adb shell chmod 644 /data/local/tmp/tm.db
  adb shell run-as $APP rm -f databases/trackermap.db-wal databases/trackermap.db-shm
  adb shell run-as $APP cp /data/local/tmp/tm.db databases/trackermap.db
}
visit() { adb shell am broadcast -f 32 -n $TT/.TrafficReceiver --es run m$RANDOM --es urls https://www.google.com/generate_204,https://graph.facebook.com/,http://example.com/,https://www.cloudflare.com/cdn-cgi/trace --es dns app-measurement.com >/dev/null; }

look_around() { # pictures and figures for the build that is installed now
  adb shell am force-stop $APP; adb logcat -c
  open; tunnel || fail "$BUILD: monitoring did not start"
  visit; sleep 8
  adb shell input keyevent KEYCODE_HOME; sleep 2; open; sleep 1
  sample "Pulse just opened" 15
  shot "$BUILD-pulse"
  sleep 15
  sample "Pulse left open" 30
  sample "Pulse left open, again" 30
  adb shell input swipe 540 1700 540 700 300; sleep 2; shot "$BUILD-pulse-2"
  adb shell input tap 540 2120; sleep 4
  sample "Night left open" 20
  shot "$BUILD-night"
  adb shell input swipe 540 1700 540 500 300; sleep 2; shot "$BUILD-night-2"
  adb shell input keyevent KEYCODE_HOME; sleep 5
  sample "app off screen, monitoring on" 30
  sample "app off screen, again" 30
  open --es app $TT; sleep 4; shot "$BUILD-app"
}

adb shell settings put global animator_duration_scale 1
adb shell settings put global hide_error_dialogs 1
adb shell settings put system screen_off_timeout 1800000
adb shell svc power stayon true
adb install -r -t testtraffic/build/outputs/apk/debug/testtraffic-debug.apk >/dev/null
adb install -r -t "$BEFORE" || { fail "the released build did not install"; exit 1; }
adb shell appops set $APP ACTIVATE_VPN allow
adb shell pm grant $APP android.permission.POST_NOTIFICATIONS
adb shell dumpsys deviceidle whitelist +$APP >/dev/null

# A start makes the database; then give it 60 days of history.
prefs ""; open; tunnel || fail "monitoring did not start"; visit; sleep 6
adb shell am force-stop $APP; sleep 1
dbout; python3 tools/e2e/history.py fill /tmp/tm.db || fail "could not fill the history"; dbin

BUILD=before; look_around
adb shell am force-stop $APP; sleep 1; dbout; python3 tools/e2e/history.py totals /tmp/tm.db > /tmp/t16.json

# The new build goes over the released one, as on a phone.
if adb install -r -t "$AFTER" | tee /tmp/install.txt | grep -q Success; then note "the new build installed over $BEFORE without removing it"; else fail "the new build did not install over the old one: $(cat /tmp/install.txt)"; exit 1; fi
open; tunnel || fail "monitoring did not start after the update"; sleep 5
adb shell am force-stop $APP; sleep 1; dbout; python3 tools/e2e/history.py totals /tmp/tm.db > /tmp/t17.json
python3 tools/e2e/history.py kept /tmp/t16.json /tmp/t17.json | tee -a $OUT/figures.txt || FAILED=1

BUILD=after; look_around

# Connections older than the 90 days kept: the app's own clean-up moves them into the daily totals.
adb shell am force-stop $APP; sleep 1; dbout; python3 tools/e2e/history.py age /tmp/tm.db; python3 tools/e2e/history.py totals /tmp/tm.db > /tmp/a.json; dbin
open; tunnel; sleep 4
JOB=$(sed -n 's/.*private const val ID = \([0-9_]*\).*/\1/p' app/src/main/kotlin/com/urujlabs/trackermap/work/Background.kt | tr -d _)
adb shell cmd jobscheduler run -f $APP "$JOB"; sleep 12
adb shell am force-stop $APP; sleep 1; dbout; python3 tools/e2e/history.py totals /tmp/tm.db > /tmp/b.json
python3 tools/e2e/history.py kept /tmp/a.json /tmp/b.json moved | tee -a $OUT/figures.txt || FAILED=1

# The other looks, and the longer periods.
for LOOK in LIGHT GEEK; do
  prefs "<string name=\"look\">$LOOK</string>"
  open; tunnel; visit; sleep 7; shot "after-pulse-$LOOK"
  adb shell input tap 540 2120; sleep 2; shot "after-night-$LOOK"
  adb shell am force-stop $APP; sleep 1
done
adb logcat -d | grep -E "FATAL EXCEPTION|ANR in $APP" -A12 | grep -A12 "$APP" | head -40 > /tmp/crash.txt
[ -s /tmp/crash.txt ] && { cat /tmp/crash.txt; fail "a crash or freeze during the run"; }
echo; cat $OUT/figures.txt
exit $FAILED
