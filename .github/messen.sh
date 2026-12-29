#!/bin/bash
# Nur zur Prüfung (Zweig startmessung): Startzeit in mehreren Fassungen auf demselben Emulator
set -x
ARG="-PbaselineProfile --no-daemon -Pandroid.testInstrumentationRunnerArguments.androidx.benchmark.suppressErrors=EMULATOR"
fehler() {
  grep -E "went wrong|FAILED|^e: |> " /tmp/g.txt | tail -30
  find baselineprofile/build -path '*connected*' -name 'TEST-*.xml' -print0 | xargs -0 cat | grep -A12 "<failure" | cut -c1-600 | head -60
  adb logcat -d | grep -E "TestRunner|Benchmark|fuelandwrench|StartupBench" | tail -60
  adb shell uiautomator dump /sdcard/u.xml; adb shell cat /sdcard/u.xml | grep -oE '(text|content-desc)="[^"]+"' | head -60
  adb logcat -d | grep -E "AndroidRuntime|FATAL" | tail -40
  exit 1
}
messen() {
  gradle :baselineprofile:connectedBenchmarkReleaseAndroidTest $ARG > /tmp/g.txt 2>&1 || fehler
  find baselineprofile/build -name '*enchmarkData.json' | while read f; do python3 .github/auswertung.py "$1" "$f"; done
  ls -la app/build/outputs/apk/github/benchmarkRelease/*.apk
  find baselineprofile/build -name '*enchmarkData.json' -delete
}
adb root; sleep 3
P=app/src/main/baseline-prof.txt
messen "A alt"
gradle :app:generateGithubReleaseBaselineProfile $ARG > /tmp/g.txt 2>&1 || fehler
find app/src -path '*generated/baselineProfiles*' -type f | xargs wc -l
G=$(dirname $(find app/src -path '*generated/baselineProfiles/baseline-prof.txt' | head -1))
mkdir -p /tmp/neu app/src/main/baselineProfiles; cp $G/*.txt /tmp/neu/; rm -rf $G; rm $P
cp /tmp/neu/baseline-prof.txt app/src/main/baselineProfiles/
messen "B neues Profil"
cp /tmp/neu/startup-prof.txt app/src/main/baselineProfiles/
messen "C neues Profil + Startprofil"
sed -i 's/^-keep class de.spritbuch.app.\*\* { \*; }/-keep,allowoptimization,allowshrinking class de.spritbuch.app.** { *; }/' app/proguard-rules.pro; head -4 app/proguard-rules.pro
messen "D wie C + eigener Code optimiert"
grep -h "MESSUNG" /tmp/messung.txt
