#!/usr/bin/env bash
# Build the plugin without installing Java: runs the Gradle wrapper in a JDK 17 container.
#
#   tools/build.sh             # test + build dist/hvm-network-plugin-<version>.jar, then compatibility tests
#   COMPAT_APIS="" tools/build.sh   # skip the compatibility test run
#   tools/build.sh <tasks...>  # run other Gradle tasks (no compatibility run)
#
# One jar serves Morpheus 9.1 and later: it is compiled against the oldest supported Plugin API (1.5.0).
# The compatibility run repeats the whole test suite against newer Plugin APIs: 1.5.1 (latest on Maven Central,
# Dec 2026) unless COMPAT_APIS says otherwise.
set -euo pipefail
cd "$(dirname "$0")/.."
# Pinned by digest (0.4.0) so every build uses the same JDK image. To move to a newer one: docker pull
# eclipse-temurin:17-jdk, then put the digest from `docker image inspect --format '{{json .RepoDigests}}' eclipse-temurin:17-jdk` here.
IMAGE="${BUILD_IMAGE:-eclipse-temurin:17-jdk@sha256:fe947d993c32dd9cf651a4353a6ed723c2370b3a9d034ea4cab4775404ea531a}"
CACHE="${GRADLE_CACHE_VOLUME:-hvm-network-plugin-gradle}"   # own cache: a shared one let parallel builds collide
DEFAULT_COMPAT="1.5.1"
COMPAT_APIS="${COMPAT_APIS-$DEFAULT_COMPAT}"
tasks=("$@")
custom=${#tasks[@]}
[ "$custom" -eq 0 ] && tasks=(clean test shadowJar)

gradle() {
  docker run --rm -u "$(id -u):$(id -g)" -e GRADLE_USER_HOME=/cache \
    -v "$CACHE":/cache -v "$PWD":/src -w /src "$IMAGE" ./gradlew --no-daemon -q "$@"
}

# Gradle's cache lives in a named volume; Docker creates it root-owned, so hand it to us first.
docker run --rm -u 0 -v "$CACHE":/cache "$IMAGE" chown "$(id -u):$(id -g)" /cache

echo "== build (Plugin API 1.5.0)"
gradle "${tasks[@]}"
if [ "$custom" -eq 0 ]; then
  mkdir -p dist
  cp build/libs/hvm-network-plugin-*.jar dist/
  for v in $COMPAT_APIS; do
    [ "$v" = "1.5.0" ] && continue
    echo "== compatibility tests against Plugin API $v"
    gradle -PtestApiVersion="$v" clean test
  done
fi
ls -l dist/ 2>/dev/null || true
