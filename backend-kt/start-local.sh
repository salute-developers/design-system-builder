#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
COMPOSE_CMD="${COMPOSE_CMD:-docker compose}"
ENV_FILE="$ROOT_DIR/identity-gateway/.env.local"

usage() {
  cat <<'USAGE'
Usage:
  ./start-local.sh [--build-only] [--no-build] [--detach] [--down] [--logs] [--check-java]

This starts backend services only. For first-time Core registration run ./setup-local.sh from the repository root.

Options:
  --build-only  Build fat jars and docker images, then exit.
  --no-build    Skip Gradle jar build.
  --detach      Start docker compose in detached mode.
  --down        Stop local compose stack.
  --logs        Follow compose logs for the local stack.
  --check-java  Find JDK 17, print its version, then exit.
  --help        Show this help.

Environment:
  DSBUILDER_JAVA_HOME  Optional path to JDK 17. Takes precedence over JAVA_HOME.
USAGE
}

log() {
  echo "[identity-gateway] $*"
}

require() {
  command -v "$1" >/dev/null 2>&1 || {
    echo "[identity-gateway] Required command '$1' not found" >&2
    exit 1
  }
}

# shellcheck source=scripts/local-java.sh
source "$ROOT_DIR/scripts/local-java.sh"

load_local_env() {
  if [[ -f "$ENV_FILE" ]]; then
    log "Loading local environment from $ENV_FILE"
    set -a
    # shellcheck disable=SC1090
    source "$ENV_FILE"
    set +a
  fi
}

# shellcheck source=scripts/local-keycloak.sh
source "$ROOT_DIR/scripts/local-keycloak.sh"

BUILD_JAR=true
BUILD_ONLY=false
DETACH=false
DOWN=false
LOGS=false
CHECK_JAVA=false

while [[ $# -gt 0 ]]; do
  case "$1" in
    --build-only)
      BUILD_ONLY=true
      shift
      ;;
    --no-build)
      BUILD_JAR=false
      shift
      ;;
    --detach)
      DETACH=true
      shift
      ;;
    --down)
      DOWN=true
      shift
      ;;
    --logs)
      LOGS=true
      shift
      ;;
    --check-java)
      CHECK_JAVA=true
      shift
      ;;
    --help)
      usage
      exit 0
      ;;
    *)
      echo "[identity-gateway] Unknown option: $1" >&2
      usage >&2
      exit 2
      ;;
  esac
done

if [[ "$CHECK_JAVA" == true ]]; then
  ensure_jdk_17
  java -version
  exit 0
fi

require docker
require curl
require ruby
load_local_env

if ! $COMPOSE_CMD version >/dev/null 2>&1; then
  echo "[identity-gateway] Docker Compose command not found: $COMPOSE_CMD" >&2
  exit 1
fi

cd "$ROOT_DIR"

if [[ "$DOWN" == true ]]; then
  log "Stopping local stack"
  $COMPOSE_CMD -f docker-compose.local.yml stop
  exit 0
fi

if [[ "$LOGS" == true ]]; then
  log "Following local stack logs"
  $COMPOSE_CMD -f docker-compose.local.yml logs -f
  exit 0
fi

if [[ "$BUILD_JAR" == true ]]; then
  ensure_jdk_17
  log "Building the modular backend fat jar"
  "$ROOT_DIR/gradlew" -p "$ROOT_DIR/app" shadowJar
fi

if [[ "$BUILD_ONLY" == true ]]; then
  log "Building compose images"
  $COMPOSE_CMD -f docker-compose.local.yml build
  exit 0
fi

if [[ "${DSBUILDER_BACKEND_ONLY:-1}" == 1 ]]; then
  log "Backend only. This command does not register Core. For first-time setup run ./setup-local.sh from the repository root."
fi
log "Starting the modular backend and its infrastructure"
# Compose removes the previous application containers before binding the monolith port.
# Local data preservation during this transition is not required.
$COMPOSE_CMD -f docker-compose.local.yml up --build --remove-orphans -d
bootstrap_projects_lookup_client "http://localhost:${KEYCLOAK_LOCAL_PORT:-8090}"
$COMPOSE_CMD -f docker-compose.local.yml up --no-deps --wait --wait-timeout 180 backend

if [[ "$DETACH" != true ]]; then
  $COMPOSE_CMD -f docker-compose.local.yml logs -f
fi
