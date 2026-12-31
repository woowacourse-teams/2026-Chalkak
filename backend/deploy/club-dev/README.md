# 동아리 서버 개발 배포

`be/develop`에 반영된 커밋은 GitHub Actions에서 기존 백엔드 검증을 통과한 뒤 `ghcr.io/woowacourse-teams/2026-chalkak-club-dev:dev`로 게시된다. 첫 게시 후 GitHub Packages에서 이 개발 패키지의 공개 읽기를 설정한다. 이미지에는 애플리케이션 JAR만 들어가고 런타임 값은 서버에서 주입한다.

서버의 `~/chalkak-dev`에서 기존 `../compose.dev.yml`을 `postgres.compose.yml`로 사용하고, `docker compose -p chalkak-dev --env-file postgres.env -f postgres.compose.yml up -d --wait`로 PostgreSQL을 시작한다. `postgres.env`의 `DB_NAME`, `DB_USERNAME`, `DB_PASSWORD`는 DB와 백엔드에서 공유한다. `application.env`에는 `../examples/application.dev.env.example`의 나머지 개발 값을 두고 두 파일을 `0600`으로 관리한다.

서버에 `backend.compose.yml`과 `deploy.sh`를 복사한 뒤 사용자 crontab에 5분 간격으로 `deploy.sh`를 등록한다. 스크립트는 이미지를 가져와 헬스 체크와 배너 API를 확인한다. 실패하면 이전 이미지를 재기동한다. Flyway가 적용한 DB 변경은 이미지 롤백 이후에도 남는다. 합쳐진 커밋은 `docker inspect --format '{{index .Config.Labels "org.opencontainers.image.revision"}}' chalkak-club-dev-backend`로 확인한다.

| 구성 | 개발 값 |
| --- | --- |
| API | 개발 HTTPS 호스트 → Cloudflare Tunnel → `http://127.0.0.1:8080` |
| PostgreSQL | Docker 네트워크의 `postgres:5432`, 호스트에서 `127.0.0.1:5432` |
| S3 입력 | 미디어 버킷의 `chalkak/staging/dev/` |
| S3 결과 | 같은 버킷의 `chalkak/signatures/dev/`, `chalkak/posts/dev/` |
| 이미지 처리 | `chalkak-club-dev-image-processing` 큐 → `chalkak-club-dev-image-processor` Lambda |
| CDN | 환경에서 설정한 이미지 CDN |

이미지 처리 Lambda는 기존 처리 코드를 사용한다. 동아리 서버의 `application.env`에는 개발 경로만 허용하는 AWS 자격증명과 개발 콜백 키를 설정한다. 개발 도메인의 HTTPS 응답을 확인한 뒤 S3의 `chalkak/staging/dev/` 알림과 개발 큐의 이벤트 소스 매핑을 연결한다.
