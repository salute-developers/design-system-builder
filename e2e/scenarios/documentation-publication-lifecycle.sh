#!/usr/bin/env bash
set -euo pipefail

# shellcheck source=../lib/common.sh
source "$E2E_ROOT/lib/common.sh"
e2e_load_context

e2e_require docker
e2e_require tar

e2e_log "Scenario documentation-publication-lifecycle: checking replacement and exact cleanup"

backend_compose=(
  docker compose
  --project-directory "$E2E_ROOT/../backend-kt"
  --file "$E2E_ROOT/../backend-kt/docker-compose.local.yml"
)
if [[ -n "${E2E_BACKEND_COMPOSE_OVERRIDE:-}" ]]; then
  backend_compose+=(--file "$E2E_BACKEND_COMPOSE_OVERRIDE")
fi
owner_token="$(e2e_access_token "$E2E_OWNER_USERNAME")"
scenario_dir="$E2E_ARTIFACTS_DIR/documentation-publication-lifecycle"
mkdir -p "$scenario_dir"

psql_query() {
  "${backend_compose[@]}" exec -T documentation-db \
    psql --username documentation --dbname documentation_service \
      --no-align --tuples-only --set ON_ERROR_STOP=1 --command "$1"
}

cleanup_publication() {
  "${backend_compose[@]}" run --rm --no-deps -T --entrypoint java backend -cp /app/backend.jar \
    com.dsbuilder.documentation.app.PublicationCleanupCommand "$@"
}

bucket_keys() {
  "${backend_compose[@]}" run --rm --no-deps -T --entrypoint /bin/sh minio-init \
    -c 'mc alias set local http://minio:9000 minio minio123 >/dev/null && mc ls --recursive --json local/documentation-bundles/' |
    jq -r 'select(.type == "file") | .key'
}

assert_objects_present() {
  local keys_file="$1" key
  bucket_keys > "$scenario_dir/minio-keys.txt"
  while IFS= read -r key; do
    grep -Fxq -- "$key" "$scenario_dir/minio-keys.txt" || e2e_fail "Expected MinIO object is missing: $key"
  done < "$keys_file"
}

assert_objects_absent() {
  local keys_file="$1" key
  bucket_keys > "$scenario_dir/minio-keys.txt"
  while IFS= read -r key; do
    if grep -Fxq -- "$key" "$scenario_dir/minio-keys.txt"; then
      e2e_fail "Cleanup left an exact MinIO object behind: $key"
    fi
  done < "$keys_file"
}

create_bundle() {
  local name="$1"
  local version="$2"
  local marker="$3"
  local fixture="$scenario_dir/$name"
  local archive="$scenario_dir/$name.tar.gz"

  mkdir -p "$fixture/content" "$fixture/assets" "$fixture/meta"
  jq --null-input \
    --arg design_system_id "$design_system_id" \
    --arg version "$version" \
    '{
      schemaVersion: "1.0",
      designSystem: {id: $design_system_id, version: $version},
      platform: "compose",
      artifacts: [
        {type: "RESOLVED_DOCS", path: "docs.json", format: "dsb-resolved-docs-v1"},
        {type: "CONTENT_ROOT", path: "content/", format: null},
        {type: "SCREENSHOTS", path: "assets/", format: null},
        {type: "COMPONENTS_INFO", path: "meta/components-info.json", format: "sdds-compose-components-info-v1"}
      ]
    }' > "$fixture/manifest.json"
  jq --null-input --arg marker "$marker" \
    '{navigation: [{
      title: $marker,
      subjects: ["components.lifecycle"],
      path: "components/lifecycle",
      contentRefs: [{source: "Core", path: "content/lifecycle.md"}]
    }]}' > "$fixture/docs.json"
  printf '# %s\n\n![Lifecycle](../assets/lifecycle.svg)\n' "$marker" > "$fixture/content/lifecycle.md"
  printf '<svg xmlns="http://www.w3.org/2000/svg" width="8" height="8"><title>%s</title></svg>\n' \
    "$marker" > "$fixture/assets/lifecycle.svg"
  jq --null-input --arg marker "$marker" \
    '{
      name: $marker,
      packageName: "com.example.lifecycle",
      components: [{
        key: "lifecycle",
        coreName: $marker,
        styleName: $marker,
        props: [{name: "size", values: ["m"], defaultValue: "m"}],
        styleApi: {
          packageName: "com.example.lifecycle",
          stylesClassName: "LifecycleStyles",
          params: [{name: "size", type: "enum", values: [{value: "m", codeName: "M"}]}]
        },
        variations: [{name: "m", composeReference: "Lifecycle.M", props: [{name: "size", value: "m"}]}]
      }]
    }' > "$fixture/meta/components-info.json"
  COPYFILE_DISABLE=1 tar -czf "$archive" -C "$fixture" manifest.json docs.json content assets meta
  printf '%s' "$archive"
}

