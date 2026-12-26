#!/bin/bash
# Run only during initialization of a new MySQL volume.
(
  set -eu
  password=$(cat /run/secrets/db_app)
  [[ "$password" =~ ^[a-f0-9]{64}$ ]] || exit 1
  MYSQL_PWD="$(cat /run/secrets/db_root)" mysql --protocol=socket -uroot <<SQL
CREATE USER 'st_app'@'%' IDENTIFIED BY '$password';
GRANT SELECT, INSERT, UPDATE, DELETE ON sporttutor.* TO 'st_app'@'%';
SQL
)
