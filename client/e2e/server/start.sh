#!/usr/bin/env bash
# E2E용 백엔드를 이 컴퓨터에서 띄우고 오늘 주제를 하나 만든다. CI 전용이다.
# 사용: start.sh <백엔드 jar> <작업 폴더>
# PostgreSQL은 localhost:5432(chalkak/chalkak/local-password)에 떠 있어야 한다.
# 비밀값은 실행할 때마다 새로 만들고, 외부 서비스(S3·SQS·FCM·OpenAI)는 쓰지 않는다.
set -euo pipefail

jar="$1"
work="$2"
port=8443
mkdir -p "$work"

# 앱은 HTTPS만 허용하므로 임시 인증서를 쓴다. 10.0.2.2는 Android 에뮬레이터에서 본 호스트 주소다.
openssl req -x509 -newkey ec -pkeyopt ec_paramgen_curve:prime256v1 -nodes -days 2 \
  -subj "/CN=chalkak-e2e" \
  -addext "subjectAltName=IP:10.0.2.2,IP:127.0.0.1,DNS:localhost" \
  -keyout "$work/server.key" -out "$work/server.crt" 2>/dev/null
apple_key="$(openssl genpkey -algorithm EC -pkeyopt ec_paramgen_curve:prime256v1 | base64 | tr -d '\n')"

export SPRING_PROFILES_ACTIVE=local
export SPRING_JPA_SHOW_SQL=false LOGGING_LEVEL_ORG_HIBERNATE_SQL=info
export SERVER_PORT="$port"
export SERVER_SSL_CERTIFICATE="file:$work/server.crt" SERVER_SSL_CERTIFICATEPRIVATEKEY="file:$work/server.key"
export CHALKAK_AIREVIEW_WORKER_ENABLED=false OPENAI_API_KEY=unused
export ACCESS_TOKEN_EXPIRATION=30m REFRESH_TOKEN_INACTIVITY_EXPIRATION=30d REFRESH_TOKEN_ABSOLUTE_EXPIRATION=90d
ACCESS_TOKEN_SECRET="$(openssl rand -hex 32)"
SOCIAL_SIGNUP_TOKEN_SECRET="$(openssl rand -hex 32)"
SOCIAL_IDENTITY_HMAC_SECRET="$(openssl rand -hex 32)"
APPLE_REFRESH_TOKEN_ENCRYPTION_KEY="$(openssl rand -hex 32)"
IMAGE_PROCESSOR_CALLBACK_SECRET="$(openssl rand -hex 32)"
export ACCESS_TOKEN_SECRET SOCIAL_SIGNUP_TOKEN_SECRET SOCIAL_IDENTITY_HMAC_SECRET
export APPLE_REFRESH_TOKEN_ENCRYPTION_KEY IMAGE_PROCESSOR_CALLBACK_SECRET
export APPLE_PRIVATE_KEY_BASE64="$apple_key" APPLE_TEAM_ID=e2e APPLE_KEY_ID=e2e APPLE_OIDC_CLIENT_ID=e2e
export GOOGLE_OIDC_CLIENT_ID=e2e KAKAO_OIDC_APP_KEY=e2e
export S3_BUCKET=chalkak-e2e-unused S3_PREFIX=chalkak CLOUDFRONT_BASE_URL=https://cdn.example.com CLOUDFRONT_ORIGIN_PATH=/chalkak
export CALLBACK_MAX_BODY_BYTES=65536 POST_IMAGE_PROCESSING_TIMEOUT=7m SIGNATURE_PROCESSING_TIMEOUT=7m

nohup "${E2E_JAVA:-java}" -Xmx768m -jar "$jar" > "$work/server.log" 2>&1 &
pid=$!

call() { curl -sS --cacert "$work/server.crt" -m 10 "$@"; }

for _ in $(seq 1 60); do
  if ! kill -0 "$pid" 2>/dev/null; then break; fi
  if call -f -o /dev/null "https://localhost:$port/actuator/health" 2>/dev/null; then ready=1; break; fi
  sleep 2
done
if [[ -z "${ready:-}" ]]; then
  echo "::error::E2E 백엔드가 뜨지 않았습니다."
  tail -n 80 "$work/server.log"
  exit 1
fi

# 개발 관리자 우회(local 프로필 전용)로 실제 관리자 API를 부른다.
# 주제는 참여 시작 전에만 등록할 수 있어 몇 초 뒤에 시작하게 만들고, 열릴 때까지 기다린다.
opens_in=10
starts_epoch="$(($(date +%s) + opens_in))"
today="$(TZ=Asia/Seoul date -d "@$starts_epoch" +%F)"
starts_at="$(date -u -d "@$starts_epoch" +%FT%TZ)"
ends_at="$(date -u -d "@$((starts_epoch + 86400))" +%FT%TZ)"
status="$(call -o "$work/topic.json" -w '%{http_code}' -X POST "https://localhost:$port/api/v1/admin/topics" \
  -H 'Content-Type: application/json' \
  -d "{\"title\":\"E2E 테스트 주제\",\"topicDate\":\"$today\",\"startsAt\":\"$starts_at\",\"endsAt\":\"$ends_at\"}")"
if [[ "$status" != "201" ]]; then
  echo "::error::오늘 주제를 만들지 못했습니다. HTTP $status"
  cat "$work/topic.json"
  exit 1
fi
sleep "$((opens_in + 1))"
echo "E2E 백엔드 준비 완료: https://localhost:$port ($today 주제 등록)"