publish_bundle() {
  local archive="$1"
  local name="$2"
  local response_file="$scenario_dir/$name-accepted.json"
  local status

  status="$(
    e2e_http_status "$response_file" \
      --request POST "$E2E_GATEWAY_URL/api/projects/$E2E_PROJECT_ID/documentation/bundles" \
      --header "Authorization: Bearer $owner_token" \
      --form "bundle=@$archive;type=application/gzip"
  )"
  e2e_assert_equals "202" "$status" "Documentation bundle was not accepted"
  jq --exit-status --raw-output '.jobId' "$response_file"
}

wait_for_published_job() {
  local job_id="$1"
  local name="$2"
  local response_file="$scenario_dir/$name-job.json"
  local status
  local job_status

  for _ in {1..120}; do
    status="$(
      e2e_http_status "$response_file" \
        "$E2E_GATEWAY_URL/api/projects/$E2E_PROJECT_ID/documentation/ingestion-jobs/$job_id" \
        --header "Authorization: Bearer $owner_token"
    )"
    if [[ "$status" == "200" ]]; then
      job_status="$(jq --exit-status --raw-output '.status' "$response_file")"
      [[ "$job_status" == "published" ]] && return 0
      [[ "$job_status" == "failed" ]] && e2e_fail "Documentation job failed: $(jq -c '.diagnostics' "$response_file")"
    fi
    sleep 0.25
  done
  e2e_fail "Documentation job did not reach published state: $job_id"
}

active_publication() {
  local version="$1"
  local output_file="$2"
  local status

  status="$(
    e2e_http_status "$output_file" \
      --get "$E2E_GATEWAY_URL/api/projects/$E2E_PROJECT_ID/documentation/publications/active" \
      --header "Authorization: Bearer $owner_token" \
      --data-urlencode "designSystemId=$design_system_id" \
      --data-urlencode "version=$version" \
      --data-urlencode 'platform=compose'
  )"
  e2e_assert_equals "200" "$status" "Active publication is not readable for version $version"
  jq --exit-status --raw-output '.publicationId' "$output_file"
}

wait_for_cleanup() {
  local old_publication_id="$1"

  for _ in {1..120}; do
    if [[ "$(psql_query "SELECT count(*) FROM documentation_publications WHERE id = '$old_publication_id'")" == "0" ]]; then
      return 0
    fi
    sleep 0.25
  done
  e2e_fail "Superseded publication was not cleaned: $old_publication_id"
}

design_system_response="$scenario_dir/design-system.json"
design_system_payload="$(
  jq --null-input \
    --arg name "E2E lifecycle $E2E_RUN_ID" \
    --arg project_name "e2e-lifecycle-$E2E_RUN_ID" \
    --arg project_id "$E2E_PROJECT_ID" \
    '{name: $name, projectName: $project_name, projectId: $project_id}'
)"
status="$(
  e2e_http_status "$design_system_response" \
    --request POST "$E2E_GATEWAY_URL/api/projects/$E2E_PROJECT_ID/design-systems" \
    --header "Authorization: Bearer $owner_token" \
    --header 'Content-Type: application/json' \
    --data "$design_system_payload"
)"
e2e_assert_equals "201" "$status" "Lifecycle design system creation failed"
design_system_id="$(jq --exit-status --raw-output '.id' "$design_system_response")"

