#!/usr/bin/env python3
"""P4-03 final item 5: the EXECUTED unit test count, read from Gradle's JUnit result files (not a static count of
@Test annotations). Prints one line, e.g. "EXECUTED UNIT TESTS: 752 run, 0 failed, 0 errors, 0 skipped (93 classes)"."""
import glob, sys, xml.etree.ElementTree as ET
files = sorted(glob.glob(sys.argv[1] if len(sys.argv) > 1 else "app/build/test-results/testDebugUnitTest/TEST-*.xml"))
run = failed = errors = skipped = 0
for f in files:
    r = ET.parse(f).getroot()
    run += int(r.get("tests", 0)); failed += int(r.get("failures", 0)); errors += int(r.get("errors", 0)); skipped += int(r.get("skipped", 0))
print(f"EXECUTED UNIT TESTS: {run} run, {failed} failed, {errors} errors, {skipped} skipped ({len(files)} classes)")
sys.exit(0 if files else 1)
