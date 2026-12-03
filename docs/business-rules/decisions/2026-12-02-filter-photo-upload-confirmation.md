# FILTER-002 소개 사진의 파일 업로드 확인

- 결정일: 2026-12-02
- 상태: 확정
- 변경 전: 미사용 업로드가 `ISSUED`이면 임시 저장소의 파일 전송 여부와 관계없이 소개 사진에 연결할 수 있었다.
- 변경 후: `ISSUED`인 새 사진은 전송된 파일이 있어야 연결한다. 파일이 없고 업로드가 여전히 `ISSUED`이면 `404`를 반환하고 초안 수정 전체를 되돌린다. 처리 완료된 `READY`는 임시 파일이 없어도 연결한다.
- 변경 이유: 업로드 URL만 발급받은 상태에서 초안의 기존 사진 목록이 교체되는 일을 막고, 게시물 사진과 같은 업로드 확인 조건을 적용한다.
- 영향 범위: `PATCH /api/v1/filters/{filterId}`의 새 소개 사진 연결
- 관련 규칙: [FILTER-002](../rules/filter.md#filter-002-소개-사진-연결), [POST-004](../rules/post.md#post-004-사진-업로드)
- 관련 이슈·PR: [PR #1030 리뷰](https://github.com/woowacourse-teams/2026-Chalkak/pull/1030#discussion_r4751055855)
