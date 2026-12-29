"""여러 지점의 정기 검사 결과를 모아 장애 시작과 복구를 한 번씩 판정한다."""

from dataclasses import dataclass, field

from api_checker import inspect_api

RECOVERY_CHECKS = 3


@dataclass
class IncidentState:
    """같은 API를 검사하는 모든 지점이 공유할 상태. 한 지점의 성공만으로 복구하지 않는다."""

    sites: list[str]
    is_open: bool = False
    latest_minute: int = -1
    # 맨 앞이 가장 최근 분이다. 예를 들어 [{"서울": True}, {"서울": True, "도쿄": False}]는
    # 이번 분에는 아직 도쿄 결과가 없고, 지난 분에는 도쿄가 실패했다는 뜻이다.
    recent: list[dict[str, bool]] = field(default_factory=list)

    def __post_init__(self):
        if not self.sites or len(set(self.sites)) != len(self.sites):
            raise ValueError("검사 지점은 중복 없이 한 곳 이상 지정하세요.")

    def check_site(self, site: str, minute: int, host: str, **dns_options) -> dict | None:
        """minute은 예약 시각의 유닉스 타임스탬프를 60으로 나눈 몫이다. 매분 1씩 늘어난다."""
        if not self.accepts(site, minute):
            return None

        # is_open은 장애가 진행 중이라는 뜻이다. 이때는 5초 뒤 재검사를 생략한다.
        # **dns_options는 원본 서버 IP, 권한 DNS 목록 등 전달받은 설정을 그대로 넘긴다.
        report = inspect_api(host, retry_on_failure=not self.is_open, **dns_options)
        report["event"] = self.record(site, minute, report)
        return report

    def accepts(self, site: str, minute: int) -> bool:
        if site not in self.sites:
            raise ValueError(f"등록되지 않은 검사 지점입니다. {site}")
        # age가 0이면 이번 분, 1이면 지난 분, 음수면 아직 기록하지 않은 새 분이다.
        age = self.latest_minute - minute
        if age < 0:
            return True
        return age < len(self.recent) and site not in self.recent[age]

    def record(self, site: str, minute: int, report: dict) -> str | None:
        """저장할 때도 중복을 확인한다. 상태가 바뀐 순간에만 알림 종류를 돌려준다."""
        if not self.accepts(site, minute):
            return None

        if minute > self.latest_minute:
            # 10:01 다음 결과가 10:03이면 10:02는 빈칸으로 둔다.
            # 누락을 장애로 세지는 않지만, 연속 성공으로 인정할 수도 없다.
            gap = min(minute - self.latest_minute, RECOVERY_CHECKS)
            for _ in range(gap):
                self.recent.insert(0, {})
            self.recent = self.recent[:RECOVERY_CHECKS]
            self.latest_minute = minute

        # 첫 요청만 정기 검사다. 재검사나 IP 직접 접속의 성공으로 덮어쓰지 않는다.
        age = self.latest_minute - minute
        self.recent[age][site] = report["success"]
        if not self.is_open:
            retry = report.get("retry")
            if not report["success"] and retry is not None and not retry["success"]:
                self.is_open = True
                return "OPENED"
        elif self.all_sites_recovered():
            self.is_open = False
            return "RECOVERED"
        return None

    def all_sites_recovered(self) -> bool:
        # 10:03, 10:04, 10:05에 모든 지점이 성공하면 첫 성공 2분 뒤에 복구를 알린다.
        if len(self.recent) < RECOVERY_CHECKS:
            return False
        for results in self.recent:
            for site in self.sites:
                if not results.get(site):
                    return False
        return True
