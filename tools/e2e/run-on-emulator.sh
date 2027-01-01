#!/usr/bin/env bash
# Runs on a booted emulator (called by .github/workflows/e2e.yml). Installs the app and the helper app,
# then: the user-journey tests, the big-history test, a kill of the app's process, a reboot and a monkey run.
# Writes everything to e2e-out/api$API and exits non-zero if any part failed.
set -u
API="${API:-unknown}"
OUT="e2e-out/api$API"; mkdir -p "$OUT"
APP=com.urujlabs.trackermap
TT=com.urujlabs.trackermap.testtraffic
RUNNER="$APP.test/androidx.test.runner.AndroidJUnitRunner"
FAILED=()
note() { echo "== $*" | tee -a "$OUT/summary.txt"; }
fail() { note "FAIL: $*"; FAILED+=("$*"); }

startlog() { adb logcat -v threadtime >> "$OUT/logcat.txt" 2>&1 & LOGPID=$!; }
stoplog() { kill "${LOGPID:-0}" 2>/dev/null || true; }

vpn_up() { adb shell ip -o link 2>/dev/null | grep -q 'tun'; }
wait_vpn() { # $1 seconds
  for _ in $(seq 1 "$1"); do vpn_up && return 0; sleep 1; done; return 1
}
boot_wait() {
  adb wait-for-device
  for _ in $(seq 1 180); do [ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = "1" ] && break; sleep 2; done
  adb shell input keyevent 82 >/dev/null 2>&1; adb shell wm dismiss-keyguard >/dev/null 2>&1
}
instrument() { # $1 class, $2 name, $3 minutes allowed (default 40)
  timeout "$(( ${3:-40} * 60 ))" adb shell am instrument -w -r -e class "$1" "$RUNNER" > "$OUT/$2.txt" 2>&1 \
    || echo "INSTRUMENTATION_RESULT: timed out or adb failed (exit $?)" >> "$OUT/$2.txt"
  grep -E "^INSTRUMENTATION_STATUS: (test|stack)=|INSTRUMENTATION_STATUS_CODE: -2|^OK \(|^FAILURES|Tests run" "$OUT/$2.txt" | head -200 > "$OUT/$2-short.txt"
  if grep -q "^OK (" "$OUT/$2.txt"; then note "$2 passed: $(grep '^OK (' "$OUT/$2.txt")"
  else
    fail "$2: $(grep -E 'Tests run|INSTRUMENTATION_RESULT|shortMsg' "$OUT/$2.txt" | head -3 | tr '\n' ' ')"
    # Artifacts can be hard to reach, so the failing tests and the first lines of each stack go in the log too.
    echo "::group::$2 failures"
    awk '/^INSTRUMENTATION_STATUS: test=/{t=$0} /^INSTRUMENTATION_STATUS: stack=/{print t; n=8} n>0{print; n--}' "$OUT/$2.txt" | head -400
    echo "::endgroup::"
  fi
}

adb logcat -c; startlog
adb shell settings put global window_animation_scale 0
adb shell settings put global transition_animation_scale 0
adb shell settings put global animator_duration_scale 0
adb shell settings put system screen_off_timeout 1800000
# The emulator's own launcher sometimes stops responding on these slow machines and its notice covers
# every screen. Hide crash and not-responding notices; this app's own crashes and freezes are still
# caught from the log at the end.
adb shell settings put global hide_error_dialogs 1
adb shell svc power stayon true
adb shell svc data enable

adb install -r -t testtraffic/build/outputs/apk/debug/testtraffic-debug.apk
adb install -r -t app/build/outputs/apk/foss/debug/app-foss-debug.apk
adb install -r -t app/build/outputs/apk/androidTest/foss/debug/app-foss-debug-androidTest.apk
adb push testtraffic/build/outputs/apk/debug/testtraffic-debug.apk /data/local/tmp/tt.apk
adb shell pm clear "$APP"
note "Android $(adb shell getprop ro.build.version.release | tr -d '\r') (API $API)"
note "app memory limit: $(adb shell getprop dalvik.vm.heapgrowthlimit | tr -d "\r") (most $(adb shell getprop dalvik.vm.heapsize | tr -d "\r"))"

