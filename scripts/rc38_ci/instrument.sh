#!/usr/bin/env bash
set -euo pipefail
out=$1
classes=$2
shift 2
test -n "$classes"
# Android shell can return 0 on assertion failure; require actual JUnit success result.
adb shell am instrument -w -e class "$classes" "$@" com.sockc.motodash.test/androidx.test.runner.AndroidJUnitRunner | tr -d '\r' | tee "$out"
! grep -Eq '^FAILURES!!!|^INSTRUMENTATION_FAILED:|^INSTRUMENTATION_ABORTED:|^Process crashed|^Error:|^INSTRUMENTATION_STATUS_CODE: -[12]' "$out"
grep -Eq '^OK \([1-9][0-9]* tests?\)$' "$out"
