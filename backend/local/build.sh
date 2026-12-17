#!/bin/sh
set -eu
cd "$(dirname "$0")/.."
if [ "$(uname -s)" != Darwin ] || ! command -v swiftc >/dev/null; then
  echo "QuickBite: skipping model build (needs macOS 26 and swiftc). Chat will report MODEL_UNAVAILABLE." >&2
  exit 0
fi
mkdir -p target
if [ ! -x target/quickbite-model ] || [ local/QuickBite.swift -nt target/quickbite-model ]; then
  echo "QuickBite: compiling on-device model adapter -> backend/target/quickbite-model" >&2
  swiftc -parse-as-library -module-cache-path "$PWD/../.cache/swift" local/QuickBite.swift -o target/quickbite-model
else
  echo "QuickBite: model adapter up to date (backend/target/quickbite-model)" >&2
fi
target/quickbite-model --check >&2 || echo "QuickBite: on-device model not ready; chat will report MODEL_UNAVAILABLE until it is." >&2
