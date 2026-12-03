#!/usr/bin/env bash
# Opens and assigns the runtime buffer PR from the changed CONFIG_FILE. find-open-pull-request.sh has already
# checked that none is open.
# The cb-ubuntu22 runner image has no gh CLI, so the GitHub REST API is called with curl
# (same approach as openapi-allowlist-cleanup.yaml).
#
# Environment: GH_TOKEN, API_URL, SERVER_URL, REPO, BRANCH_NAME, CONFIG_FILE, REVIEW_TEAM (team slug in the
# repository's organization, requested as reviewer), ASSIGNEES (optional, comma-separated GitHub logins), LATEST,
# NEWEST, FIRST_DATE, ADDED, NEW_LATEST.
# Outputs (GITHUB_OUTPUT): pr_created, pr_url, pr_title.
set -euo pipefail

if [ -z "${REVIEW_TEAM}" ] && [ -z "${ASSIGNEES}" ]; then
  echo "ERROR: nobody to notify, set the RUNTIME_PR_TEAM or RUNTIME_PR_ASSIGNEES repository variable" >&2
  exit 1
fi

api() {
  # usage: api METHOD PATH [extra curl args...]; prints response body
  # On an HTTP error the response body is written to stderr, because callers pipe stdout into jq.
  local method="$1" path="$2"; shift 2
  local response
  if ! response=$(curl -sSL --fail-with-body \
    -X "$method" \
    -H "Accept: application/vnd.github+json" \
    -H "Authorization: Bearer $GH_TOKEN" \
    -H "X-GitHub-Api-Version: 2022-11-28" \
    "$@" \
    "$API_URL/$path"); then
    echo "GitHub API call failed: $method $path: $response" >&2
    return 1
  fi
  printf '%s\n' "$response"
}

server_host="${SERVER_URL#https://}"
# Attribute the commit to the token's own account so it links correctly on GHES.
user=$(api GET "user")
actor=$(printf '%s' "$user" | jq -r '.login')
actor_id=$(printf '%s' "$user" | jq -r '.id')
git config user.name "${actor}"
git config user.email "${actor_id}+${actor}@users.noreply.${server_host}"

if [ -n "${ADDED}" ]; then
  title="CB-00000 Add runtimes ${ADDED%%,*}-${NEW_LATEST} ahead of their images"
else
  title="CB-00000 Set cb.runtimes.latest to ${NEW_LATEST}"
fi
git checkout -B "$BRANCH_NAME"
git add "$CONFIG_FILE"
git commit -m "$title"
git push --force "https://x-access-token:${GH_TOKEN}@${server_host}/${REPO}.git" "$BRANCH_NAME"

body=$(cat <<EOF
Automated by \`runtime-buffer-check\`.

The newest runtime in the test image catalog is ${NEWEST} (first image on ${FIRST_DATE}), and \`cb.runtimes.latest\` on master is ${LATEST}, so the runtime buffer is running out.

This PR adds ${ADDED:-no runtime} to \`cb.runtimes.supported\` and sets \`cb.runtimes.latest\` to ${NEW_LATEST}. The new runtimes get the templates of the newest overlay (base + every delta). stage/prod only offer them once the prod image catalog has their images; dev/int list them right away, and create fails at the image lookup until images reach the dev catalog.

Before merging, replace \`CB-00000\` with a real ticket, and check whether a new runtime needs its own template delta: it must be merged before RE publishes its prod images, because nothing on the CB side stops the inherited templates going live once the images land.
EOF
)
created=$(jq -n --arg title "$title" --arg head "$BRANCH_NAME" --arg body "$body" \
            '{title: $title, head: $head, base: "master", body: $body}' \
          | api POST "repos/$REPO/pulls" -H "Content-Type: application/json" --data-binary @-)
pr=$(jq -r '.number' <<< "$created")
pr_url=$(jq -r '.html_url' <<< "$created")
echo "Created PR: ${pr_url}"
# Written before assigning, so the PR is announced on Slack even if assigning fails.
{
  echo "pr_created=true"
  echo "pr_url=${pr_url}"
  echo "pr_title=${title}"
} >> "$GITHUB_OUTPUT"

if [ -n "${ASSIGNEES}" ] && ! jq -n --arg a "$ASSIGNEES" '{assignees: ($a | split(",") | map(select(. != "")))}' \
    | api POST "repos/$REPO/issues/$pr/assignees" -H "Content-Type: application/json" --data-binary @- > /dev/null; then
  echo "::warning::could not assign ${pr_url} to ${ASSIGNEES}"
fi
# The PR author (the PAT's account) cannot be requested as a reviewer.
reviewers=$(jq -n --arg a "$ASSIGNEES" --arg t "$REVIEW_TEAM" --arg actor "$actor" \
              '{reviewers: ($a | split(",") | map(select(. != "" and . != $actor))),
                team_reviewers: ([$t] | map(select(. != "")))}')
if [ "$(jq '.reviewers + .team_reviewers | length' <<< "$reviewers")" -gt 0 ] \
    && ! api POST "repos/$REPO/pulls/$pr/requested_reviewers" -H "Content-Type: application/json" \
      --data-binary "$reviewers" > /dev/null; then
  echo "::warning::could not request reviews on ${pr_url} from ${REVIEW_TEAM:+team ${REVIEW_TEAM}}${REVIEW_TEAM:+${ASSIGNEES:+, }}${ASSIGNEES}"
fi
