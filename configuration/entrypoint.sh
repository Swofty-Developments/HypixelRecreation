#!/bin/sh
set -eu

if [ "$#" -eq 0 ]; then
    if [ -z "${SERVICE_CMD:-}" ]; then
        echo "ERROR: SERVICE_CMD is required (for example: java -jar HypixelCore.jar SKYBLOCK_HUB)." >&2
        exit 1
    fi
    # SERVICE_CMD is an argument list, not shell code. Disable pathname expansion.
    set -f
    set -- $SERVICE_CMD
    set +f
fi

jar=""
if [ "${1:-}" = java ]; then
    previous=""
    for argument do
        if [ "$previous" = -jar ]; then jar="$argument"; break; fi
        previous="$argument"
    done
    if [ -z "$jar" ] || [ ! -s "$jar" ]; then
        echo "ERROR: application JAR is missing or empty: ${jar:-<unspecified>}. Rebuild the image." >&2
        exit 1
    fi
fi

if [ -n "${FORWARDING_SECRET:-}" ]; then
    secret="$FORWARDING_SECRET"
elif [ -s ./configuration_files/forwarding.secret ]; then
    secret=$(cat ./configuration_files/forwarding.secret)
else
    echo "ERROR: FORWARDING_SECRET is required (env var or configuration_files/forwarding.secret)." >&2
    exit 1
fi
[ -n "$secret" ] || { echo "ERROR: forwarding secret is empty." >&2; exit 1; }
printf '%s' "$secret" > ./forwarding.secret

mkdir -p ./configuration
cp -a ./configuration_files/. ./configuration/
if [ ! -f ./configuration/config.yml ]; then
    if [ ! -f ./configuration/config.docker.yml ]; then
        echo "ERROR: configuration/config.yml or config.docker.yml is required." >&2
        exit 1
    fi
    cp ./configuration/config.docker.yml ./configuration/config.yml
fi

secret_yaml=$(printf '%s' "$secret" | jq -Rs .)
escaped_secret=$(printf '%s' "$secret_yaml" | sed 's/[\&|]/\\&/g')
if ! grep -q '^velocity-secret:' ./configuration/config.yml; then
    echo "ERROR: configuration/config.yml is missing velocity-secret." >&2
    exit 1
fi
sed -i "s|^velocity-secret:.*|velocity-secret: $escaped_secret|" ./configuration/config.yml

if [ "$jar" = HypixelCore.jar ]; then
    if ! ls ./configuration/world/*.polar >/dev/null 2>&1 || [ ! -s ./configuration/limbo.schem ]; then
        echo "ERROR: game server requires configuration/world/*.polar and configuration/limbo.schem. Import the world assets and rebuild the image." >&2
        exit 1
    fi
fi

exec "$@"
