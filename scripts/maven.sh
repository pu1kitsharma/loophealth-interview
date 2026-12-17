#!/bin/sh
set -eu
cd "$(dirname "$0")/../backend"
export MAVEN_USER_HOME="$PWD/../.cache/maven"
# Testcontainers needs the host-side Colima socket and Docker's VM-side path.
if [ -z "${DOCKER_HOST:-}" ] && [ ! -S /var/run/docker.sock ] && [ -S "$HOME/.colima/default/docker.sock" ]; then
  export DOCKER_HOST="unix://$HOME/.colima/default/docker.sock"
  export TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE="${TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE:-/var/run/docker.sock}"
fi
exec ./mvnw -Dmaven.repo.local="$PWD/../.cache/m2" "$@"
