#!/usr/bin/env bash
# Общий выбор JDK 17; вызывающий скрипт предоставляет функцию log.

java_major_version() {
  local java_binary="$1"
  local version

  [[ -x "$java_binary" ]] || return 1
  version="$("$java_binary" -version 2>&1 | awk -F '"' '/version/ { print $2; exit }')"
  [[ -n "$version" ]] || return 1

  if [[ "$version" == 1.* ]]; then
    version="${version#1.}"
  fi

  printf '%s\n' "${version%%.*}"
}

activate_jdk_17() {
  local java_home="$1"
  local source="$2"
  local major

  [[ -n "$java_home" ]] || return 1
  major="$(java_major_version "$java_home/bin/java" || true)"
  [[ "$major" == "17" ]] || return 1

  export JAVA_HOME="$java_home"
  export PATH="$JAVA_HOME/bin:$PATH"
  log "Using JDK 17 from $source: $JAVA_HOME"
  return 0
}

ensure_jdk_17() {
  local current_java=""
  local current_major=""
  local discovered_java_home=""
  local candidate

  if [[ -n "${DSBUILDER_JAVA_HOME:-}" ]]; then
    if activate_jdk_17 "$DSBUILDER_JAVA_HOME" "DSBUILDER_JAVA_HOME"; then
      return 0
    fi
    log "Ignoring DSBUILDER_JAVA_HOME because it does not point to JDK 17: $DSBUILDER_JAVA_HOME"
  fi

  if [[ -n "${JAVA_HOME:-}" ]]; then
    if activate_jdk_17 "$JAVA_HOME" "JAVA_HOME"; then
      return 0
    fi
    log "Ignoring JAVA_HOME because it does not point to JDK 17: $JAVA_HOME"
  fi

  current_java="$(command -v java || true)"
  if [[ -n "$current_java" ]]; then
    current_major="$(java_major_version "$current_java" || true)"
    if [[ "$current_major" == "17" ]]; then
      unset JAVA_HOME
      log "Using JDK 17 from PATH: $current_java"
      return 0
    fi
  fi

  if [[ "$(uname -s)" == "Darwin" && -x /usr/libexec/java_home ]]; then
    discovered_java_home="$(/usr/libexec/java_home -v 17 2>/dev/null || true)"
    if activate_jdk_17 "$discovered_java_home" "/usr/libexec/java_home"; then
      return 0
    fi
  fi

  for candidate in \
    /opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home \
    /usr/local/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home \
    /usr/lib/jvm/java-17-openjdk \
    /usr/lib/jvm/java-17-openjdk-amd64 \
    /usr/lib/jvm/java-17-openjdk-arm64 \
    /usr/lib/jvm/temurin-17-jdk-amd64 \
    /usr/lib/jvm/*17* \
    "${SDKMAN_CANDIDATES_DIR:-${HOME:-}/.sdkman/candidates}"/java/* \
    "${HOME:-}"/.asdf/installs/java/*; do
    if activate_jdk_17 "$candidate" "system installation"; then
      return 0
    fi
  done

  cat >&2 <<'ERROR'
[identity-gateway] JDK 17 is required to build the Kotlin backend, but it was not found.
[identity-gateway] Install any JDK 17 distribution or point the script to an existing installation:
[identity-gateway]   DSBUILDER_JAVA_HOME=/path/to/jdk-17 ./start-local.sh --detach
[identity-gateway] If the fat jars are already built, use ./start-local.sh --no-build --detach.
ERROR
  return 1
}
