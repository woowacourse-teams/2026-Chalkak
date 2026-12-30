package com.chalkak.backend.appversion.api.v1.dto.response;

import com.chalkak.backend.appversion.domain.AppPlatform;
import com.chalkak.backend.appversion.service.AppVersionResult;
import io.swagger.v3.oas.annotations.media.Schema;

// 외부 검사기는 값이 null인 필드도 응답에 있어야 정상으로 판단한다.
// 필드명이나 null 포함 정책을 바꾸면 lambda/external-api-monitor/api_checker.py의 valid_app_version도 확인한다.
public record AppVersionResponse(
        AppPlatform platform,
        @Schema(
                description = "미설정이면 null이며 업데이트 제한을 적용하지 않습니다.",
                types = {
                        "string",
                        "null"
                })
        String minimumSupportedVersion,
        @Schema(
                description = "미설정이면 null입니다.",
                types = {
                        "string",
                        "null"
                })
        String storeUrl
) {

    public static AppVersionResponse from(AppVersionResult result) {
        return new AppVersionResponse(
                result.platform(),
                result.minimumSupportedVersion(),
                result.storeUrl()
        );
    }
}
