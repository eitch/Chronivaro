#!/bin/bash

declare REGISTRY
declare PUSH_TO_REGISTRY

APP_TAG="chronivaro"
JAR_NAME="chronivaro.jar"
APP_PATH="chronivaro-app"
TARGET_PATH="${APP_PATH}/target/${JAR_NAME}"
TARGET_LIB_PATH="${APP_PATH}/target/lib"

REGISTRY="repo.strolch.li"
PUSH_TO_REGISTRY=false
CLEAN_AFTER_PUSH=false
RUN_TESTS=false

declare SCRIPT_DIR
SCRIPT_DIR="$(
  cd "${0%/*}" || exit
  pwd
)"

############################################################
# Logging                                                  #
############################################################
function fail() {
  # log the error to console
  echo 1>&2 -e "$(basename $0): ERROR: $*"

  # exit the script
  exit 1
}
function err() {
  echo 1>&2 -e "$0: ERROR: $*"
  return 1
}
function warn() {
  echo -e "WARN: $*"
}
function info() {
  echo -e "INFO: $*"
}

function is_semver_snapshot() {
  [[ "$1" == *-SNAPSHOT ]]
}

############################################################
# Help                                                     #
############################################################
function usage {
  echo
  echo "Usage: $(basename "${0}") [options] " 2>&1
  echo "   -h   show the help"
  echo "   -p   push to registry"
  echo "   -c   clean local images after pushing"
  echo "   -r   registry to push to"
  echo "   -t   run tests during the application build"
  exit 1
}

############################################################
# Process the input options                                #
############################################################
optstring=":htpcr:"
while getopts ${optstring} arg; do
  case ${arg} in
  h) usage ;;
  t) RUN_TESTS=true ;;
  p) PUSH_TO_REGISTRY=true ;;
  c) CLEAN_AFTER_PUSH=true ;;
  r) REGISTRY="${OPTARG}" ;;
  :) err "Option -$OPTARG requires an argument" || usage ;;
  \?) err "Invalid option: -${OPTARG}" || usage ;;
  esac
done
shift $((OPTIND - 1))
if [[ "$*" != "" ]]; then
  err "Unexpected arguments: $*" || usage
fi

if ! which xmlstarlet >/dev/null; then
  fail "xmlstarlet is not installed!"
fi

cd "${SCRIPT_DIR}" || exit
if ! [[ -f pom.xml ]]; then
  fail "pom.xml does not exist in $(pwd)"
fi

declare VERSION
declare DOCKER_TAG
declare MAJOR
declare MINOR
declare PATCH
declare VERSION_SUFFIX
declare CURRENT_BRANCH
declare -a VERSION_TAGS
declare -a TAG_PATHS

VERSION="$(xmlstarlet sel -t -m _:project -v _:version -n pom.xml)"
if [[ "${VERSION}" =~ ^([0-9]+)\.([0-9]+)\.([0-9]+)(-SNAPSHOT)?$ ]]; then
  MAJOR="${BASH_REMATCH[1]}"
  MINOR="${BASH_REMATCH[2]}"
  PATCH="${BASH_REMATCH[3]}"
else
  fail "Unsupported project version '${VERSION}'. Expected MAJOR.MINOR.PATCH with an optional -SNAPSHOT suffix."
fi

VERSION_SUFFIX=""
if is_semver_snapshot "${VERSION}"; then
  VERSION_SUFFIX="-SNAPSHOT"
fi

VERSION_TAGS=(
  "${MAJOR}${VERSION_SUFFIX}"
  "${MAJOR}.${MINOR}${VERSION_SUFFIX}"
  "${MAJOR}.${MINOR}.${PATCH}${VERSION_SUFFIX}"
)

DOCKER_TAG="${APP_TAG}:${VERSION}"
DOCKER_LATEST_TAG="${APP_TAG}:latest"
CURRENT_BRANCH="$(git branch --show-current 2>/dev/null || true)"

info "Building ${APP_TAG} docker image with tag: ${DOCKER_TAG}, using registry ${REGISTRY}"

MAVEN_ARGS=(clean package)
if [[ "${RUN_TESTS}" == "false" ]]; then
  MAVEN_ARGS+=(-DskipTests)
fi
info "Building application..."
mvn "${MAVEN_ARGS[@]}" || fail "Could not build application"

MISSING_OUTPUTS=()
if ! [[ -f "${TARGET_PATH}" ]]; then
  MISSING_OUTPUTS+=("${TARGET_PATH}")
fi
if ! [[ -d "${TARGET_LIB_PATH}" ]]; then
  MISSING_OUTPUTS+=("${TARGET_LIB_PATH}")
fi
if ((${#MISSING_OUTPUTS[@]})); then
  fail "Maven build did not produce required Docker inputs: ${MISSING_OUTPUTS[*]}"
fi

info "Building image..."
docker image build --no-cache --pull -f Dockerfile --tag "${DOCKER_TAG}" . || fail "Could not build docker image"
info

for version_tag in "${VERSION_TAGS[@]}"; do
  TAG_PATHS+=("${REGISTRY}/docker/${APP_TAG}:${version_tag}")
done
if [[ "${CURRENT_BRANCH}" == "develop" ]]; then
  TAG_PATHS+=("${REGISTRY}/docker/${APP_TAG}:develop")
fi

TAG_LATEST_PATH="${REGISTRY}/docker/${DOCKER_LATEST_TAG}"

if [[ "${PUSH_TO_REGISTRY}" == "true" ]]; then
  info "Pushing image..."

  info "Docker image ${DOCKER_TAG} ready, now tagging and pushing to registry ${REGISTRY}..."

  for tag_path in "${TAG_PATHS[@]}"; do
    info "Tagging ${DOCKER_TAG} for remote tag ${tag_path}"
    docker tag "${DOCKER_TAG}" "${tag_path}" || fail "Could not tag image"
    docker push "${tag_path}" || fail "Could not push image"
    info "Pushed ${tag_path}"
  done

  if ! is_semver_snapshot "${VERSION}"; then
    info "Tagging ${DOCKER_TAG} for latest remote tag ${TAG_LATEST_PATH}"
    docker tag "${DOCKER_TAG}" "${TAG_LATEST_PATH}" || fail "Could not tag image"
    docker push "${TAG_LATEST_PATH}" || fail "Could not push image"
    info
    info "Pushed ${TAG_LATEST_PATH}"
  fi
else
  info "Not pushing to registry."
fi

if [[ "${CLEAN_AFTER_PUSH}" == "true" ]]; then
  info
  info "Cleaning up..."
  docker image remove "${DOCKER_TAG}" || fail "Could not remove image"
  if [[ "${PUSH_TO_REGISTRY}" == "true" ]]; then
    for tag_path in "${TAG_PATHS[@]}"; do
      docker image remove "${tag_path}" || fail "Could not remove image"
    done
    if ! is_semver_snapshot "${VERSION}"; then
      docker image remove "${TAG_LATEST_PATH}" || fail "Could not remove image"
    fi
  fi
  info
fi

info "Done."
exit 0
