#!/usr/bin/env bash
set -euo pipefail

if [[ $# -ne 1 || ! -f $1 ]]; then
  echo 'Usage: bash scripts/smoke-prod-restore.sh <Spring Boot jar>' >&2
  exit 2
fi

app_jar=$1
mysql_url=${DATI_TEST_MYSQL_URL:?Set the JDBC URL for an isolated MySQL test database}
mysql_username=${DATI_TEST_MYSQL_USERNAME:?Set the MySQL test username}
mysql_password=${DATI_TEST_MYSQL_PASSWORD:?Set the MySQL test password}
work_dir=$(mktemp -d)
pid=
port=${DATI_SMOKE_PORT:-18085}
base_url="http://127.0.0.1:$port"
export SPRING_PROFILES_ACTIVE=prod SERVER_ADDRESS=127.0.0.1 SERVER_PORT="$port"
export SPRING_JPA_DATABASE_PLATFORM=
export SPRING_ELASTICSEARCH_URIS=${DATI_SMOKE_ES_URL:?Set the URL of a dedicated empty Elasticsearch instance}
export XIAOAI_SEARCH_ENGINE=elasticsearch
export SPRING_ELASTICSEARCH_PASSWORD=
export ADMIN_USERS=admin JWT_SECRET=temporary-signing-secret-for-restore-smoke-test
export DATI_ENCRYPTION_KEY=temporary-encryption-key-for-restore-smoke-test
index_url="$SPRING_ELASTICSEARCH_URIS/semantic_search"

stop_app() {
  if [[ -n $pid ]]; then
    kill "$pid" 2>/dev/null || true
    wait "$pid" 2>/dev/null || true
    pid=
  fi
}

cleanup() {
  local result=$?
  stop_app
  if (( result != 0 )); then
    cat "$work_dir"/*.log >&2 || true
  fi
  rm -rf -- "$work_dir"
}
trap cleanup EXIT
trap 'echo "Smoke test failed at line $LINENO" >&2' ERR

start_app() {
  local database=$1 bootstrap_password=$2
  local url=${3:-"jdbc:h2:file:$work_dir/$database;QUERY_TIMEOUT=30;MODE=MySQL;WRITE_DELAY=0"}
  SPRING_DATASOURCE_URL="$url" SPRING_DATASOURCE_USERNAME="${4:-sa}" SPRING_DATASOURCE_PASSWORD="${5:-}" \
    XIAOAI_SEARCH_ENGINE="${6:-elasticsearch}" \
    ADMIN_PASSWORD="$bootstrap_password" \
    java -jar "$app_jar" >>"$work_dir/$database.log" 2>&1 &
  pid=$!
  for ((attempt = 0; attempt < 90; attempt++)); do
    kill -0 "$pid" 2>/dev/null || return 1
    if curl -fs --max-time 2 "$base_url/actuator/health" | jq -e '.status == "UP"' >/dev/null; then
      return 0
    fi
    sleep 1
  done
  return 1
}

admin_token() {
  curl -fsS --max-time 10 -H 'Content-Type: application/json' \
    --data '{"type":"local","name":"admin","password":"SmokeOriginal123!"}' \
    "$base_url/v1/auth/login" | jq -er '.token | select(length > 0)'
}

api() {
  local path=$1
  shift
  curl -fsS --max-time 20 -H "Authorization: Bearer $token" -H 'Content-Type: application/json' \
    "$@" "$base_url$path"
}

assert_document() {
  local id=$1 keyword=$2
  jq -nc --arg keyword "$keyword" '{query:{term:{"keywords.keyword":$keyword}}}' |
    curl -fsS --max-time 10 -H 'Content-Type: application/json' --data-binary @- "$index_url/_search" |
    jq -e --arg id "$id" 'any(.hits.hits[]; ._id == $id)' >/dev/null
}

if [[ $(curl -sS --max-time 10 -o /dev/null -w '%{http_code}' "$index_url") != 404 ]]; then
  echo 'The isolated Elasticsearch instance must start without the semantic_search index.' >&2
  exit 1
fi

if [[ -n ${DATI_SMOKE_POSTGRES_URL:-} ]]; then
  start_app postgres 'SmokeOriginal123!' "$DATI_SMOKE_POSTGRES_URL" \
    "${DATI_SMOKE_POSTGRES_USERNAME:?Set the PostgreSQL smoke username}" \
    "${DATI_SMOKE_POSTGRES_PASSWORD:?Set the PostgreSQL smoke password}" embedded
  token=$(admin_token)
  api /v1/data-sources | jq -e '.total == 0' >/dev/null
  if [[ -n ${POSTGRES_CONTAINER:-} ]]; then
    # Fresh PostgreSQL installs include V10 (PostgreSQL only) and V15 (Java migration).
    expected=$(seq 1 19)
    actual=$(docker exec "$POSTGRES_CONTAINER" psql -X -v ON_ERROR_STOP=1 -U "$DATI_SMOKE_POSTGRES_USERNAME" -d dati -Atc \
      'SELECT version FROM flyway_schema_history WHERE success AND version IS NOT NULL ORDER BY installed_rank')
    diff -u <(printf '%s\n' "$expected") <(printf '%s\n' "$actual")
  fi
  stop_app
  echo 'PostgreSQL production startup and authenticated API passed.'
fi

start_app original 'SmokeOriginal123!'
token=$(admin_token)
source_id=$(jq -nc --arg url "$mysql_url" --arg user "$mysql_username" --arg pass "$mysql_password" \
  '{name:"Restore smoke source",type:"MYSQL",jdbc_url:$url,username:$user,password:$pass}' | \
  api /v1/data-sources --data-binary @- | jq -er '.id | select(length > 0)')
source_path="/v1/data-sources/$source_id"
schema=$(api "$source_path" | jq -er '.default_schema | select(length > 0)')
table_id=$(jq -nc --arg schema "$schema" '[{name:"restore_smoke",schema:$schema}]' |
  api "$source_path/tables/batch" --data-binary @- | jq -er '.table_ids[0] | select(length > 0)')
columns_path="$source_path/tables/$table_id/columns"
column_id=$(api "$columns_path" | jq -er '.data[] | select(.name == "status") | .id')
api "$columns_path/$column_id" -X PUT --data '{"extract_value_enabled":true,"aliases":["Restore status"]}' >/dev/null
values_path="$columns_path/$column_id/values"
api "$values_path" -X PUT --data '{"values":[{"value":"PASS","synonyms":["Accepted unit"]}],"deleted_ids":[]}' >/dev/null
value_id=$(api "$values_path" | jq -er '.data[] | select(.value == "PASS") | .id')
subject_id=$(jq -nc --arg id "$source_id" '{name:"Restore smoke subject",datasource_id:$id}' | \
  api /v1/subjects --data-binary @- | jq -er '.id | select(length > 0)')
term_id=$(api "/v1/subjects/$subject_id/terms" --data '{"name":"Restore smoke term","aliases":["Restore term alias"]}' |
  jq -er '.id | select(length > 0)')
stop_app
cp "$work_dir/original.mv.db" "$work_dir/backup.mv.db"
cp "$work_dir/backup.mv.db" "$work_dir/restored.mv.db"

start_app restored 'SmokeDifferent123!'
token=$(admin_token)
api "$source_path" | jq -e '.name == "Restore smoke source"' >/dev/null
curl -fsS --max-time 10 "$index_url/_doc/subject:$subject_id" | jq -e '.found' >/dev/null
curl -fsS --max-time 10 -X DELETE "$index_url" | jq -e '.acknowledged' >/dev/null

rebuild_index() {
  api /v1/semantic-index/rebuild -X POST |
    jq -e '. == {subjects: 1, tables: 1, fields: 1, terms: 1, field_values: 1}' >/dev/null
}

rebuild_index
curl -fsS --max-time 10 -X PUT -H 'Content-Type: application/json' \
  --data '{"keywords":["Stale value"]}' "$index_url/_doc/stale" >/dev/null
rebuild_index
curl -fsS --max-time 10 -X POST "$index_url/_refresh" >/dev/null
curl -fsS --max-time 10 "$index_url/_count" | jq -e '.count == 5' >/dev/null
assert_document "subject:$subject_id" 'Restore smoke subject'
assert_document "table:$table_id" 'restore_smoke'
assert_document "field:$column_id" 'Restore status'
assert_document "term:$term_id" 'Restore term alias'
assert_document "$value_id" 'Accepted unit'
echo 'Production startup, H2 restore, and semantic search recovery passed.'
