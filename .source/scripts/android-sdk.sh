#!/usr/bin/env bash
# The Linux JDK image has no Android SDK. Local runs can use an existing SDK.
set -euo pipefail
if [[ -f android/local.properties || -d "${ANDROID_HOME:-}/platforms/android-37.1" ]]; then exit 0; fi
sdk="$(mktemp -d)"
cd "$sdk"
curl -fsSL --retry 3 https://dl.google.com/android/repository/commandlinetools-linux-17093898_latest.zip -o tools.zip
echo 'c71a5ad028f8cd0ed744b0876beb0007f93d082a7ba3e215685bb2b6420da9d3  tools.zip' | sha256sum -c -
jar xf tools.zip
chmod +x cmdline-tools/bin/*
# Supply enough answers for the SDK package licenses without a SIGPIPE from yes.
printf 'y\n%.0s' {1..100} > answers
bash cmdline-tools/bin/sdkmanager --sdk_root="$sdk" 'platforms;android-37.1' 'build-tools;37.0.0' 'platform-tools' < answers
test -f platforms/android-37.1/android.jar
cd - >/dev/null
printf 'sdk.dir=%s\n' "$sdk" > android/local.properties
