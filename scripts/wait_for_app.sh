#!/usr/bin/env bash
# Downloads the app that this run's "Build the installable app" job is still building, once it's there.
# Meanwhile the simulated phone can already be starting. Needs GH_TOKEN with permission to read this run.
set -euo pipefail

for _ in $(seq 150); do
  if gh run download "$GITHUB_RUN_ID" --repo "$GITHUB_REPOSITORY" --name unsigned-app 2>/dev/null; then exit 0; fi
  failed="$(gh api "repos/$GITHUB_REPOSITORY/actions/runs/$GITHUB_RUN_ID/jobs?per_page=100" \
    --jq '.jobs[] | select(.name == "Build the installable app" and .status == "completed" and .conclusion != "success") | .conclusion' || true)"
  if [ -n "$failed" ]; then
    echo "The installable app wasn't built ($failed), so there is nothing to try. See that job."
    exit 1
  fi
  sleep 5
done
echo "The installable app wasn't ready in time."
exit 1
