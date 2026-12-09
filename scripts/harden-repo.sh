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
# by pushing directly.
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
        require_extra_approval_for_unattributed_changes: false,
        allowed_merge_methods: ["squash", "rebase"] } },
    { type: "required_status_checks", parameters: {
        strict_required_status_checks_policy: true,
        do_not_enforce_on_create: false,
        required_status_checks: $checks } }
  ]
}')"
upsert_ruleset "main" "$BRANCH_RULESET"

say "Tag ruleset for v* (create: anyone with write; update/delete: admins only)"
# Creation stays unrestricted so release-please (via the bot app) can create tags. See docs/RELEASING.md.
TAG_RULESET="$(jq -n '{
  name: "release-tags",
  target: "tag",
  enforcement: "active",
  conditions: { ref_name: { include: ["refs/tags/v*"], exclude: [] } },
  bypass_actors: [ { actor_id: 5, actor_type: "RepositoryRole", bypass_mode: "always" } ],
  rules: [ { type: "update" }, { type: "deletion" }, { type: "non_fast_forward" } ]
}')"
upsert_ruleset "release-tags" "$TAG_RULESET"

# ---------------------------------------------------------------------------------------------------------
# No required reviewers: the deployment policies and the tag/branch rulesets gate these environments.
# `reviewers: []` removes reviewers set by earlier versions of this script (checked below).
ENV_BODY="$(jq -n '{
  wait_timer: 0,
  prevent_self_review: false,
  reviewers: [],
  deployment_branch_policy: { protected_branches: false, custom_branch_policies: true }
}')"
# ensure_env ENV POLICY_TYPE POLICY_NAME: environment with one deployment policy, no approval.
ensure_env() {
  local env="$1" type="$2" name="$3"
  if ! api -X PUT "repos/$REPO/environments/$env" --input - <<<"$ENV_BODY" >/dev/null; then
    warn "environment '$env' with deployment policy refused (plan/visibility)"
    echo "retrying without branch policy (creates the bare environment)"
    api -X PUT "repos/$REPO/environments/$env" >/dev/null || warn "could not create environment '$env'"
  fi
  if api "repos/$REPO/environments/$env/deployment-branch-policies" \
       --jq ".branch_policies[] | select(.name == \"$name\" and .type == \"$type\") | .id" 2>/dev/null | grep -q .; then
    echo "deployment policy $type '$name' already present"
  else
    echo "adding deployment policy: $type '$name'"
    api -X POST "repos/$REPO/environments/$env/deployment-branch-policies" -f name="$name" -f type="$type" \
      >/dev/null || warn "deployment $type policy '$name' on '$env' refused (plan/visibility)"
  fi
}

say "Environment 'release' (tags v* only, no approval)"
ensure_env release tag 'v*'

say "Environment 'holidays' (branch main only, no approval; holds HOLIDAYS_SIGNING_KEY)"
# Used by holidays-publish.yml, the only job that writes the 'holidays' release. That tag is deliberately
# outside the v* tag ruleset, so the workflow can create the release; what matters is the signature, which
# only this environment can produce.
ensure_env holidays branch main

say "Environment 'bot' (branch main only, no approval; holds the bot app key from scripts/create-bot-app.sh)"
ensure_env bot branch main

for env in release holidays bot; do
  n="$(api "repos/$REPO/environments/$env" \
         --jq '[.protection_rules[]? | select(.type == "required_reviewers")] | length' 2>/dev/null || echo "?")"
  [ "$n" = 0 ] || warn "environment '$env' still has required reviewers ($n); remove them in Settings > Environments"
done

# ---------------------------------------------------------------------------------------------------------
say "Actions: read-only default token, GITHUB_TOKEN may not open PRs (the bot app does)"
api -X PUT "repos/$REPO/actions/permissions/workflow" \
  -f default_workflow_permissions=read -F can_approve_pull_request_reviews=false >/dev/null \
  || warn "workflow permissions update failed"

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
