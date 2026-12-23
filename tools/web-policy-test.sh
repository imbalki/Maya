#!/usr/bin/env bash
set -eu
cd "$(dirname "$0")/.."
out=build/web-policy
mkdir -p "$out"
javac -encoding UTF-8 -d "$out" app/src/main/java/app/maya/WebPolicy.java tools/WebPolicyTest.java
java -cp "$out" app.maya.WebPolicyTest
