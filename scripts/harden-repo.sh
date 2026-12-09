#!/usr/bin/env bash
# Apply the repo's GitHub security settings. Idempotent: safe to re-run (e.g. after making the repo public,
# when more features become available). Needs `gh` logged in as a repo admin.
#
#   scripts/harden-repo.sh [owner/repo]
#
# Every step prints what it does. A step GitHub refuses (plan/visibility limits) prints a warning and the
# script goes on; the summary at the end lists them.
set -euo pipefail

REPO="${1:-NissesSenap/ale-sophamtning}"
# Required status checks = workflow job ids (check run names). Keep in sync with .github/workflows.
REQUIRED_CHECKS=(test lint-workflows)
GITHUB_ACTIONS_APP_ID=15368 # checks must come from GitHub Actions, not any app that can post a status

FAILED=()
say() { printf '\n==> %s\n' "$*"; }
warn() { printf 'WARN: %s\n' "$*" >&2; FAILED+=("$*"); }
api() { gh api -H "Accept: application/vnd.github+json" -H "X-GitHub-Api-Version: 2022-11-28" "$@"; }

# ---------------------------------------------------------------------------------------------------------
say "Reading $REPO (visibility, plan)"
VISIBILITY="$(api "repos/$REPO" --jq .visibility)"
OWNER_TYPE="$(api "repos/$REPO" --jq .owner.type)"
# plan.name is only returned to the account itself (needs the 'user' scope); "unknown" otherwise.
PLAN="$(api user --jq '.plan.name // "unknown"' 2>/dev/null || echo unknown)"
echo "visibility=$VISIBILITY owner_type=$OWNER_TYPE plan=$PLAN"

if [ "$VISIBILITY" != "public" ]; then
  cat >&2 <<EOF

!!! $REPO is $VISIBILITY. On GitHub Free (personal account) these are NOT available for private repos:
!!!   - rulesets (branch + tag)                         -> Pro/Team, or make the repo public
!!!   - environment secrets, deployment tag policies    -> Pro/Team, or public
!!!   - artifact attestations (release.yml skips them)  -> public only (Free/Pro/Team); Enterprise otherwise
!!!   - secret scanning + push protection               -> public only, or GitHub Secret Protection
!!!   - step-security/harden-runner community tier      -> public only (Enterprise tier for private)
!!! Dependabot alerts + security updates and the Actions settings work on private repos.
!!! Steps GitHub refuses will warn and be skipped. Re-run this script after making the repo public.

EOF
fi

# ---------------------------------------------------------------------------------------------------------
# upsert_ruleset NAME JSON: create, or update the ruleset with that name.
upsert_ruleset() {
  local name="$1" body="$2" id
  if ! id="$(api "repos/$REPO/rulesets" --jq ".[] | select(.name == \"$name\") | .id" 2>/dev/null)"; then
    warn "rulesets unavailable (plan/visibility); skipped '$name'"
    return 0
  fi
  if [ -n "$id" ]; then
    echo "updating ruleset '$name' (id $id)"
    api -X PUT "repos/$REPO/rulesets/$id" --input - <<<"$body" >/dev/null || warn "update ruleset '$name' failed"
  else
    echo "creating ruleset '$name'"
    api -X POST "repos/$REPO/rulesets" --input - <<<"$body" >/dev/null || warn "create ruleset '$name' failed"
  fi
}

say "Branch ruleset on the default branch"
# Solo maintainer: 0 approvals (you can't approve your own PR), but every change goes through a PR with green
# checks and resolved conversations. Admin may bypass ONLY when merging a PR (bypass_mode=pull_request), never
# by pushing directly. That bypass is needed for the holidays bot PR: PRs opened with GITHUB_TOKEN don't
# trigger the Test workflow, so its checks never report (or close/reopen the PR to run them).
CHECKS_JSON="$(printf '%s\n' "${REQUIRED_CHECKS[@]}" | jq -R "{context: ., integration_id: $GITHUB_ACTIONS_APP_ID}" | jq -s .)"
BRANCH_RULESET="$(jq -n --argjson checks "$CHECKS_JSON" '{
  name: "main",
  target: "branch",
  enforcement: "active",
  conditions: { ref_name: { include: ["~DEFAULT_BRANCH"], exclude: [] } },
  bypass_actors: [ { actor_id: 5, actor_type: "RepositoryRole", bypass_mode: "pull_request" } ],
  rules: [
    { type: "deletion" },
    { type: "non_fast_forward" },
    { type: "required_linear_history" },
    { type: "pull_request", parameters: {
        required_approving_review_count: 0,
        dismiss_stale_reviews_on_push: true,
        require_code_owner_review: false,
        require_last_push_approval: false,
        required_review_thread_resolution: true,
        allowed_merge_methods: ["squash", "rebase"] } },
    { type: "required_status_checks", parameters: {
        strict_required_status_checks_policy: true,
        do_not_enforce_on_create: false,
        required_status_checks: $checks } }
  ]
}')"
upsert_ruleset "main" "$BRANCH_RULESET"

say "Tag ruleset for v* (only admins and GitHub Actions may create/update/delete release tags)"
# GitHub Actions bypasses so release-please.yml can tag the release it creates. See docs/RELEASING.md.
TAG_RULESET="$(jq -n --argjson app "$GITHUB_ACTIONS_APP_ID" '{
  name: "release-tags",
  target: "tag",
  enforcement: "active",
  conditions: { ref_name: { include: ["refs/tags/v*"], exclude: [] } },
  bypass_actors: [
    { actor_id: 5, actor_type: "RepositoryRole", bypass_mode: "always" },
    { actor_id: $app, actor_type: "Integration", bypass_mode: "always" } ],
  rules: [ { type: "creation" }, { type: "update" }, { type: "deletion" }, { type: "non_fast_forward" } ]
}')"
upsert_ruleset "release-tags" "$TAG_RULESET"