control_archive="$(create_bundle control-v1 1.0.0 control-v1)"
# Both HTTP clients submit the first copy concurrently; no publication of this digest exists yet.
bucket_keys | LC_ALL=C sort > "$scenario_dir/keys-before-race.txt"
# Hold the same digest lock until PostgreSQL sees both HTTP requests waiting for it.
race_sha="$(openssl dgst -sha256 "$control_archive" | awk '{print $NF}')"
psql_query "BEGIN;
  SET LOCAL application_name = 'docs-race-barrier';
  SELECT pg_advisory_xact_lock(hashtextextended('documentation-upload:$E2E_PROJECT_ID:$race_sha', 0));
  DO \$\$ BEGIN
    FOR i IN 1..400 LOOP
      IF (SELECT count(*) FROM pg_locks waiter JOIN pg_locks holder
          USING (locktype, database, classid, objid, objsubid)
          WHERE holder.pid = pg_backend_pid() AND holder.granted AND NOT waiter.granted
            AND holder.locktype = 'advisory') = 2 THEN RETURN; END IF;
      PERFORM pg_sleep(0.05);
    END LOOP;
    RAISE EXCEPTION 'Two uploads did not overlap at the digest lock';
  END \$\$; COMMIT;" > "$scenario_dir/race-barrier.txt" &
barrier_pid=$!
for _ in {1..100}; do
  barrier_ready="$(psql_query "SELECT count(*) FROM pg_locks l JOIN pg_stat_activity a USING(pid)
    WHERE a.application_name='docs-race-barrier' AND l.locktype='advisory' AND l.granted")"
  [[ "$barrier_ready" == "1" ]] && break
  sleep 0.05
done
e2e_assert_equals "1" "$barrier_ready" "Database barrier was not acquired"
publish_bundle "$control_archive" race-a > "$scenario_dir/race-a.job" &
first_pid=$!
publish_bundle "$control_archive" race-b > "$scenario_dir/race-b.job" &
second_pid=$!
wait "$barrier_pid"
wait "$first_pid"
wait "$second_pid"
control_job="$(cat "$scenario_dir/race-a.job")"
e2e_assert_equals "$control_job" "$(cat "$scenario_dir/race-b.job")" "Concurrent uploads created different jobs"
control_bundle="$(jq -er '.bundleId' "$scenario_dir/race-a-accepted.json")"
e2e_assert_equals "$control_bundle" "$(jq -er '.bundleId' "$scenario_dir/race-b-accepted.json")" "Concurrent uploads created different bundles"
wait_for_published_job "$control_job" control-v1
control_publication="$(active_publication 1.0.0 "$scenario_dir/control-active-before.json")"
bucket_keys | LC_ALL=C sort > "$scenario_dir/keys-after-race.txt"
comm -13 "$scenario_dir/keys-before-race.txt" "$scenario_dir/keys-after-race.txt" > "$scenario_dir/race-new-keys.txt"
e2e_assert_equals 4 "$(awk 'END {print NR}' "$scenario_dir/race-new-keys.txt")" "Expected one archive and three published files"
repeat_job="$(publish_bundle "$control_archive" sequential)"
e2e_assert_equals "$control_job" "$repeat_job" "Sequential upload created a new job"
e2e_assert_equals "$control_bundle" "$(jq -er '.bundleId' "$scenario_dir/sequential-accepted.json")" "Sequential upload created a new bundle"
bucket_keys | LC_ALL=C sort > "$scenario_dir/keys-after-repeat.txt"
diff -u "$scenario_dir/keys-after-race.txt" "$scenario_dir/keys-after-repeat.txt"
e2e_assert_equals "1/1/1" "$(psql_query "SELECT count(DISTINCT b.id) || '/' || count(DISTINCT j.id) || '/' || count(DISTINCT p.id)
  FROM documentation_bundles b JOIN ingestion_jobs j ON j.bundle_id=b.id LEFT JOIN documentation_publications p ON p.bundle_id=b.id
  WHERE b.design_system_id='$design_system_id' AND b.design_system_version='1.0.0'")" "Unexpected database counts"

