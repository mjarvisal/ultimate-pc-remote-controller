#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
sh android/keyboard/checks/run.sh
sh android/app/checks/run.sh
dotnet run --project windows/Desktop.Tests
dotnet run --project windows/Service.Tests
tests/check-transport.sh
