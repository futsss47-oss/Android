#!/usr/bin/env bash
# Standalone CI/local regression; pass ANDROID_JSON_JAR to avoid any dependency download.
set -Eeuo pipefail
export LC_ALL=C.UTF-8
root=$(cd "$(dirname "$0")/.." && pwd)
temp=$(mktemp -d)
trap 'rm -rf -- "$temp"' EXIT
jar=${ANDROID_JSON_JAR:-$temp/android-json.jar}
if [[ ! -f "$jar" ]]; then
  curl -fsSL --retry 2 --max-time 60 https://repo.maven.apache.org/maven2/com/vaadin/external/google/android-json/0.0.20131108.vaadin1/android-json-0.0.20131108.vaadin1.jar -o "$jar"
fi
echo "dfb7bae2f404cfe0b72b4d23944698cb716b7665171812a0a4d0f5926c0fac79  $jar" | sha256sum --check --status
keytool -genkeypair -alias loopback -dname "CN=localhost" -ext "SAN=ip:127.0.0.1,dns:localhost" -keyalg EC -validity 1 -keystore "$temp/loopback.p12" -storetype PKCS12 -storepass local-vision-test >/dev/null
mkdir "$temp/classes"
if command -v javac >/dev/null; then compiler=(javac); else compiler=(java -m jdk.compiler/com.sun.tools.javac.Main); fi
"${compiler[@]}" -encoding UTF-8 -cp "$jar" -d "$temp/classes" "$root/app/src/main/java/com/example/aiphoneassistant/ScreenVisionClient.java" "$root/tests/ScreenVisionClientSmoke.java"
java -Djava.awt.headless=true -Djavax.net.ssl.trustStore="$temp/loopback.p12" -Djavax.net.ssl.trustStorePassword=local-vision-test -cp "$jar:$temp/classes" com.example.aiphoneassistant.ScreenVisionClientSmoke "$temp/loopback.p12"
