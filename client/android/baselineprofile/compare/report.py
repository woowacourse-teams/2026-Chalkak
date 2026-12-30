"""compare.sh가 모은 결과를 구성별로 비교한다."""
import json
import random
import statistics as st
import sys
from collections import defaultdict
from pathlib import Path

NAMES = {
    "none": "A 프로필 없음",
    "library": "B 지금 출시 앱(라이브러리 프로필만)",
    "full": "C 우리 프로필 추가",
}
BASE = "library"
WAITS = ("splash:versionCheck", "splash:homeData")
MIN_GAIN = 5.0
ROUNDS = 3
MIN_RUNS = 30


def runs(metrics, prefix):
    keys = [k for k in metrics if k.startswith(prefix) and not k.endswith("Count")]
    if len(keys) != 1:
        raise SystemExit(f"{prefix} 값을 찾지 못했어요: {sorted(metrics)}")
    return metrics[keys[0]]["runs"]


def percentile(values, p):
    values = sorted(values)
    position = (len(values) - 1) * p / 100
    low = int(position)
    high = min(low + 1, len(values) - 1)
    return values[low] + (values[high] - values[low]) * (position - low)


def interval(base, other):
    """묶음 안에서 다시 뽑아 구한, 중앙값 차이(%)의 95% 구간."""
    rng = random.Random(0)
    gains = []
    for _ in range(4000):
        a = [x for block in base.values() for x in rng.choices(block, k=len(block))]
        b = [x for block in other.values() for x in rng.choices(block, k=len(block))]
        gains.append((1 - st.median(b) / st.median(a)) * 100)
    return percentile(gains, 2.5), percentile(gains, 97.5)


def flat(blocks):
    return [x for block in blocks.values() for x in block]


def verdict(values, rounds, gain, low):
    if len(rounds) < ROUNDS or len(values) < MIN_RUNS:
        return "횟수 부족"
    return "채택 기준 통과" if gain >= MIN_GAIN and low > 0 and all(r > 0 for r in rounds) else "근거 부족"


def compare(title, data, judged):
    print(f"\n## {title}\n")
    print("| 구성 | 횟수 | 중앙값 | P90 | B보다 빠른 정도 (95% 구간) | 차례별 | 판정 |")
    print("|---|---|---|---|---|---|---|")
    base = data[BASE]
    for key in NAMES:
        if key not in data:
            continue
        values = flat(data[key])
        row = f"| {NAMES[key]} | {len(values)} | {st.median(values):.0f}ms | {percentile(values, 90):.0f}ms |"
        if key == BASE:
            print(row + " - | - | 기준 |")
            continue
        gain = (1 - st.median(values) / st.median(flat(base))) * 100
        low, high = interval(base, data[key])
        rounds = [(1 - st.median(data[key][r]) / st.median(base[r])) * 100 for r in sorted(data[key]) if r in base]
        result = verdict(values, rounds, gain, low) if judged and key != "none" else "참고"
        shown = ", ".join(f"{r:+.0f}%" for r in rounds)
        print(row + f" {gain:+.1f}% ({low:+.1f} ~ {high:+.1f}) | {shown} | {result} |")


def main():
    root = Path(sys.argv[1])
    total, app, sections = (defaultdict(dict) for _ in range(3))
    frames = defaultdict(lambda: defaultdict(list))
    for path in sorted(root.glob("*/data.json")):
        order, kind, variant = path.parent.name.split("-")
        benchmark = json.loads(path.read_text())["benchmarks"][0]
        if kind == "scroll":
            for name, metric in benchmark["sampledMetrics"].items():
                frames[variant][name] += [x for run in metric["runs"] for x in run]
            continue
        metrics = benchmark["metrics"]
        ttid = runs(metrics, "timeToInitialDisplay")
        idle = runs(metrics, "splashIdle")
        total[variant][order] = ttid
        app[variant][order] = [t - w for t, w in zip(ttid, idle)]
        for name in ("splashIdle", *WAITS, "app:inject", "app:kakao", "app:remoteConfig", "app:push", "app:crashReport"):
            sections[variant].setdefault(name, []).extend(runs(metrics, name))
    if BASE not in total:
        raise SystemExit(f"결과가 없어요: {root}")

    compare("앱이 쓴 시간 (전체 - 서버를 기다리며 쉰 시간)", app, judged=True)
    compare("첫 화면까지 전체 시간", total, judged=False)
    print("\n## 구간별 중앙값 (ms)\n")
    shown = [key for key in NAMES if key in sections]
    print("| 구간 | " + " | ".join(NAMES[key] for key in shown) + " |")
    print("|---|" + "---|" * len(shown))
    for name in sections[BASE]:
        print(f"| {name} | " + " | ".join(f"{st.median(sections[key][name]):.1f}" for key in shown) + " |")
    if frames:
        print("\n## 전시 스크롤\n")
        print("| 구성 | 값 | 프레임 수 | P50 | P90 | P95 | P99 | 늦은 프레임 |")
        print("|---|---|---|---|---|---|---|---|")
        for key in NAMES:
            for name, values in sorted(frames.get(key, {}).items()):
                cells = " | ".join(f"{percentile(values, p):.1f}" for p in (50, 90, 95, 99))
                late = f"{sum(v > 0 for v in values) / len(values) * 100:.1f}%" if name == "frameOverrunMs" else "-"
                print(f"| {NAMES[key]} | {name} | {len(values)} | {cells} | {late} |")


if __name__ == "__main__":
    main()
