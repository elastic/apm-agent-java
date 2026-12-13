#!/usr/bin/env bash
# Verifies the instrumentation matchers/advices against every supported Lucee line.
# Usage: ./run-version-matrix.sh [profile...]   (default: all lucee-X.Y profiles)
set -u
cd "$(dirname "$0")/../.."
profiles=("$@")
[ ${#profiles[@]} -eq 0 ] && profiles=(lucee-5.3 lucee-5.4 lucee-6.0 lucee-6.1 lucee-6.2 lucee-7.0 lucee-7.1 lucee-8.0)
rc=0
# Lucee 8 is compiled for Java 21: run the tests of that profile on a Java 21 JVM when there is one, they are skipped otherwise
java21=$(ls -d /usr/lib/jvm/*21*/bin/java 2>/dev/null | head -1)
for p in "${profiles[@]}"; do
  if out=$(mvn -q -B -pl apm-agent-plugins/apm-lucee-plugin test -P"$p" ${java21:+-Dtest_java_binary=$java21} 2>&1); then
    echo "PASS $p"
  else
    echo "FAIL $p"; echo "$out" | grep -E "matched no method|cannot be applied|Expecting|NoClassDef|ERROR\] +Tests|COMPILATION" | sort -u | head -8 | sed 's/^/     /'
    rc=1
  fi
done
exit $rc
