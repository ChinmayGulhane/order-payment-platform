#!/bin/sh
# Fails on high or critical findings that have a fix. Needs Docker, jq and a JDK.
# Java libraries come from a list Maven writes (an SBOM), so the scanner sees the exact versions we ship and does not
# have to work them out from pom.xml through hundreds of requests, which Maven Central answers with 429.
set -eu
cd "$(dirname "$0")/.."
TRIVY="aquasec/trivy:0.77.0@sha256:6c905f47039ccead7e05e9c452b9a880e02d5a410d7eb6b70fa71fd9f7f54a36"
OUT=$(mktemp -d)
failed=0

(cd services && ./mvnw -B -ntp -q -DskipTests -DincludeTestScope=false package \
  org.cyclonedx:cyclonedx-maven-plugin:makeAggregateBom)
libraries=$(jq '.components | length' services/target/bom.json)
# An empty list would pass every scan, so treat it as a failure.
[ "$libraries" -gt 50 ] || { echo "::error::The library list has only $libraries entries"; exit 1; }
echo "Scanning $libraries Java libraries"

scan() {
  if docker run --rm -v "$PWD:/repo:ro" "$TRIVY" "$@" --severity HIGH,CRITICAL --ignore-unfixed --exit-code 1 \
    --format json > "$OUT/scan.json" 2> "$OUT/scan.log"; then return; fi
  failed=1
  # Shown on the CI run page, which is readable without opening the log.
  jq -r '.Results[]? | .Target as $file
    | (.Vulnerabilities[]? | "::error::\($file): \(.PkgName) \(.InstalledVersion) has \(.VulnerabilityID), fixed in \(.FixedVersion)"),
      (.Misconfigurations[]? | "::error::\($file): \(.ID) \(.Title)")' "$OUT/scan.json" || true
  grep FATAL "$OUT/scan.log" | sed 's/^/::error::/' || true
}

scan sbom /repo/services/target/bom.json
scan fs --scanners vuln,misconfig --skip-files '**/pom.xml' --skip-dirs '**/target' /repo
[ "$failed" = 0 ] && echo "No serious findings"
exit "$failed"
