#!/usr/bin/env bash
# Finds an open runtime buffer PR (head BRANCH_NAME). While one is open the workflow does nothing else: pushing
# again every day would only re-run its CI.
#
# Environment: GH_TOKEN (read access to pull requests is enough), API_URL, REPO, BRANCH_NAME.
# Outputs (GITHUB_OUTPUT): open_pr, the PR number, empty when there is none.
set -euo pipefail

pr=$(curl -sSL --fail-with-body \
       -H "Accept: application/vnd.github+json" \
       -H "Authorization: Bearer $GH_TOKEN" \
       -H "X-GitHub-Api-Version: 2022-11-28" \
       "$API_URL/repos/$REPO/pulls?state=open&head=${REPO%%/*}:${BRANCH_NAME}" | jq -r '.[0].number // empty')
if [ -n "$pr" ]; then
  echo "PR #${pr} for $BRANCH_NAME is already open, nothing to do."
fi
echo "open_pr=${pr}" >> "$GITHUB_OUTPUT"
