#!/usr/bin/env bash
# Starts a local PostgreSQL instance using settings from backend/.env (idempotent).
set -euo pipefail
ENV_FILE="${ENV_FILE:-/app/backend/.env}"
set -a; source "$ENV_FILE"; set +a

# Binaries are bundled under /root/tools (persists across pod restarts). apt is only a last-resort fallback.
if [ ! -x "$PG_HOME/bin/initdb" ]; then
  echo "Bundled PostgreSQL missing at $PG_HOME - falling back to apt" >&2
  DEBIAN_FRONTEND=noninteractive apt-get install -y -q postgresql >/dev/null 2>&1 || true
  /etc/init.d/postgresql stop >/dev/null 2>&1 || true
  PG_HOME=/usr/lib/postgresql/15
fi
export LD_LIBRARY_PATH="${PG_LIB:-}${LD_LIBRARY_PATH:+:$LD_LIBRARY_PATH}"

PG_USER_OS=pgrun
DB_NAME_PG="${DB_URL##*/}"

id "$PG_USER_OS" >/dev/null 2>&1 || useradd -r -M -s /bin/bash "$PG_USER_OS"
mkdir -p "$(dirname "$PG_DATA_DIR")"
chmod 711 /root "$(dirname "$PG_DATA_DIR")"
chmod 711 /root/tools 2>/dev/null || true
chmod -R a+rX "$PG_HOME" ${PG_ROOT:+"$PG_ROOT"}

run_pg() { su "$PG_USER_OS" -c "LD_LIBRARY_PATH=$LD_LIBRARY_PATH $*"; }

if [ ! -f "$PG_DATA_DIR/PG_VERSION" ]; then
  mkdir -p "$PG_DATA_DIR" && chown "$PG_USER_OS" "$PG_DATA_DIR" && chmod 700 "$PG_DATA_DIR"
  run_pg "$PG_HOME/bin/initdb -D $PG_DATA_DIR -U postgres --auth=trust -E UTF8 >/dev/null"
fi
chown -R "$PG_USER_OS" "$PG_DATA_DIR"

if run_pg "$PG_HOME/bin/pg_ctl -D $PG_DATA_DIR status" >/dev/null 2>&1; then
  echo "PostgreSQL already running on port $PG_PORT"
  exit 0
fi
rm -f "$PG_DATA_DIR/postmaster.pid"

# Bundled binaries have no psql: provision role/database in single-user mode (errors for existing objects are ignored).
SQL="DO \$\$ BEGIN IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname='$DB_USERNAME') THEN CREATE ROLE $DB_USERNAME LOGIN; END IF; END \$\$;
ALTER ROLE $DB_USERNAME WITH LOGIN PASSWORD '$DB_PASSWORD';
CREATE DATABASE $DB_NAME_PG OWNER $DB_USERNAME;"
echo "$SQL" | su "$PG_USER_OS" -c "LD_LIBRARY_PATH=$LD_LIBRARY_PATH $PG_HOME/bin/postgres --single -D $PG_DATA_DIR postgres" >/dev/null 2>&1 || true

# Local connections need a password; trust only for the OS-level socket used by the superuser.
cat > "$PG_DATA_DIR/pg_hba.conf" <<EOF
local   all   postgres                 trust
host    all   all       127.0.0.1/32   scram-sha-256
host    all   all       ::1/128        scram-sha-256
EOF
chown "$PG_USER_OS" "$PG_DATA_DIR/pg_hba.conf"

run_pg "$PG_HOME/bin/pg_ctl -D $PG_DATA_DIR -l $PG_DATA_DIR/server.log -o '-p $PG_PORT -k /tmp -c listen_addresses=localhost' -w start" >/dev/null
echo "PostgreSQL ready on port $PG_PORT (database $DB_NAME_PG)"