old_archive="$(create_bundle lifecycle-old 2.0.0 lifecycle-old)"
old_job="$(publish_bundle "$old_archive" lifecycle-old)"
wait_for_published_job "$old_job" lifecycle-old
old_publication="$(active_publication 2.0.0 "$scenario_dir/lifecycle-old-active.json")"
old_bundle="$(psql_query "SELECT bundle_id FROM documentation_publications WHERE id = '$old_publication'")"
old_raw_key="$(psql_query "SELECT storage_key FROM documentation_bundles WHERE id = '$old_bundle'")"
old_payload_state="$(psql_query "
  SELECT concat_ws(',',
    (SELECT count(*) > 0 FROM documentation_navigation_nodes WHERE publication_id = '$old_publication'),
    (SELECT count(*) > 0 FROM documentation_pages WHERE publication_id = '$old_publication'),
    (SELECT count(*) > 0 FROM documentation_content WHERE publication_id = '$old_publication'),
    (SELECT count(*) > 0 FROM documentation_assets WHERE publication_id = '$old_publication'),
    (SELECT count(*) > 0 FROM structured_artifacts WHERE publication_id = '$old_publication'),
    (SELECT count(*) > 0 FROM code_bindings WHERE publication_id = '$old_publication'),
    (SELECT count(*) > 0 FROM structured_lookup_terms WHERE publication_id = '$old_publication'),
    (SELECT count(*) > 0 FROM knowledge_chunks WHERE publication_id = '$old_publication')
  )
")"
e2e_assert_equals "t,t,t,t,t,t,t,t" "$old_payload_state" \
  "Old publication fixture did not exercise every persisted payload type"
psql_query "
  SELECT link.content_id || '|' || link.asset_id
  FROM documentation_content_assets link
  JOIN documentation_content content ON content.id = link.content_id
  WHERE content.publication_id = '$old_publication'
  ORDER BY 1
" > "$scenario_dir/old-content-asset-links.txt"
[[ -s "$scenario_dir/old-content-asset-links.txt" ]] || e2e_fail "Old publication has no content-to-asset link"
psql_query "
  SELECT storage_key FROM documentation_content WHERE publication_id = '$old_publication'
  UNION SELECT storage_key FROM documentation_assets WHERE publication_id = '$old_publication'
  UNION SELECT storage_key FROM structured_artifacts WHERE publication_id = '$old_publication'
  ORDER BY 1
" > "$scenario_dir/old-publication-object-keys.txt"
printf '%s\n' "$old_raw_key" >> "$scenario_dir/old-publication-object-keys.txt"
assert_objects_present "$scenario_dir/old-publication-object-keys.txt"

new_archive="$(create_bundle lifecycle-new 2.0.0 lifecycle-new)"
new_job="$(publish_bundle "$new_archive" lifecycle-new)"
wait_for_published_job "$new_job" lifecycle-new
new_publication="$(active_publication 2.0.0 "$scenario_dir/lifecycle-new-active.json")"
[[ "$new_publication" != "$old_publication" ]] || e2e_fail "Repeated publication did not switch the active snapshot"

# Roll back to a retained snapshot, then restore the replacement without creating additional keys.
bucket_keys | LC_ALL=C sort > "$scenario_dir/keys-before-reactivation.txt"
for label in old new; do
  if [[ "$label" == old ]]; then
    archive="$old_archive"; expected_job="$old_job"; expected_publication="$old_publication"
  else
    archive="$new_archive"; expected_job="$new_job"; expected_publication="$new_publication"
  fi
  replay="$(publish_bundle "$archive" "reactivate-$label")"
  e2e_assert_equals "$expected_job" "$replay" "Reactivation created another job"
  wait_for_published_job "$replay" "reactivate-$label"
  e2e_assert_equals "$expected_publication" "$(active_publication 2.0.0 "$scenario_dir/reactivated-$label.json")" "Wrong snapshot reactivated"
done
bucket_keys | LC_ALL=C sort > "$scenario_dir/keys-after-reactivation.txt"
diff -u "$scenario_dir/keys-before-reactivation.txt" "$scenario_dir/keys-after-reactivation.txt"

