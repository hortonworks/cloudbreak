#!/usr/bin/env bash
# Announces the newly created runtime buffer PR on Slack.
# Same Slack bot as the cdp-infra-tools weekly report: chat.postMessage with SLACK_BOT_TOKEN to SLACK_CHANNEL.
# Without the secrets it only warns, the PR is already open.
#
# Environment: SLACK_BOT_TOKEN, SLACK_CHANNEL, PR_URL, PR_TITLE, REVIEW_TEAM, ASSIGNEES.
set -euo pipefail

if [ -z "${SLACK_BOT_TOKEN}" ] || [ -z "${SLACK_CHANNEL}" ]; then
  echo "::warning::SLACK_BOT_TOKEN or SLACK_CHANNEL is not set, no Slack notification for ${PR_URL}"
  exit 0
fi

who="${REVIEW_TEAM:+review requested from ${REVIEW_TEAM}}${REVIEW_TEAM:+${ASSIGNEES:+, }}${ASSIGNEES:+assigned to ${ASSIGNEES}}"
text=":package: Runtime buffer used up, new runtimes PR opened: <${PR_URL}|${PR_TITLE}> (${who})"
# chat.postMessage answers 200 with ok: false on most errors (invalid_auth, not_in_channel, ...).
response=$(jq -n --arg channel "$SLACK_CHANNEL" --arg text "$text" '{channel: $channel, text: $text}' \
  | curl -sSL --retry 3 -X POST \
      -H "Content-Type: application/json; charset=utf-8" \
      -H "Authorization: Bearer ${SLACK_BOT_TOKEN}" \
      --data-binary @- https://slack.com/api/chat.postMessage)
if [ "$(jq -r '.ok' <<< "$response")" != "true" ]; then
  echo "ERROR: Slack returned: $(jq -r '.error // "unknown error"' <<< "$response")" >&2
  exit 1
fi
