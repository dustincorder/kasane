#!/usr/bin/env bash
# One-shot GlitchTip deploy: detect docker|podman-compose -> generate .env with
# random secrets -> compose up -> healthcheck -> print the URL and next steps.
#
#   ./install.sh --domain errors.example.com
#   ./install.sh --domain errors.example.com --host-proxy   # no Caddy —
#            the host's own nginx terminates TLS and proxies to 127.0.0.1:8765
#   ./install.sh --domain errors.example.com --engine podman
#   GLITCHTIP_HOST=errors.example.com ./install.sh
#
# Idempotent: an existing .env is kept (no secret rotation on re-run). Run from
# the directory containing docker-compose.yml and Caddyfile — copy this whole
# scripts/glitchtip/ directory to the server, or run it from a repo checkout.
set -euo pipefail
cd "$(dirname "$0")"

GLITCHTIP_HOST="${GLITCHTIP_HOST:-}"
FORCE_ENGINE=""
HOST_PROXY=""
while [ $# -gt 0 ]; do
  case "$1" in
    --domain)   GLITCHTIP_HOST="${2:?'--domain needs a value'}"; shift 2;;
    --domain=*) GLITCHTIP_HOST="${1#*=}"; shift;;
    --engine)   FORCE_ENGINE="${2:?'--engine needs a value'}"; shift 2;;
    --engine=*) FORCE_ENGINE="${1#*=}"; shift;;
    --host-proxy) HOST_PROXY=1; shift;;
    -h|--help)  sed -n '2,11p' "$0"; exit 0;;
    *) echo "unknown argument: $1" >&2; exit 2;;
  esac
done

log()  { printf '\033[1;34m==>\033[0m %s\n' "$*"; }
warn() { printf '\033[1;33mWARN:\033[0m %s\n' "$*" >&2; }
die()  { printf '\033[1;31mERROR:\033[0m %s\n' "$*" >&2; exit 1; }

# --- engine detection --------------------------------------------------------
# Sets COMPOSE to the full compose command (with an explicit project name) and
# ENGINE to docker|podman. `-p` keeps container/volume names stable regardless
# of the directory the files live in; top-level `name:` is not used because
# legacy docker-compose v1 rejects it.
COMPOSE=""
ENGINE=""
detect_engine() {
  case "$FORCE_ENGINE" in
    docker) : ;;
    podman) : ;;
    "") ;;
    *) die "--engine must be docker or podman" ;;
  esac
  if [ "$FORCE_ENGINE" != podman ] && command -v docker >/dev/null 2>&1; then
    if docker compose version >/dev/null 2>&1; then
      COMPOSE="docker compose"; ENGINE=docker; return
    elif command -v docker-compose >/dev/null 2>&1; then
      die "only legacy 'docker-compose' v1 found — this stack needs Compose v2.
       Debian/Ubuntu: apt install docker-compose-v2 (or the plugin from
       https://docs.docker.com/compose/install/linux/), or use podman"
    fi
  fi
  if [ "$FORCE_ENGINE" != docker ] && command -v podman >/dev/null 2>&1; then
    if command -v podman-compose >/dev/null 2>&1; then
      COMPOSE="podman-compose"; ENGINE=podman; return
    elif podman compose version >/dev/null 2>&1; then
      COMPOSE="podman compose"; ENGINE=podman; return
    fi
    die "podman found but no compose provider. Debian/Ubuntu: apt install podman-compose"
  fi
  die "no container engine found. Debian/Ubuntu: apt install docker.io docker-compose-v2
       or (rootless) apt install podman podman-compose"
}
detect_engine
COMPOSE="$COMPOSE -p kasane-glitchtip"
log "engine: $ENGINE ($COMPOSE)"

# Rootless podman cannot bind 80/443 by default — warn early with the fix.
if [ "$ENGINE" = podman ]; then
  if [ "$(podman info --format '{{.Host.Security.Rootless}}' 2>/dev/null)" = "true" ]; then
    FIRST_PORT="$(sysctl -n net.ipv4.ip_unprivileged_port_start 2>/dev/null || echo 1024)"
    if [ "$FIRST_PORT" -gt 80 ]; then
      warn "rootless podman cannot bind ports < $FIRST_PORT; Caddy needs 80/443. Run:"
      warn "  sudo sysctl -w net.ipv4.ip_unprivileged_port_start=80"
      warn "and persist it in /etc/sysctl.d/ — continuing anyway."
    fi
    warn "rootless podman does not restart containers after reboot. For autostart"
    warn "use the quadlets path in README.md (+ loginctl enable-linger)."
  fi
fi

# --- prerequisites ------------------------------------------------------------
[ -f docker-compose.yml ] || die "docker-compose.yml not found next to install.sh"
[ -f Caddyfile ]          || die "Caddyfile not found next to install.sh"
command -v openssl >/dev/null 2>&1 || die "openssl not found"
command -v curl    >/dev/null 2>&1 || warn "curl not found — skipping healthchecks"

if [ -z "$GLITCHTIP_HOST" ] && [ -f .env ]; then
  GLITCHTIP_HOST="$(sed -n 's/^GLITCHTIP_HOST=//p' .env | head -1)"