old_state="$(psql_query "
  SELECT publication.status || ':' || cleanup.state
  FROM documentation_publications publication
  JOIN publication_cleanup_jobs cleanup ON cleanup.publication_id = publication.id
  WHERE publication.id = '$old_publication'
")"
e2e_assert_equals "superseded:pending" "$old_state" "Replacement did not create an observable pending cleanup job"
new_bundle="$(psql_query "SELECT bundle_id FROM documentation_publications WHERE id = '$new_publication'")"
new_raw_key="$(psql_query "SELECT storage_key FROM documentation_bundles WHERE id = '$new_bundle'")"
psql_query "
  SELECT storage_key FROM documentation_content WHERE publication_id = '$new_publication'
  UNION SELECT storage_key FROM documentation_assets WHERE publication_id = '$new_publication'
  UNION SELECT storage_key FROM structured_artifacts WHERE publication_id = '$new_publication'
  ORDER BY 1
" > "$scenario_dir/new-publication-object-keys.txt"
printf '%s\n' "$new_raw_key" >> "$scenario_dir/new-publication-object-keys.txt"

control_bundle="$(psql_query "SELECT bundle_id FROM documentation_publications WHERE id = '$control_publication'")"
control_raw_key="$(psql_query "SELECT storage_key FROM documentation_bundles WHERE id = '$control_bundle'")"
psql_query "
  SELECT storage_key FROM documentation_content WHERE publication_id = '$control_publication'
  UNION SELECT storage_key FROM documentation_assets WHERE publication_id = '$control_publication'
  UNION SELECT storage_key FROM structured_artifacts WHERE publication_id = '$control_publication'
  ORDER BY 1
" > "$scenario_dir/control-publication-object-keys.txt"
printf '%s\n' "$control_raw_key" >> "$scenario_dir/control-publication-object-keys.txt"

# Make another superseded publication eligible, so a queue-wide claim is observable.
other_archive="$(create_bundle other-v3 3.0.0 other-v3)"
other_job="$(publish_bundle "$other_archive" other-old)"
wait_for_published_job "$other_job" other-old
other_pending="$(active_publication 3.0.0 "$scenario_dir/other-old.json")"
other_archive="$(create_bundle replacement-v3 3.0.0 replacement-v3)"
other_job="$(publish_bundle "$other_archive" other-new)"
wait_for_published_job "$other_job" other-new

cleanup_publication preview "$old_publication" > "$scenario_dir/cleanup-preview.jsonl"
jq -rs 'map(.key) | sort | .[]' "$scenario_dir/cleanup-preview.jsonl" > "$scenario_dir/preview-keys.txt"
LC_ALL=C sort "$scenario_dir/old-publication-object-keys.txt" > "$scenario_dir/expected-keys.txt"
diff -u "$scenario_dir/expected-keys.txt" "$scenario_dir/preview-keys.txt"
assert_objects_present "$scenario_dir/old-publication-object-keys.txt"
e2e_assert_equals "pending:0" "$(psql_query "SELECT state || ':' || attempt FROM publication_cleanup_jobs WHERE publication_id='$old_publication'")" "Preview mutated the job"
if cleanup_publication apply "$new_publication" > "$scenario_dir/active-refusal.log" 2>&1; then
  e2e_fail "Cleanup accepted an active publication"
fi
grep -Fq "NoWork" "$scenario_dir/active-refusal.log"

for _ in {1..120}; do
  ready_jobs="$(psql_query "SELECT count(*) FROM publication_cleanup_jobs
    WHERE publication_id IN ('$old_publication', '$other_pending') AND state='pending' AND eligible_at <= now()")"
  [[ "$ready_jobs" == "2" ]] && break
  sleep 0.25
done
e2e_assert_equals "2" "$ready_jobs" "Both cleanup jobs must be eligible"
# Select the newer eligible job first: the background worker would take the older one.
cleanup_publication apply "$other_pending"
wait_for_cleanup "$other_pending"
e2e_assert_equals "pending:0" "$(psql_query "SELECT state || ':' || attempt FROM publication_cleanup_jobs WHERE publication_id='$old_publication'")" "Cleanup claimed a different publication"
assert_objects_present "$scenario_dir/old-publication-object-keys.txt"
# The continuous worker should still drain the remaining eligible job after explicit opt-in.
DOCUMENTATION_CLEANUP_ENABLED=true "${backend_compose[@]}" up --detach --no-deps --wait backend
wait_for_cleanup "$old_publication"

