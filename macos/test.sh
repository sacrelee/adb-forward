#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
mkdir -p build/cache
cc -Wall -Wextra Sources/AskPass.c -o build/TestAskPass
swiftc -target "$(uname -m)-apple-macosx14.0" -module-cache-path build/cache \
  -swift-version 5 Sources/Tunnel.swift Tests/Tests.swift -o build/Tests
build/Tests
