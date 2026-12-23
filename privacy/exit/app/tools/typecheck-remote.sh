#!/bin/bash
# SPDX-License-Identifier: Apache-2.0
# Copies the app directory to a scratch directory on the build server and type-checks it there.
#   EXIT_BUILD_SSH   user@host of the build server (kept out of the repository on purpose)
#   EXIT_APP_SCRATCH scratch directory there
#   AOSP_TREE        source tree there, which the check on the server needs (PS-REV-43)
set -o errexit -o nounset -o pipefail
: "${EXIT_BUILD_SSH:?set EXIT_BUILD_SSH=user@host}"
: "${AOSP_TREE:?set AOSP_TREE to the source tree on the build server}"
APP="$(cd "$(dirname "$0")/.." && pwd)"
SCRATCH="${EXIT_APP_SCRATCH:?set EXIT_APP_SCRATCH}"
ssh -o BatchMode=yes "$EXIT_BUILD_SSH" "mkdir -p $SCRATCH/app"
rsync -rlpgoD --checksum --delete --exclude '.typecheck-*' -e "ssh -o BatchMode=yes" "$APP"/ "$EXIT_BUILD_SSH:$SCRATCH/app/"
ssh -o BatchMode=yes "$EXIT_BUILD_SSH" "AOSP_TREE='$AOSP_TREE' bash $SCRATCH/app/tools/typecheck-on-server.sh $SCRATCH"
