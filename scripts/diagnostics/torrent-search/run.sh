#!/bin/sh
set -eu
diagnostics_dir=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
repo_dir=$(CDPATH= cd -- "$diagnostics_dir/../../.." && pwd)
output_dir=${1:-"$repo_dir/artifacts/torrentsearch-reliability"}
mkdir -p "$output_dir"
output_dir=$(CDPATH= cd -- "$output_dir" && pwd)
export TORRFRAME_DIAGNOSTICS_SOURCE="$diagnostics_dir"
export TORRFRAME_DIAGNOSTICS_OUTPUT="$output_dir"

# Register an isolated task using the existing Kotlin module and its cached dependencies.
"$repo_dir/scripts/build-local.sh" -I "$diagnostics_dir/diagnostics.gradle" \
    :torrent-search:diagnoseSearch -PtorrframeBuildRoot="$output_dir/build"
