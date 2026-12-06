#!/usr/bin/env bash
# Preview-environment launcher: ensures PostgreSQL is up, builds the Spring Boot jar if needed, runs it.
set -euo pipefail
ENV_FILE="${ENV_FILE:-/app/backend/.env}"
BACKEND_DIR=/app/backend
set -a; source "$ENV_FILE"; set +a
export PATH="$JAVA_HOME/bin:$MAVEN_HOME/bin:$PATH"

/app/scripts/start-postgres.sh < /dev/null
mkdir -p "$MEDIA_STORAGE_DIR"

JAR="$BACKEND_DIR/target/video-copilot-backend.jar"
if [ ! -f "$JAR" ] || [ -n "$(find "$BACKEND_DIR/src" "$BACKEND_DIR/pom.xml" -newer "$JAR" -print -quit)" ]; then
  (cd "$BACKEND_DIR" && { mvn -q -B -o package -DskipTests || mvn -q -B package -DskipTests; }) < /dev/null
fi

JAVA_OPTS="-Xms256m -Xmx1g"
if [ "${USE_INHERITED_SOCKET:-false}" = "true" ]; then
  JAVA_OPTS="$JAVA_OPTS -Dapp.server.use-inherited-socket=true"
fi
exec java $JAVA_OPTS -jar "$JAR"