old_postgres_state="$(psql_query "
  SELECT concat_ws(',',
    (SELECT count(*) FROM documentation_publications WHERE id = '$old_publication'),
    (SELECT count(*) FROM publication_cleanup_jobs WHERE publication_id = '$old_publication'),
    (SELECT count(*) FROM documentation_navigation_nodes WHERE publication_id = '$old_publication'),
    (SELECT count(*) FROM documentation_pages WHERE publication_id = '$old_publication'),
    (SELECT count(*) FROM documentation_content WHERE publication_id = '$old_publication'),
    (SELECT count(*) FROM documentation_assets WHERE publication_id = '$old_publication'),
    (SELECT count(*) FROM structured_artifacts WHERE publication_id = '$old_publication'),
    (SELECT count(*) FROM code_bindings WHERE publication_id = '$old_publication'),
    (SELECT count(*) FROM structured_lookup_terms WHERE publication_id = '$old_publication'),
    (SELECT count(*) FROM knowledge_chunks WHERE publication_id = '$old_publication'),
    (SELECT count(*) FROM active_documentation_publications WHERE publication_id = '$old_publication')
  )
")"
printf '%s\n' "$old_postgres_state" > "$scenario_dir/old-postgres-state-after.txt"
e2e_assert_equals "0,0,0,0,0,0,0,0,0,0,0" "$old_postgres_state" \
  "Cleanup left rows belonging to the superseded publication"

storage_deleted="$(psql_query "SELECT storage_deleted_at IS NOT NULL FROM documentation_bundles WHERE id = '$old_bundle'")"
e2e_assert_equals "t" "$storage_deleted" "Old bundle metadata does not record storage deletion"
while IFS='|' read -r content_id asset_id; do
  link_count="$(psql_query "SELECT count(*) FROM documentation_content_assets WHERE content_id = '$content_id' AND asset_id = '$asset_id'")"
  e2e_assert_equals "0" "$link_count" "Cleanup left an exact content-to-asset link"
done < "$scenario_dir/old-content-asset-links.txt"
assert_objects_absent "$scenario_dir/old-publication-object-keys.txt"

new_state="$(psql_query "SELECT status || ':' || (bundle.storage_deleted_at IS NULL)::text FROM documentation_publications publication JOIN documentation_bundles bundle ON bundle.id = publication.bundle_id WHERE publication.id = '$new_publication'")"
control_state="$(psql_query "SELECT status || ':' || (bundle.storage_deleted_at IS NULL)::text FROM documentation_publications publication JOIN documentation_bundles bundle ON bundle.id = publication.bundle_id WHERE publication.id = '$control_publication'")"
e2e_assert_equals "published:true" "$new_state" "New active publication was changed by cleanup"
e2e_assert_equals "published:true" "$control_state" "Control version was changed by cleanup"
new_payload_preserved="$(psql_query "SELECT count(*) > 0 FROM structured_lookup_terms WHERE publication_id = '$new_publication'")"
control_payload_preserved="$(psql_query "SELECT count(*) > 0 FROM structured_lookup_terms WHERE publication_id = '$control_publication'")"
e2e_assert_equals "t" "$new_payload_preserved" "New publication payload rows were removed by cleanup"
e2e_assert_equals "t" "$control_payload_preserved" "Control version payload rows were removed by cleanup"
assert_objects_present "$scenario_dir/new-publication-object-keys.txt"
assert_objects_present "$scenario_dir/control-publication-object-keys.txt"

active_new_after="$(active_publication 2.0.0 "$scenario_dir/lifecycle-new-active-after.json")"
active_control_after="$(active_publication 1.0.0 "$scenario_dir/control-active-after.json")"
e2e_assert_equals "$new_publication" "$active_new_after" "New publication is no longer active after cleanup"
e2e_assert_equals "$control_publication" "$active_control_after" "Control version is no longer active after cleanup"

