#!/bin/sh
set -eu

user_agent='HypixelRecreation/1.0 (https://github.com/Swofty-Developments/HypixelRecreation)'
project_metadata=$(curl --fail --location --silent --show-error --retry 1 --connect-timeout 5 --max-time 30 -H "User-Agent: $user_agent" https://fill.papermc.io/v3/projects/velocity)
latest_version=$(printf '%s' "$project_metadata" | jq -er '[.versions[][] | select(test("^[0-9]+\\.[0-9]+\\.[0-9]+$"))][0]')
builds=$(curl --fail --location --silent --show-error --retry 1 --connect-timeout 5 --max-time 30 -H "User-Agent: $user_agent" "https://fill.papermc.io/v3/projects/velocity/versions/$latest_version/builds")
latest_build=$(printf '%s' "$builds" | jq -er 'first(.[] | select(.channel == "STABLE"))')
build_id=$(printf '%s' "$latest_build" | jq -er '.id')
download_url=$(printf '%s' "$latest_build" | jq -er '.downloads["server:default"].url')
expected_sha256=$(printf '%s' "$latest_build" | jq -er '.downloads["server:default"].checksums.sha256')
latest_release="$latest_version-$build_id"
current_release=$(cat velocity.version 2>/dev/null || true)

if [ "$current_release" = "$latest_release" ] && [ -s velocity.jar ]; then
    printf 'Velocity %s is already current\n' "$latest_version" >&2
    exit 0
fi

temporary_jar=velocity.jar.tmp
if ! curl --fail --location --silent --show-error --retry 3 --connect-timeout 20 --max-time 300 -H "User-Agent: $user_agent" -o "$temporary_jar" "$download_url"; then
    rm -f "$temporary_jar"
    exit 1
fi
actual_sha256=$(sha256sum "$temporary_jar" | cut -d ' ' -f 1)
if [ "$actual_sha256" != "$expected_sha256" ]; then
    printf 'Velocity %s build %s has sha256 %s, expected %s\n' "$latest_version" "$build_id" "$actual_sha256" "$expected_sha256" >&2
    rm -f "$temporary_jar"
    exit 1
fi
if ! jar tf "$temporary_jar" >/dev/null; then
    rm -f "$temporary_jar"
    exit 1
fi

mv "$temporary_jar" velocity.jar
printf '%s\n' "$latest_release" > velocity.version.tmp
mv velocity.version.tmp velocity.version
printf 'Updated Velocity to %s build %s\n' "$latest_version" "$build_id" >&2
