#!/bin/sh
set -eu
cd "$(dirname "$0")/../backend"
export MAVEN_USER_HOME="$PWD/../.cache/maven"
exec ./mvnw -Dmaven.repo.local="$PWD/../.cache/m2" "$@"
