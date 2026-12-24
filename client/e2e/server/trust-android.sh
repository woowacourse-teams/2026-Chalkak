#!/usr/bin/env bash
# 이번 실행에서 만든 서버 인증서를 디버그 앱이 믿게 한다. CI 전용이며 만든 파일은 커밋하지 않는다.
# 사용: trust-android.sh <server.crt> <client/android 경로>
set -euo pipefail

res="$2/app/src/debug/res"
mkdir -p "$res/raw" "$res/xml"
cp "$1" "$res/raw/e2e_server.crt"
cat > "$res/xml/network_security_config.xml" <<'XML'
<?xml version="1.0" encoding="utf-8"?>
<network-security-config>
    <base-config cleartextTrafficPermitted="false" />
    <domain-config cleartextTrafficPermitted="false">
        <domain includeSubdomains="false">10.0.2.2</domain>
        <trust-anchors>
            <certificates src="@raw/e2e_server" />
        </trust-anchors>
    </domain-config>
</network-security-config>
XML
