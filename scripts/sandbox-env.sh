#!/usr/bin/env bash
# Exports the sandbox toolchain locations for this repository.
# Usage: source scripts/sandbox-env.sh
set -u

: "${JAVA_HOME:=$HOME/toolchain/jdk-17.0.21.1+2}"
: "${ANDROID_HOME:=$HOME/toolchain/android-sdk}"
export JAVA_HOME ANDROID_HOME
export PATH="$JAVA_HOME/bin:$ANDROID_HOME/platform-tools:$PATH"

if [ ! -f local.properties ]; then
    printf 'sdk.dir=%s\n' "$ANDROID_HOME" > local.properties
    echo "wrote local.properties (sdk.dir=$ANDROID_HOME)"
fi

echo "JAVA_HOME=$JAVA_HOME"
echo "ANDROID_HOME=$ANDROID_HOME"
