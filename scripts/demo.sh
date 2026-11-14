#!/usr/bin/env sh
set -eu
cd "$(dirname "$0")/.."
demo_env=.env.example
if [ -f .env.demo ]; then demo_env=.env.demo; fi
docker compose --env-file "$demo_env" -f compose.demo.yml up -d --wait
./gradlew bootRun --args='--spring.profiles.active=demo --spring.config.import=optional:file:.env.demo[.properties]'
