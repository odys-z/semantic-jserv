#!/usr/bin/env bash
# exif-parse-test.yml: the test with one exiftool, from the repository root.
# env: EXIFTOOL (the command), LABEL (the report's name); writes $OUT (report.md, raw/, gen/).
set -euo pipefail

tmp=$( [ "${RUNNER_OS:-}" = Windows ] && cygpath -m "$RUNNER_TEMP" || echo "${RUNNER_TEMP:-/tmp}" )
OUT=$tmp/exif-parse
mkdir -p "$OUT/gen"
echo "OUT=$OUT" >> "${GITHUB_ENV:-/dev/null}"

# EXIF Orientation 6 (none of the committed media is rotated in EXIF), written by the exiftool tested
"$EXIFTOOL" -q -n -Orientation=6 -o "$OUT/gen/orient6.jpg" docsync.jserv/src/test/res/anclient.java/6-N.jpg ||
  echo "::warning::exiftool $LABEL could not write orient6.jpg"

status=0
mvn -B -ntp -f .github/exif-parse/pom.xml test "-Dexiftool=$EXIFTOOL" "-Dout=$OUT" "-Dgen=$OUT/gen" || status=$?

if [ -f "$OUT/report.md" ]; then
  cat "$OUT/report.md" >> "${GITHUB_STEP_SUMMARY:-/dev/null}"
else
  echo "### $LABEL: no report (build or setup failed)" >> "${GITHUB_STEP_SUMMARY:-/dev/null}"
fi
exit $status
