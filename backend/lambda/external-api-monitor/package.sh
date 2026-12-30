#!/usr/bin/env bash
# 로컬에서 Lambda용 ZIP만 만든다. S3 업로드나 배포는 하지 않는다.
set -euo pipefail
cd "$(dirname "$0")"
out="$PWD/../../build/external-api-monitor.zip"
mkdir -p "$(dirname "$out")"
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT

# DNS 진단용 라이브러리와 검사 코드만 넣는다. 알림은 CloudWatch가 기존 SNS로 보낸다.
python3.14 -m pip install --disable-pip-version-check --no-compile --only-binary=:all: \
  --target "$work" -r requirements.txt
cp handler.py api_checker.py dns_checker.py metrics.py "$work/"
python3.14 -m zipfile -c "$out" "$work"/*
printf '생성한 배포 파일 %s\n' "$out"