fi
[ -n "$GLITCHTIP_HOST" ] || die "domain required: ./install.sh --domain errors.example.com"

# --- .env generation (never committed; .gitignore already covers .env) --------
if [ -f .env ]; then
  log ".env exists — keeping it (delete it to regenerate secrets)"
else
  log "generating .env with random secrets"
  umask 077
  {
    echo "GLITCHTIP_HOST=$GLITCHTIP_HOST"
    echo "GLITCHTIP_DOMAIN=https://$GLITCHTIP_HOST"
    echo "GLITCHTIP_TAG=7.0"
    echo "SECRET_KEY=$(openssl rand -hex 32)"
    echo "POSTGRES_PASSWORD=$(openssl rand -hex 24)"
    echo "EMAIL_URL=consolemail://"
    echo "DEFAULT_FROM_EMAIL=glitchtip@$GLITCHTIP_HOST"
    echo "ENABLE_USER_REGISTRATION=False"
    echo "ENABLE_ORGANIZATION_CREATION=True"
    echo "GLITCHTIP_BIND=127.0.0.1:8765"
  } > .env
  chmod 600 .env
fi
# Host-side bind of the app container: "host:port" or bare "port".
GLITCHTIP_BIND="$(sed -n 's/^GLITCHTIP_BIND=//p' .env | head -1)"
GLITCHTIP_BIND="${GLITCHTIP_BIND:-127.0.0.1:8765}"
BIND_PORT="${GLITCHTIP_BIND##*:}"

# --- pull + up ----------------------------------------------------------------
log "pulling images"
$COMPOSE pull
if [ -n "$HOST_PROXY" ]; then
  # No Caddy profile: the host's own nginx terminates TLS and proxies to the
  # app's loopback port (see nginx-host.conf.example).
  log "starting services (host-proxy mode — Caddy profile skipped)"
  $COMPOSE up -d
else
  log "starting services (Caddy terminates TLS)"
  $COMPOSE --profile tls up -d
fi

# --- healthcheck --------------------------------------------------------------
HEALTH_URL="http://127.0.0.1:${BIND_PORT}/_health/"
if command -v curl >/dev/null 2>&1; then
  log "waiting for GlitchTip at $HEALTH_URL"
  ok=""
  for _ in $(seq 1 36); do
    if curl -fsS -m 5 -o /dev/null "$HEALTH_URL" 2>/dev/null; then ok=1; break; fi
    sleep 5
  done
  if [ -z "$ok" ]; then
    warn "app did not answer within ~3 min. Check: $COMPOSE logs app"
    $COMPOSE ps || true
    exit 1
  fi
fi

PUBLIC_URL="https://$GLITCHTIP_HOST"

echo
log "GlitchTip is up"
echo "  local:   $HEALTH_URL (healthy)"

if [ -n "$HOST_PROXY" ]; then
  cat <<EOF
  public:  $PUBLIC_URL (via host nginx — no Caddy running)

Host-proxy mode: GlitchTip listens on $GLITCHTIP_BIND (loopback only).
Point your nginx at it — a ready vhost is nginx-host.conf.example:

  1. Cloudflare Origin Certificate: SSL/TLS -> Origin Server -> Create
     Certificate (15y, covers the domain) -> save as
       /etc/ssl/certs/glitchtip-origin.pem
       /etc/ssl/private/glitchtip-origin.key
  2. sudo cp nginx-host.conf.example /etc/nginx/sites-available/glitchtip
     # edit: server_name, certificate paths, then symlink:
     sudo ln -s /etc/nginx/sites-available/glitchtip /etc/nginx/sites-enabled/
  3. sudo nginx -t && sudo systemctl reload nginx
  4. Cloudflare SSL/TLS mode: Full (strict).
EOF
else
  # TLS may legitimately fail on the first run: DNS propagation or a
  # still-running ACME challenge. Warn, do not fail — the local healthcheck
  # already proved the app.
  TLS_OK=""
  if command -v curl >/dev/null 2>&1 && curl -fsS -m 10 -o /dev/null "$PUBLIC_URL/_health/" 2>/dev/null; then
    TLS_OK=1
  fi
  if [ -n "$TLS_OK" ]; then
    echo "  public:  $PUBLIC_URL (TLS OK)"
  else
    echo "  public:  $PUBLIC_URL (TLS not answering yet — check DNS + ports 80/443,"
    echo "           or give the ACME challenge another minute and re-curl)"
  fi
fi
cat <<EOF

Next steps:
  1. Create the owner account (self-registration is disabled):
       $COMPOSE exec app ./manage.py createsuperuser
  2. Open $PUBLIC_URL, log in, create an organization and a project,
     then copy the project DSN (project Settings -> Client Keys).
  3. Feed the DSN into Kasane builds — see docs/self-hosted-diagnostics.md.

Manage:
  logs:     $COMPOSE logs -f app
  upgrade:  ./upgrade.sh   (pull + recreate; migrations run automatically)
  stop:     $COMPOSE down
EOF