for publication in "$new_publication" "$control_publication"; do
  publication_url="$E2E_GATEWAY_URL/api/projects/$E2E_PROJECT_ID/documentation/publications/$publication"
  curl -fsS -H "Authorization: Bearer $owner_token" "$publication_url/pages/components/lifecycle" > "$scenario_dir/page-$publication.json"
  asset="$(jq -er '.assets[] | select(.path == "assets/lifecycle.svg") | .id' "$scenario_dir/page-$publication.json")"
  curl -fsS -H "Authorization: Bearer $owner_token" "$publication_url/assets/$asset" > "$scenario_dir/asset-$publication.svg"
  grep -Fq '<svg' "$scenario_dir/asset-$publication.svg"
done
# The raw key was physically removed: a new upload can now publish the same bytes again.
fresh_job="$(publish_bundle "$old_archive" after-cleanup)"
[[ "$fresh_job" != "$old_job" ]] || e2e_fail "Reused a cleaned publication"
wait_for_published_job "$fresh_job" after-cleanup

if [[ -n "${E2E_BACKEND_COMPOSE_OVERRIDE:-}" ]]; then
  # Only the disposable project injects a database failure after the real S3 PUT.
  fault_archive="$(create_bundle interrupted-v4 4.0.0 interrupted)"
  fault_sha="$(openssl dgst -sha256 "$fault_archive" | awk '{print $NF}')"
  psql_query "ALTER TABLE documentation_bundles ADD CONSTRAINT e2e_interrupt_acceptance
    CHECK (sha256 <> '$fault_sha') NOT VALID" >/dev/null
  fault_status="$(e2e_http_status "$scenario_dir/interrupted.json" --request POST \
    "$E2E_GATEWAY_URL/api/projects/$E2E_PROJECT_ID/documentation/bundles" \
    --header "Authorization: Bearer $owner_token" --form "bundle=@$fault_archive;type=application/gzip")"
  psql_query "ALTER TABLE documentation_bundles DROP CONSTRAINT e2e_interrupt_acceptance" >/dev/null
  e2e_assert_equals 503 "$fault_status" "Expected failure after storing the archive"
  reservation="$(psql_query "SELECT bundle_id || '/' || job_id FROM documentation_upload_reservations
    WHERE project_id='$E2E_PROJECT_ID' AND sha256='$fault_sha'")"
  [[ -n "$reservation" ]] || e2e_fail "Lost reservation after rollback"
  raw_key="raw/projects/$E2E_PROJECT_ID/documentation/bundles/${reservation%/*}/bundle.tar.gz"
  bucket_keys | LC_ALL=C sort > "$scenario_dir/keys-after-rollback.txt"
  grep -Fxq "$raw_key" "$scenario_dir/keys-after-rollback.txt"
  recovered="$(publish_bundle "$fault_archive" recovered)"
  e2e_assert_equals "$reservation" "$(jq -er '.bundleId + "/" + .jobId' "$scenario_dir/recovered-accepted.json")" "Retry abandoned its reservation"
  wait_for_published_job "$recovered" recovered
  bucket_keys | LC_ALL=C sort > "$scenario_dir/keys-after-recovery.txt"
  comm -13 "$scenario_dir/keys-after-rollback.txt" "$scenario_dir/keys-after-recovery.txt" > "$scenario_dir/recovery-new-keys.txt"
  e2e_assert_equals 3 "$(awk 'END {print NR}' "$scenario_dir/recovery-new-keys.txt")" "Retry should add only three publication files"
  if grep -Fq 'bundle.tar.gz' "$scenario_dir/recovery-new-keys.txt"; then e2e_fail "Retry added a second archive"; fi
  e2e_assert_equals 0 "$(psql_query "SELECT count(*) FROM documentation_upload_reservations
    WHERE project_id='$E2E_PROJECT_ID' AND sha256='$fault_sha'")" "Committed reservation was left behind"
fi
curl -fsS "$E2E_GATEWAY_URL/ready" > "$scenario_dir/readiness-after.txt"
e2e_log "PASS: documentation-publication-lifecycle"