# 1. A person using every feature.
instrument com.urujlabs.trackermap.e2e.E2eTest e2e
RETRIED=$(grep -o "TrackerMapE2E: RETRY [A-Za-z0-9_]*" "$OUT/logcat.txt" | sed 's/.*RETRY //' | sort -u | tr '\n' ' ')
if [ -n "$RETRIED" ]; then note "needed a second try: $RETRIED"; else note "no test needed a second try"; fi

# 2. When the test run ends Android force-stops the app (the same as Settings > Force stop), which also ends its VPN.
#    Nothing may restart a force-stopped app, so the check is what a person does: open the app, and monitoring
#    must turn itself back on without asking again.
app_running() { [ -n "$(adb shell pidof "$APP" | tr -d '\r')" ]; }
wait_app_and_vpn() { # $1 seconds: the app's process is alive again and the tunnel is up
  for _ in $(seq 1 "$1"); do app_running && vpn_up && return 0; sleep 1; done; return 1
}
sleep 3
adb shell am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n "$APP/com.urujlabs.trackermap.MainActivity" >/dev/null
if wait_app_and_vpn 60; then note "opening the app after a force stop turned monitoring back on"
else fail "opening the app after a force stop did not turn monitoring back on (process running: $(app_running && echo yes || echo no), tunnel: $(vpn_up && echo up || echo down))"; fi
adb shell input keyevent KEYCODE_HOME
# Android 11+ tells the app why its last process ended; the app keeps it for Settings.
exit_reason() { adb shell run-as "$APP" cat shared_prefs/vpn_alive.xml 2>/dev/null | tr -d '\r' | sed -n 's/.*name="exit_reason" value="\([0-9]*\)".*/\1/p'; }
expect_exit() { # $1 reason code (or "any"), $2 words
  [ "$API" -lt 30 ] && return 0
  for _ in $(seq 1 40); do
    R=$(exit_reason)
    if [ -n "$R" ] && { [ "$1" = any ] || [ "$R" = "$1" ]; }; then note "the app recorded why it was closed ($2): Android reason $R"; return 0; fi
    sleep 1
  done
  fail "the app didn't record why it was closed ($2): found reason '$(exit_reason)'"
}
expect_exit any "end of the test run"

# 3. The phone kills the app for memory (kill -9).
PID=$(adb shell pidof "$APP" | tr -d '\r')
if [ -n "$PID" ]; then
  adb shell run-as "$APP" kill -9 "$PID" || adb shell kill -9 "$PID" || {
    # Some emulator images refuse both; a test image lets adb run as root for this one step.
    # Restarting adb as root ends the running log, so start it again.
    adb root >/dev/null 2>&1; sleep 3; adb wait-for-device; stoplog; startlog
    adb shell kill -9 "$PID" || note "kill -9 was refused on this emulator"
  }
  KILLED_AT=$(adb shell "date '+%m-%d %H:%M:%S'" | tr -d '\r')
  sleep 3
  # Android usually restarts it within seconds; when it doesn't, the app's own check after a few quiet minutes does.
  T0=$(date +%s)
  if wait_app_and_vpn 330; then note "monitoring came back after kill -9, after $(( $(date +%s) - T0 + 3 )) s"
  else
    fail "monitoring did not come back after the app was killed (killed at $KILLED_AT)"
    echo "::group::What Android did after the kill"
    adb logcat -d -v threadtime 2>/dev/null | grep -E "$APP|TrackerMap|ActivityManager|ActiveServices|JobScheduler|Vpn" | grep -vE "TrackerMapE2E" | tail -120 | cut -c1-300
    adb shell dumpsys activity services "$APP" 2>/dev/null | head -60
    adb shell dumpsys jobscheduler 2>/dev/null | grep -A6 "$APP" | head -40
    echo "::endgroup::"
  fi
  NEWPID=$(adb shell pidof "$APP" | tr -d '\r')
  if [ "$NEWPID" = "$PID" ]; then note "this emulator didn't let the test kill the app (same process $PID), so the kill check was skipped"
  else expect_exit 2 "killed by the system"; fi
else
  fail "app process not running before the kill test"
fi

