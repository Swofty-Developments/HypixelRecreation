#!/bin/sh
set -eu

if [ -z "${FORWARDING_SECRET:-}" ]; then
    echo "ERROR: FORWARDING_SECRET is required." >&2
    exit 1
fi
for jar in velocity.jar plugins/SkyBlockProxy.jar; do
    [ -s "$jar" ] || { echo "ERROR: missing or empty $jar. Rebuild the proxy image." >&2; exit 1; }
done
printf '%s' "$FORWARDING_SECRET" > ./forwarding.secret
mkdir -p ./configuration
if [ -f ./configuration_files/config.yml ]; then
    cp ./configuration_files/config.yml ./configuration/config.yml
elif [ -f ./configuration_files/config.docker.yml ]; then
    cp ./configuration_files/config.docker.yml ./configuration/config.yml
fi
if [ -f ./configuration_files/velocity.toml ]; then
    cp ./configuration_files/velocity.toml ./velocity.toml
fi
if [ ! -s ./velocity.toml ] || ! grep -q '^velocity-secret:' ./configuration/config.yml; then
    echo "ERROR: velocity.toml and config.yml with velocity-secret are required." >&2
    exit 1
fi
secret_yaml=$(printf '%s' "$FORWARDING_SECRET" | jq -Rs .)
escaped_secret=$(printf '%s' "$secret_yaml" | sed 's/[\&|]/\\&/g')
sed -i "s|^velocity-secret:.*|velocity-secret: $escaped_secret|" ./configuration/config.yml
exec java -jar velocity.jar
