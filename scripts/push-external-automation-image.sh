#!/usr/bin/env bash
set -Eeuo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "$SCRIPT_DIR/.." && pwd)"
FUNCTION_DIR="$REPO_ROOT/functions/external-automation"

REGISTRY="${REGISTRY:-}"
BASE_IMAGE_NAME="${BASE_IMAGE_NAME:-external-automation-base}"
APP_IMAGE_NAME="${APP_IMAGE_NAME:-external-automation}"
PLATFORM="${PLATFORM:-linux/amd64}"
BASE_LATEST_TAG="${BASE_LATEST_TAG:-latest}"

usage() {
    cat <<'EOF'
Usage:
  scripts/push-external-automation-image.sh base [tag]
  scripts/push-external-automation-image.sh app [tag]
  scripts/push-external-automation-image.sh all [tag]

Commands:
  base  Build/push the Chromium + Python dependency base image (slow, infrequent)
  app   Build/push the application image from an existing base image (fast)
  all   Build/push base then app with the same tag

Environment:
  BASE_IMAGE   Full base image ref for app builds
               (default: ${REGISTRY}/${BASE_IMAGE_NAME}:${BASE_TAG:-latest})
  BASE_TAG     Base image tag when BASE_IMAGE is unset for app builds
  BASE_LATEST_TAG
               Latest alias tag pushed by base/all builds and used by default app builds
               Default: latest
  REGISTRY     Required: registry host and namespace for published images
  PLATFORM     Default: linux/amd64
EOF
}

log() {
    printf '[push-external-automation] %s\n' "$*"
}

fail() {
    printf '[push-external-automation] ERROR: %s\n' "$*" >&2
    exit 1
}

require_docker() {
    command -v docker >/dev/null 2>&1 || fail "docker is required"
    docker info >/dev/null 2>&1 || fail "Docker is not running"
    docker buildx version >/dev/null 2>&1 || fail "docker buildx is required"
}

validate_tag() {
    local tag="$1"
    [[ "$tag" =~ ^[A-Za-z0-9._-]+$ ]] || fail "invalid tag: $tag"
}

push_image() {
    local dockerfile="$1"
    local image_ref="$2"
    shift 2

    log "building and pushing ${image_ref} (${PLATFORM})"
    docker buildx build \
        --platform "$PLATFORM" \
        --provenance=false \
        --sbom=false \
        -f "$dockerfile" \
        -t "$image_ref" \
        "$@" \
        --push \
        "$FUNCTION_DIR"
    log "pushed ${image_ref}"
}

push_base() {
    local tag="$1"
    local image_ref="${REGISTRY}/${BASE_IMAGE_NAME}:${tag}"
    local latest_ref="${REGISTRY}/${BASE_IMAGE_NAME}:${BASE_LATEST_TAG}"
    [[ -f "$FUNCTION_DIR/Dockerfile.base" ]] || fail "Dockerfile.base not found: $FUNCTION_DIR/Dockerfile.base"

    if [[ "$tag" == "$BASE_LATEST_TAG" ]]; then
        push_image "$FUNCTION_DIR/Dockerfile.base" "$image_ref"
        printf '%s\n' "$image_ref"
        return
    fi

    push_image "$FUNCTION_DIR/Dockerfile.base" "$image_ref" -t "$latest_ref"
    printf '%s\n' "$image_ref"
    printf '%s\n' "$latest_ref"
}

push_app() {
    local tag="$1"
    local base_image="${BASE_IMAGE:-}"
    local image_ref="${REGISTRY}/${APP_IMAGE_NAME}:${tag}"

    [[ -f "$FUNCTION_DIR/Dockerfile" ]] || fail "Dockerfile not found: $FUNCTION_DIR/Dockerfile"

    if [[ -z "$base_image" ]]; then
        if [[ -n "${BASE_TAG:-}" ]]; then
            base_image="${REGISTRY}/${BASE_IMAGE_NAME}:${BASE_TAG}"
        else
            base_image="${REGISTRY}/${BASE_IMAGE_NAME}:${BASE_LATEST_TAG}"
        fi
    fi

    log "using base image ${base_image}"
    push_image "$FUNCTION_DIR/Dockerfile" "$image_ref" --build-arg "BASE_IMAGE=${base_image}"
    printf '%s\n' "$image_ref"
}

main() {
    local command="app"
    local tag

    case "${1:-}" in
        -h|--help|help)
            usage
            exit 0
            ;;
        base|app|all)
            command="$1"
            shift
            ;;
    esac

    tag="${1:-$(date +%Y%m%d-%H%M%S)}"
    validate_tag "$tag"
    validate_tag "$BASE_LATEST_TAG"
    [[ -z "${BASE_TAG:-}" ]] || validate_tag "$BASE_TAG"

    [[ -n "$REGISTRY" ]] || fail "REGISTRY must specify the target registry and namespace"
    [[ -d "$FUNCTION_DIR" ]] || fail "function directory not found: $FUNCTION_DIR"
    require_docker

    case "$command" in
        base)
            push_base "$tag"
            ;;
        app)
            push_app "$tag"
            ;;
        all)
            push_base "$tag" >/dev/null
            BASE_IMAGE="${REGISTRY}/${BASE_IMAGE_NAME}:${tag}" push_app "$tag"
            ;;
        *)
            usage >&2
            fail "unknown command: $command"
            ;;
    esac
}

main "$@"