# 4. Reboot: monitoring must start again on its own.
stoplog
adb reboot; boot_wait; startlog
if wait_vpn 150; then note "monitoring came back after a reboot"; else fail "monitoring did not come back after a reboot"; fi
adb shell svc power stayon true

# 5. A week of heavy use (300k connections): screens and analysis still fast.
instrument com.urujlabs.trackermap.e2e.PerfTest perf 15

# 6. 4,000 random taps, swipes and keys.
# The emulator's own launcher sometimes crashes when monkey backs out to it; only this app's crashes count.
timeout 600 adb shell monkey -p "$APP" --ignore-crashes --ignore-timeouts --pct-syskeys 0 --pct-appswitch 5 --throttle 40 -s 42 -v 4000 > "$OUT/monkey.txt" 2>&1
adb shell pkill -f com.android.commands.monkey >/dev/null 2>&1 || true
if grep -qE "// (CRASH|NOT RESPONDING): $APP " "$OUT/monkey.txt"; then fail "monkey: $(grep -E "// (CRASH|NOT RESPONDING): $APP |// Long Msg" "$OUT/monkey.txt" | head -3 | tr '\n' ' ')"
else note "monkey: 4000 random events, no crash or freeze"; fi

sleep 2; stoplog
# Any crash or freeze of the app at any point counts, even if a test did not notice.
# The helper apps' ids start with this app's, so its id has to end there.
if grep -E "FATAL EXCEPTION|ANR in $APP" -A3 "$OUT/logcat.txt" | grep -qE "$APP([^.a-z]|$)"; then
  grep -E "FATAL EXCEPTION|ANR in" -A12 "$OUT/logcat.txt" > "$OUT/crashes.txt"
  head -120 "$OUT/crashes.txt"
  fail "app crash or freeze in logcat (see crashes.txt)"
else note "no crash or freeze of the app in logcat"; fi

adb pull "/sdcard/Android/data/$APP/files/e2e" "$OUT/screens" >/dev/null 2>&1 || true
grep -E "PERF |FRAMES |pulse (Week|Month|Year|All time):|PSS grew|== local discovery|== emulator Wi-Fi" "$OUT/logcat.txt" | sed 's/.*TrackerMapE2E: //' >> "$OUT/summary.txt" || true

# Diagnostics in the job log itself (artifacts are not always reachable): for each failed test, the app's,
# the helper app's and the relay's log lines while it ran, and the text that was on screen when it failed.
echo "::group::Failed tests: log lines and screens"
awk '/TrackerMapE2E: START /{buf=""; n=0; t=$NF}
     / (TrackerMapE2E|TrafficTest|TrackerMap|TrackerMapEngine|AndroidRuntime|System.err|VpnService)[ ]*:/{ if (n<120) {buf=buf $0 "\n"; n++} }
     /TrackerMapE2E: FAILED /{print "---- " t; printf "%s", buf; buf=""; n=0}' "$OUT/logcat.txt" | cut -c1-400 | head -1500
for x in $(find "$OUT/screens" -name 'FAIL-*.xml' -o -name 'missing-*.xml' -o -name 'notification-shade.xml' 2>/dev/null | sort); do
  echo "---- screen $(basename "$x"):"
  grep -oE '(text|content-desc)="[^"]+"' "$x" | sed -E 's/^[a-z-]+="//; s/"$//' | awk '!seen[$0]++' | head -60 | tr '\n' '|'; echo
done
# When the emulator itself gave way (Android restarting, memory running out), that explains a failure better than the test does.
grep -E "Throwing OutOfMemoryError|lowmemorykiller: Kill|Watchdog: \*\*\*|FATAL EXCEPTION IN SYSTEM|Entered the Android system server|>>> system_server|DeadSystem" "$OUT/logcat.txt" | head -40 | cut -c1-300
grep -E " (TrackerMap|TrackerMapEngine) *:" "$OUT/logcat.txt" | grep -vE " I TrackerMapE2E" | grep -E " [EW] " | awk '!seen[substr($0,32)]++' | head -60
echo "::endgroup::"

echo; cat "$OUT/summary.txt"
[ ${#FAILED[@]} -eq 0 ]
