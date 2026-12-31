#!/usr/bin/env bash
set -euo pipefail

cd -- "$(dirname -- "${BASH_SOURCE[0]}")"
image=ghcr.io/woowacourse-teams/2026-chalkak-club-dev:dev
container=chalkak-club-dev-backend

exec 9>.deploy.lock
flock -n 9 || exit 0

start_backend() {
  CHALKAK_BACKEND_IMAGE="$1" docker compose -p chalkak-club-dev \
    -f backend.compose.yml up -d --pull never backend
}

wait_for_backend() {
  for ((attempt = 1; attempt <= 40; attempt++)); do
    if curl -fsS --max-time 3 http://127.0.0.1:8080/actuator/health >/dev/null 2>&1 \
      && curl -fsS --max-time 3 http://127.0.0.1:8080/api/v1/banners >/dev/null 2>&1; then
      return 0
    fi
    sleep 3
  done
  return 1
}

current_id=$(docker inspect --format '{{.Image}}' "$container" 2>/dev/null || true)
docker pull "$image"
candidate_id=$(docker image inspect --format '{{.Id}}' "$image")
if [[ "$candidate_id" == "$current_id" ]] \
  && curl -fsS --max-time 3 http://127.0.0.1:8080/actuator/health >/dev/null; then
  exit 0
fi

if start_backend "$candidate_id" && wait_for_backend; then
  docker image inspect --format 'Deployed {{index .Config.Labels "org.opencontainers.image.revision"}}' "$candidate_id"
  exit 0
fi

echo "Development backend failed its smoke check." >&2
if [[ -n "$current_id" && "$current_id" != "$candidate_id" ]]; then
  if start_backend "$current_id" && wait_for_backend; then
    echo "Restored the previous development image." >&2
  else
    echo "The previous image also failed its smoke check. Inspect Flyway and backend logs." >&2
  fi
fi
exit 1
