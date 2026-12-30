#!/bin/bash
# 프로필 구성 세 가지를 같은 폰에서 번갈아 잰다. 쓰는 법: docs/architecture/baseline-profile.md
#   compare.sh build          비교할 앱을 만든다(폰 필요 없음)
#   compare.sh run [이름]     잰다. 중간에 끊기면 같은 이름으로 다시 실행해 이어서 잰다
#   compare.sh report [이름]  결과를 표로 보여 준다
set -euo pipefail
cd "$(dirname "$0")/../.."
OUT=$PWD/baselineprofile/build/compare
PROFILES=app/src/main/generated/baselineProfiles
APP=com.stonefive.chalkak
TEST=$APP.baselineprofile
DEVICE_OUT=/sdcard/Android/media/$TEST/additional_test_output
ADB=${ADB:-$HOME/Library/Android/sdk/platform-tools/adb}
STARTUP_ITERATIONS=${STARTUP_ITERATIONS:-10}
SCROLL_ITERATIONS=${SCROLL_ITERATIONS:-6}
MAX_TEMPERATURE=${MAX_TEMPERATURE:-360}

build() {
  mkdir -p "$OUT/apk"
  rm -rf "$OUT/profiles" && cp -R "$PROFILES" "$OUT/profiles"
  trap 'cp "$OUT"/profiles/*.txt "$PROFILES"/' EXIT
  # library: 라이브러리에 든 프로필만(이 작업 전의 출시 앱) / full: 우리가 만든 프로필 추가
  for variant in ${VARIANTS:-library full}; do
    rm -f "$PROFILES"/*.txt
    case $variant in
      full) cp "$OUT/profiles/baseline-prof.txt" "$PROFILES/" ;;
      library) ;;
    esac
    ./gradlew -q :app:assembleBenchmarkRelease
    cp app/build/outputs/apk/benchmarkRelease/app-benchmarkRelease.apk "$OUT/apk/$variant.apk"
    echo "$variant: baseline.prof $(unzip -l "$OUT/apk/$variant.apk" | awk '/dexopt\/baseline.prof$/{print $1}') bytes"
  done
  ./gradlew -q :baselineprofile:assembleBenchmarkRelease
  cp baselineprofile/build/outputs/apk/benchmarkRelease/baselineprofile-benchmarkRelease.apk "$OUT/apk/test.apk"
}

battery() { "$ADB" shell dumpsys battery | tr -d '\r' | awk -v k="$1:" '$1==k{print $2; exit}'; }
locked() { "$ADB" shell dumpsys window | grep -q 'isKeyguardShowing=true'; }

cool_down() {
  for _ in $(seq 30); do
    [ "$(battery temperature)" -le "$MAX_TEMPERATURE" ] && return
    sleep 10
  done
  echo "  주의: 5분을 쉬어도 $(battery temperature)(0.1도)예요"
}

# 묶음 하나: <차례> <종류> <구성> <설치할 앱> <테스트> <횟수>
block() {
  local dir="$RUN/$1-$2-$3"
  # 앱을 다시 만들었으면 예전 결과를 이어 쓰지 않고 새로 잰다.
  local apks; apks=$(cat "$OUT/apk/$4.apk" "$OUT/apk/test.apk" | shasum -a 256 | cut -d' ' -f1)
  if [ -f "$dir/data.json" ]; then
    [ "$(cat "$dir/apks.sha256" 2>/dev/null)" = "$apks" ] && { echo "$1 $2 $3: 이미 쟀어요"; return; }
    echo "$1 $2 $3: 앱이 바뀌어 다시 재요"
  fi
  if locked; then echo "폰이 잠겼어요. 풀고 같은 명령을 다시 실행하면 이어서 재요."; exit 3; fi
  cool_down
  rm -rf "$dir" && mkdir -p "$dir"
  "$ADB" install -r "$OUT/apk/$4.apk" >"$dir/install.log" 2>&1 || { cat "$dir/install.log"; exit 4; }
  "$ADB" shell rm -rf "$DEVICE_OUT"
  echo "$(date +%T) $1 $2 $3 ($6번, $(battery temperature))"
  "$ADB" shell am instrument -w -e class "$TEST.BaselineProfileBenchmark#$5" -e chalkak.iterations "$6" \
    -e additionalTestOutputDir "$DEVICE_OUT" ${EXTRA_ARGS:-} \
    "$TEST/androidx.test.runner.AndroidJUnitRunner" </dev/null >"$dir/instrument.log" 2>&1 || true
  "$ADB" pull "$DEVICE_OUT/." "$dir/" >/dev/null 2>&1 || true
  if ! grep -q '^OK (' "$dir/instrument.log"; then echo "측정 실패: $dir/instrument.log"; exit 5; fi
  echo "$apks" >"$dir/apks.sha256"
  mv "$dir"/*benchmarkData.json "$dir/data.json"
}

run() {
  RUN=$OUT/results/${1:-home}; mkdir -p "$RUN"
  [ "$("$ADB" get-state 2>/dev/null)" = device ] || { echo "폰이 연결되지 않았어요"; exit 2; }
  [ "$(battery level)" -ge 30 ] || { echo "배터리가 30%보다 적어요"; exit 2; }
  local stay; stay=$("$ADB" shell settings get global stay_on_while_plugged_in | tr -d '\r')
  trap '"$ADB" shell settings put global stay_on_while_plugged_in '"$stay" EXIT
  "$ADB" shell svc power stayon true
  "$ADB" shell input keyevent KEYCODE_WAKEUP
  "$ADB" install -r "$OUT/apk/test.apk" >/dev/null
  # 시간이 지나며 생기는 변화(발열·서버 상태)가 한 구성에 몰리지 않게 차례마다 순서를 바꾼다.
  local round=0 order variant
  for order in "none library full" "full library none" "library full none"; do
    round=$((round + 1))
    [ "$round" -le "${ROUNDS:-3}" ] || break
    for variant in $order; do
      case $variant in
        none) block $round startup none full startupWithoutProfile "$STARTUP_ITERATIONS" ;;
        *) block $round startup "$variant" "$variant" startupWithProfile "$STARTUP_ITERATIONS" ;;
      esac
    done
    for variant in $order; do
      case $variant in
        library | full) block $round scroll "$variant" "$variant" displayScrollWithProfile "$SCROLL_ITERATIONS" ;;
      esac
    done
  done
  report "${1:-home}"
}

report() { python3 baselineprofile/compare/report.py "$OUT/results/${1:-home}"; }

case ${1:-} in
  build | run | report) "$@" ;;
  *) sed -n '2,5p' "$0"; exit 1 ;;
esac
