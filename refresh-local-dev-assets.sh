#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PLASMA_ANDROID=""
TOKEN_MODULE="tokens/sdds.serv.compose"
BUILD_PLUGIN=1
CORE_VERSION=""
SOURCE_COMMIT=""

usage() {
  cat <<'USAGE'
Usage:
  ./refresh-local-dev-assets.sh --plasma-android path/to/plasma-android [--token-module tokens/sdds.serv.compose]

Updates the files that ./setup-local.sh bundles in local-dev/ and rewrites the provenance in local-dev/README.md:
  - local-dev/compose-preview/preview-compose-plugin.zip   built in plasma-android with previewPluginArtifact
                                                            (needs JDK 17 and Node)
  - local-dev/design-system/theme/                          Android token values of the theme
  - local-dev/design-system/components/                     component package (meta.json and *_config.json)
The theme and the component package are downloaded from the public theme-converter repository
(https://github.com/salute-developers/theme-converter) in the names and versions that the token module declares
in its gradle.properties (theme-name, theme-version, components-name, components-version). Review the diff and
commit the result.

Options:
  --plasma-android DIR   plasma-android checkout. Required.
  --token-module PATH    Token module of plasma-android that declares the theme. Default: tokens/sdds.serv.compose.
  --core-version VERSION Exact Core version (optional).
  --theme-converter-commit SHA  Exact source commit (default: pinned seed manifest).
  --skip-plugin-build    Copy the plugin archive that is already built.
  --help                 Show this help.
USAGE
}

log() {
  echo "[refresh-local-dev] $*"
}

fail() {
  echo "[refresh-local-dev] $*" >&2
  exit 1
}

while [[ $# -gt 0 ]]; do
  case "$1" in
    --plasma-android)
      PLASMA_ANDROID="${2:-}"
      shift 2
      ;;
    --token-module)
      TOKEN_MODULE="${2:-}"
      shift 2
      ;;
    --core-version) CORE_VERSION="${2:-}"; shift 2 ;;
    --theme-converter-commit) SOURCE_COMMIT="${2:-}"; shift 2 ;;
    --skip-plugin-build)
      BUILD_PLUGIN=0
      shift
      ;;
    --help)
      usage
      exit 0
      ;;
    *)
      echo "[refresh-local-dev] Unknown option: $1" >&2
      usage >&2
      exit 2
      ;;
  esac
done

[[ -n "$PLASMA_ANDROID" && -d "$PLASMA_ANDROID" ]] || { usage >&2; fail "Pass the plasma-android checkout with --plasma-android"; }
PLASMA_ANDROID="$(cd "$PLASMA_ANDROID" && pwd)"

if [[ "$BUILD_PLUGIN" == "1" ]]; then
  set --
  [[ -z "$CORE_VERSION" ]] || set -- "-PcoreVersion=$CORE_VERSION"
  log "Building the plugin archive"
  (cd "$PLASMA_ANDROID" && ./gradlew --quiet -p integration-core :preview-compose-plugin:previewPluginArtifact "$@") \
    || fail "The plugin build failed"
fi

ZIP="$PLASMA_ANDROID/integration-core/preview-compose-plugin/build/distributions/preview-compose-plugin.zip"
PROPERTIES="$PLASMA_ANDROID/$TOKEN_MODULE/gradle.properties"
[[ -f "$ZIP" ]] || fail "The plugin archive is missing: $ZIP"
[[ -f "$PROPERTIES" ]] || fail "The token module has no gradle.properties: $PROPERTIES"

EXPECTED_MODULE="$(python3 -c 'import json,sys; print(json.load(open(sys.argv[1]))["sources"]["android"]["module"])' "$ROOT_DIR/local-dev/design-system/compose-seed-manifest.json")"
[[ "$TOKEN_MODULE" == "$EXPECTED_MODULE" ]] || fail "Token module differs from the seed manifest; update the manifest explicitly first"
if [[ -z "$SOURCE_COMMIT" ]]; then
  SOURCE_COMMIT="$(python3 -c 'import json,sys; print(json.load(open(sys.argv[1]))["sources"]["components"]["commit"])' "$ROOT_DIR/local-dev/design-system/compose-seed-manifest.json")"
fi
log "Preparing, adapting and checking the candidate before replacing any bundled files"
python3 "$ROOT_DIR/local-dev/refresh_compose_seed.py" --plasma-android "$PLASMA_ANDROID" \
  --plugin "$ZIP" --source-commit "$SOURCE_COMMIT"
log "Done. Review the resource and provenance diff before committing it."
