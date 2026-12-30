#!/usr/bin/env bash
# Prepare one fresh MySQL service for the backend tests and the restore smoke test.
set -euo pipefail

: "${MYSQL_CONTAINER:?Missing MySQL service container}"
: "${MYSQL_PORT:?Missing published MySQL port}"
: "${GITHUB_ENV:?Missing test environment file}"

{
  echo 'CREATE TABLE restore_smoke (status VARCHAR(32) NOT NULL);'
  cat backend/core/src/test/resources/mysql/in-app-sql.sql
} | docker exec -i "$MYSQL_CONTAINER" sh -c \
  'MYSQL_PWD="$MYSQL_PASSWORD" exec mysql --default-character-set=utf8mb4 -u "$MYSQL_USER" dati_metric_test'

reader_password=$(openssl rand -hex 32)
if [[ ${GITHUB_ACTIONS:-} == true ]]; then
  echo "::add-mask::$reader_password"
fi
# Only the service bootstrap can create accounts. Maven gets the restricted reader for in-app queries.
docker exec -i "$MYSQL_CONTAINER" sh -c \
  'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysql --default-character-set=utf8mb4 -u root dati_metric_test' <<SQL
SET PERSIST log_bin_trust_function_creators = 1;
CREATE USER 'dati_in_app_reader'@'%' IDENTIFIED BY '$reader_password';
GRANT SELECT ON dati_metric_test.product TO 'dati_in_app_reader'@'%';
GRANT SELECT ON dati_metric_test.organization TO 'dati_in_app_reader'@'%';
GRANT SELECT ON dati_metric_test.customer TO 'dati_in_app_reader'@'%';
GRANT SELECT ON dati_metric_test.orders TO 'dati_in_app_reader'@'%';
GRANT SELECT ON dati_metric_test.order_line TO 'dati_in_app_reader'@'%';
GRANT SELECT ON dati_metric_test.产品 TO 'dati_in_app_reader'@'%';
SQL

{
  echo "DATI_TEST_MYSQL_URL=jdbc:mysql://127.0.0.1:$MYSQL_PORT/dati_metric_test?sslMode=DISABLED&allowPublicKeyRetrieval=true"
  echo "DATI_TEST_MYSQL_READER_PASSWORD=$reader_password"
} >> "$GITHUB_ENV"
