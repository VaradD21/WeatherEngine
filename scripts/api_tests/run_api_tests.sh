#!/usr/bin/env bash
set -e

DIR="$( cd "$( dirname "${BASH_SOURCE[0]}" )" >/dev/null 2>&1 && pwd )"
BASE_URL="${BASE_URL:-https://weatherengine-backend.onrender.com}"

echo "Starting WeatherEngine API test suite against: $BASE_URL"

if command -v node >/dev/null 2>&1; then
  node "$DIR/run_api_tests.js" --base-url "$BASE_URL" "$@"
else
  echo "Error: Node.js is required to execute the test suite."
  exit 1
fi
