#!/bin/sh
# Prints "<table> <rows>" for every table, to compare the old and the new database after a move. No row contents.
# Runs inside a MariaDB container and reads the password from its environment:
#   new server: docker compose exec -T db sh < oracle/counts.sh
#   Railway:    paste it into a shell on the mariadb service
set -eu
export MYSQL_PWD="$MARIADB_PASSWORD"
q() { mariadb --user="$MARIADB_USER" --batch --skip-column-names "$MARIADB_DATABASE" -e "$1" </dev/null; }
for t in $(q "SELECT table_name FROM information_schema.tables WHERE table_schema = DATABASE() AND table_type = 'BASE TABLE' ORDER BY table_name"); do
  echo "$t $(q "SELECT COUNT(*) FROM \`$t\`")"
done
