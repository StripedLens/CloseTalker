#!/usr/bin/env bash
set -euo pipefail

# Validates that commit author/committer emails use a GitHub noreply address,
# an automated GitHub bot account, or an explicitly approved domain.
#
# Usage:
#   ./scripts/check-commit-email.sh                  # Local pre-commit mode (checks git config user.email)
#   ./scripts/check-commit-email.sh --ci <rev-range> # CI mode (checks commits in <rev-range>)
#
# Optional environment variable:
#   CLOSETALKER_ALLOWED_EMAIL_DOMAINS="example.com,example.org"

# Pre-existing initial commit in public history (must not be rewritten).
LEGACY_EXEMPT_PREFIX="8b700c0"

print_remediation() {
  cat >&2 <<'EOF'

How to fix (configure a GitHub noreply email for this repository):
  1. Find your GitHub noreply address at https://github.com/settings/emails
     (format: <ID>+<username>@users.noreply.github.com).
  2. Set it locally for CloseTalker:
       git config --local user.email "<ID>+<username>@users.noreply.github.com"
  3. If you already created a local unpushed commit with a personal email, amend it:
       git commit --amend --reset-author --no-edit
EOF
}

is_allowed_email() {
  local raw_email="$1"
  local email
  email="$(printf '%s' "$raw_email" | tr '[:upper:]' '[:lower:]')"

  if [ -z "$email" ]; then
    return 1
  fi

  # Standard GitHub noreply addresses (personal or bot accounts).
  # Matches:
  #   <id>+<username>@users.noreply.github.com
  #   <username>@users.noreply.github.com
  #   <id>+<bot-name>[bot]@users.noreply.github.com
  #   <bot-name>[bot]@users.noreply.github.com
  if [[ "$email" =~ ^([0-9]+\+)?[a-z0-9._-]+(\[bot\])?@users\.noreply\.github\.com$ ]]; then
    return 0
  fi

  # GitHub web-flow / system noreply addresses.
  if [[ "$email" == "noreply@github.com" || "$email" == "actions@github.com" ]]; then
    return 0
  fi

  # Optional explicitly approved domains (comma-separated).
  if [ -n "${CLOSETALKER_ALLOWED_EMAIL_DOMAINS:-}" ]; then
    local domain="${email#*@}"
    local IFS=','
    local allowed_domain
    for allowed_domain in $CLOSETALKER_ALLOWED_EMAIL_DOMAINS; do
      # Trim leading/trailing whitespace and lowercase.
      allowed_domain="$(printf '%s' "$allowed_domain" | tr -d '[:space:]' | tr '[:upper:]' '[:lower:]')"
      if [ -n "$allowed_domain" ] && [ "$domain" == "$allowed_domain" ]; then
        return 0
      fi
    done
  fi

  return 1
}

check_local_config() {
  local email="${GIT_AUTHOR_EMAIL:-$(git config user.email 2>/dev/null || true)}"

  if [ -z "$email" ]; then
    echo "ERROR: git user.email is not configured." >&2
    print_remediation
    exit 1
  fi

  if ! is_allowed_email "$email"; then
    echo "ERROR: Disallowed commit email '$email'." >&2
    echo "CloseTalker requires a GitHub noreply address (or an approved bot/domain) to prevent personal email PII from entering public git history." >&2
    print_remediation
    exit 1
  fi

  echo "OK: Commit email '$email' is privacy-compliant."
}

check_ci_range() {
  local range="$1"
  local failed=0
  local checked=0

  while IFS=$'\t' read -r sha author_email committer_email; do
    [ -z "$sha" ] && continue

    if [[ "$sha" == "${LEGACY_EXEMPT_PREFIX}"* ]]; then
      echo "INFO: Skipping pre-existing legacy commit $sha."
      continue
    fi

    checked=$((checked + 1))

    if ! is_allowed_email "$author_email"; then
      echo "ERROR: Commit $sha has disallowed author email: '$author_email'" >&2
      failed=1
    fi

    if ! is_allowed_email "$committer_email"; then
      echo "ERROR: Commit $sha has disallowed committer email: '$committer_email'" >&2
      failed=1
    fi
  done < <(git log --format='%H%x09%ae%x09%ce' "$range")

  if [ "$failed" -ne 0 ]; then
    print_remediation
    exit 1
  fi

  echo "OK: Verified $checked commit(s) in '$range' — all commit emails are privacy-compliant."
}

case "${1:-}" in
  "")
    check_local_config
    ;;
  --ci)
    if [ -z "${2:-}" ]; then
      echo "Usage: $0 --ci <git-revision-range>" >&2
      exit 2
    fi
    check_ci_range "$2"
    ;;
  -h|--help)
    echo "Usage: $0 [--ci <git-revision-range>]"
    exit 0
    ;;
  *)
    echo "Unknown argument: $1" >&2
    echo "Usage: $0 [--ci <git-revision-range>]" >&2
    exit 2
    ;;
esac
