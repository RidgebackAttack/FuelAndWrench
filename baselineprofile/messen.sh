#!/bin/bash
# Startprofil neu messen und übernehmen, danach die Startzeit messen. Läuft auf dem Emulator, den baseline.yml startet.
set -euo pipefail

gradle :app:generateGithubReleaseBaselineProfile -PbaselineProfile --no-daemon
# Ersetzen statt ergänzen, sonst sammelt sich Code an, den es nicht mehr gibt
neu=$(find app/src -path '*generated/baselineProfiles/baseline-prof.txt')
mv "$neu" app/src/main/baseline-prof.txt
rm -r "$(dirname "$neu")"
wc -l app/src/main/baseline-prof.txt

gradle :baselineprofile:connectedBenchmarkReleaseAndroidTest -PbaselineProfile --no-daemon \
  -Pandroid.testInstrumentationRunnerArguments.androidx.benchmark.suppressErrors=EMULATOR
find baselineprofile/build -name '*benchmarkData.json' -exec jq -r '
  .benchmarks[] | .name as $n | .metrics | to_entries[] | "Startzeit \($n) \(.key): \(.value.median | round) ms"' {} +