# ---------------------------------------------------------------------------------------------------------
say "Environment 'release' (tags v* only, no approval)"
# No required reviewers: the deployment policies and the tag/branch rulesets gate these environments.
# `reviewers: []` removes reviewers set by earlier versions of this script (checked after 'holidays').
ENV_BODY="$(jq -n '{
  wait_timer: 0,
  prevent_self_review: false,
  reviewers: [],
  deployment_branch_policy: { protected_branches: false, custom_branch_policies: true }
}')"
if ! api -X PUT "repos/$REPO/environments/release" --input - <<<"$ENV_BODY" >/dev/null; then
  warn "environment 'release' with deployment policy refused (plan/visibility)"
  echo "retrying without branch policy (creates the bare environment)"
  api -X PUT "repos/$REPO/environments/release" >/dev/null || warn "could not create environment 'release'"
fi
if api "repos/$REPO/environments/release/deployment-branch-policies" \
     --jq '.branch_policies[] | select(.name == "v*" and .type == "tag") | .id' 2>/dev/null | grep -q .; then
  echo "deployment policy tag 'v*' already present"
else
  echo "adding deployment policy: tag 'v*'"
  api -X POST "repos/$REPO/environments/release/deployment-branch-policies" \
    -f name='v*' -f type=tag >/dev/null || warn "deployment tag policy 'v*' refused (plan/visibility)"
fi

say "Environment 'holidays' (branch main only, no approval; holds HOLIDAYS_SIGNING_KEY)"
# Same body as 'release'. Used by holidays-publish.yml, the only job that writes the 'holidays' release.
# That tag is deliberately outside the v* tag ruleset, so the workflow can create the release; what matters
# is the signature, which only this environment can produce.
if ! api -X PUT "repos/$REPO/environments/holidays" --input - <<<"$ENV_BODY" >/dev/null; then
  warn "environment 'holidays' with deployment policy refused (plan/visibility)"
  echo "retrying without branch policy (creates the bare environment)"
  api -X PUT "repos/$REPO/environments/holidays" >/dev/null || warn "could not create environment 'holidays'"
fi
if api "repos/$REPO/environments/holidays/deployment-branch-policies" \
     --jq '.branch_policies[] | select(.name == "main" and .type == "branch") | .id' 2>/dev/null | grep -q .; then
  echo "deployment policy branch 'main' already present"
else
  echo "adding deployment policy: branch 'main'"
  api -X POST "repos/$REPO/environments/holidays/deployment-branch-policies" \
    -f name=main -f type=branch >/dev/null || warn "deployment branch policy 'main' refused (plan/visibility)"
fi

for env in release holidays; do
  n="$(api "repos/$REPO/environments/$env" \
         --jq '[.protection_rules[]? | select(.type == "required_reviewers")] | length' 2>/dev/null || echo "?")"
  [ "$n" = 0 ] || warn "environment '$env' still has required reviewers ($n); remove them in Settings > Environments"
done

# ---------------------------------------------------------------------------------------------------------
say "Actions: read-only default token, Actions may open PRs (holidays.yml, release-please.yml)"
api -X PUT "repos/$REPO/actions/permissions/workflow" \
  -f default_workflow_permissions=read -F can_approve_pull_request_reviews=true >/dev/null \
  || warn "workflow permissions update failed"
# can_approve_pull_request_reviews=true is the API name for "Allow GitHub Actions to create and approve pull
# requests". With 0 required approvals the approve half grants nothing extra.

say "Actions: require approval for fork PR workflows from all outside contributors"
api -X PUT "repos/$REPO/actions/permissions/fork-pr-contributor-approval" \
  -f approval_policy=all_external_contributors >/dev/null \
  || warn "fork PR approval policy refused (only applies to public repos)"

# ---------------------------------------------------------------------------------------------------------
say "Security features"
echo "Dependabot alerts"
api -X PUT "repos/$REPO/vulnerability-alerts" >/dev/null || warn "enable Dependabot alerts failed"
echo "Dependabot security updates"
api -X PUT "repos/$REPO/automated-security-fixes" >/dev/null || warn "enable Dependabot security updates failed"
echo "Private vulnerability reporting (SECURITY.md points here)"
api -X PUT "repos/$REPO/private-vulnerability-reporting" >/dev/null \
  || warn "private vulnerability reporting refused (public repos only)"
echo "Secret scanning + push protection"
api -X PATCH "repos/$REPO" --input - >/dev/null <<'EOF' || warn "secret scanning/push protection refused (public repo or GitHub Secret Protection needed)"
{ "security_and_analysis": {
    "secret_scanning": { "status": "enabled" },
    "secret_scanning_push_protection": { "status": "enabled" } } }
EOF

# ---------------------------------------------------------------------------------------------------------
say "Summary"
if [ "${#FAILED[@]}" -eq 0 ]; then
  echo "All settings applied."
else
  echo "Skipped/failed (${#FAILED[@]}):"
  printf '  - %s\n' "${FAILED[@]}"
  echo "Most of these need the repo to be public. Re-run after changing visibility."
fi
