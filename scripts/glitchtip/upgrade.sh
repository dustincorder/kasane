#!/usr/bin/env bash
# Pull new images and recreate containers. Database migrations run automatically
# when the app boots (init_database), so upgrade = pull + up -d.
# Bump GLITCHTIP_TAG in .env first when moving to a new major version —
# check https://glitchtip.com/blog/ for breaking changes.
set -euo pipefail
cd "$(dirname "$0")"

[ -f .env ] || { echo "no .env — run install.sh first" >&2; exit 1; }

if docker compose version >/dev/null 2>&1; then
  COMPOSE="docker compose"
elif command -v docker-compose >/dev/null 2>&1; then
  echo "only legacy 'docker-compose' v1 found — this stack needs Compose v2" \
       "(Debian/Ubuntu: apt install docker-compose-v2) or podman-compose" >&2
  exit 1
elif command -v podman-compose >/dev/null 2>&1; then
  COMPOSE="podman-compose"
elif command -v podman >/dev/null 2>&1 && podman compose version >/dev/null 2>&1; then
  COMPOSE="podman compose"
else
  echo "no compose provider found" >&2; exit 1
fi
# Explicit project name: top-level `name:` breaks legacy docker-compose v1, and
# the directory name is not reliable either.
COMPOSE="$COMPOSE -p kasane-glitchtip"

# Re-activate the tls profile only when Caddy was part of the install
# (--host-proxy installs never created a caddy container). `ps -a` output
# contains the container name either way — portable across compose providers.
PROFILE=""
if $COMPOSE ps -a 2>/dev/null | grep -q caddy; then
  PROFILE="--profile tls"
fi

$COMPOSE $PROFILE pull
$COMPOSE $PROFILE up -d
$COMPOSE ps
echo "upgrade done — watch 'docker logs' (or journalctl for quadlets) of app for migrations"
