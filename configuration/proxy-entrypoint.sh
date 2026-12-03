#!/bin/sh
set -eu

if [ -z "${FORWARDING_SECRET:-}" ]; then
    echo "ERROR: FORWARDING_SECRET is required." >&2
    exit 1
fi
[ -s plugins/SkyBlockProxy.jar ] || { echo "ERROR: missing or empty plugins/SkyBlockProxy.jar. Rebuild the proxy image." >&2; exit 1; }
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
if ! update-velocity; then
    if [ -s velocity.jar ]; then
        echo "WARNING: could not update Velocity, starting the velocity.jar already in the image." >&2
    else
        echo "ERROR: could not download Velocity and there is no velocity.jar to start. Rebuild the proxy image." >&2
        exit 1
    fi
fi
exec java -jar velocity.jar
