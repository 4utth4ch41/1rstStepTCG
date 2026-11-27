#!/usr/bin/env bash
# A.2.1 REVIEW ARTIFACT — do not run without separate target-specific approval.
# Usage (NOT executed): bash scripts/audit/inspect-postgres-readonly.sh HOST PORT DATABASE ROLE
# No password arguments; psql prompts securely or uses an existing protected .pgpass.
# This script does not create roles, revoke privileges, or modify database objects.
#
# REVIEW / EXECUTION GATES (not executed in A.2.1):
# 1. Owner approves exact HOST, PORT, DATABASE, ROLE and execution window.
#    Naming firststep_tcg here does NOT authorize connecting to it. This phase
#    authorizes preparation only; even an isolated DB requires later approval.
# 2. DBA independently verifies a dedicated login with direct SELECT-only grants,
#    no ownership/memberships, no privileged attributes, no CREATE/TEMP or writable
#    user-routine paths. A PUBLIC grant can cause refusal despite no direct grant.
#    In particular PostgreSQL commonly grants TEMP and routine EXECUTE to PUBLIC.
#    Any provisioning/revocation needs a separate reviewed change; this script
#    neither supplies nor executes such changes.
# 3. Verify trusted PostgreSQL installation/catalog and authentication, and review
#    effective role/database/session settings. SQL checks concern this database,
#    not privileges in other databases, OS access or every extension capability.
#    This inspector's narrow fixed SELECTs are the additional execution boundary;
#    a passing privilege screen is not a universal cluster security certificate.
# 4. Review scripts statically, psql/PostgreSQL compatibility (intended PG16),
#    credential source permissions, SSL/server identity for nonlocal connections,
#    timeout budget and DDL deployment window. No role/password on shared logs.
# 5. Run only after approval, retain output securely outside Git if authorized;
#    metadata/default expressions/history descriptions may themselves be sensitive.
#    This wrapper creates no report files. A complete marker means collection
#    finished, not that migrations are applied, valid or safe to deploy.
#
# SCHEMA DRIFT REVIEW PLAN (manual, no migrate/baseline/repair/validate command):
# - Capture immutable copies/hashes of source V1-V6 in a separately authorized
#   evidence step. SHA-256 identifies source files; it is NOT Flyway CRC checksum.
# - Inspect all observed history rows, baseline markers, failures and versions;
#   never infer V1-V6 application from existing tables alone or require six rows
#   when an explicit baseline legitimately replaces an initial migration.
# - Build expected cumulative schema at each evidenced version: V1 accounts /
#   products / product_images; V2 checks; V3 carts/items; V4 orders/items; V5 order
#   deadlines/recovery/backfill; V6 payments and review-status checks.
# - Compare column types/precision/null/default/identity, PK/FK/UNIQUE/CHECK,
#   validated/deferrable flags, indexes/predicates/validity and sequence definitions.
#   Preserve legacy constraint names where required. Do not compare against
#   proposed V1.4 target tables as if they had already been migrated.
# - Classify MATCH / MISSING / EXTRA / INCOMPATIBLE / UNKNOWN, distinguish pending
#   migrations, deliberate baseline and Hibernate drift. Future/failed/unknown
#   versions or absent/custom history require review, not automatic correction.
# - Compare stored Flyway checksums only via a separately approved offline method
#   matching the managed Flyway version; no Flyway command is invoked here.
# - V5 changes data: schema alone cannot prove its backfill is correct. This
#   inspector intentionally reads NO business rows, counts, fingerprints or PII.
#   Data-quality checks and backup/restore are separate later authorizations.
# - End with a reviewed schema/history evidence report; NO migration permission
#   follows automatically. Snapshot output can age immediately after ROLLBACK.
set -euo pipefail

if [[ $# != 4 ]]; then
  printf 'Usage: %s HOST PORT APPROVED_DATABASE APPROVED_READONLY_ROLE\n' "$0" >&2
  exit 64
fi
audit_host=$1 audit_port=$2 audit_database=$3 audit_role=$4
if [[ ! $audit_host =~ ^[a-zA-Z0-9_.:-]+$ || ! $audit_port =~ ^[0-9]{1,5}$ ]]; then
  printf 'Invalid explicit host/port. Connection strings and socket paths are refused.\n' >&2
  exit 64
fi
if (( 10#$audit_port < 1 || 10#$audit_port > 65535 )); then exit 64; fi
for audit_identifier in "$audit_database" "$audit_role"; do
  if [[ ! $audit_identifier =~ ^[a-zA-Z_][a-zA-Z0-9_]*$ || ${#audit_identifier} -gt 63 ]]; then
    printf 'Use a simple database/role identifier, at most 63 ASCII characters.\n' >&2
    exit 64
  fi
done
audit_directory=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
printf 'Requested target: host=%s port=%s database=%s role=%s\n' \
  "$audit_host" "$audit_port" "$audit_database" "$audit_role"

# Ignore service selection, startup SQL, inherited password and target/role options.
# Password must be provided through psql's terminal prompt or an existing protected
# pgpass file; neither the password nor the file is read/printed by this wrapper.
# Buffer output so an early psql \quit cannot masquerade as a successful audit.
if audit_output=$(
  env -u PGSERVICE -u PGSERVICEFILE -u PGPASSWORD \
    PGOPTIONS='-c default_transaction_read_only=on -c statement_timeout=30000 -c lock_timeout=3000 -c idle_in_transaction_session_timeout=60000 -c search_path=pg_catalog' \
    PGAPPNAME='firststep-A2-readonly-inspector' \
    psql -X --no-psqlrc --host="$audit_host" --port="$audit_port" \
      --dbname="$audit_database" --username="$audit_role" \
      --set=ON_ERROR_STOP=1 --set=expected_database="$audit_database" \
      --set=expected_role="$audit_role" \
      --file="$audit_directory/inspect-postgres-readonly.psql"
); then
  printf '%s\n' "$audit_output"
else
  audit_status=$?
  printf '%s\n' "$audit_output" >&2
  printf 'Inspector failed; no successful completion asserted.\n' >&2
  exit "$audit_status"
fi
if [[ ${audit_output##*$'\n'} != 'A2_INSPECTOR_COMPLETE' ]]; then
  printf 'Inspector refused preflight or stopped early. Treat this run as FAIL.\n' >&2
  exit 1
fi
