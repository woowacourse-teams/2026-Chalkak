package com.chalkak.backend.admin.api.v1.dto.response;

import com.chalkak.backend.admin.service.user.AdminUserPostCounts;
import io.swagger.v3.oas.annotations.media.Schema;

@Schema(name = "AdminUserPostCounts")
public record AdminUserPostCountsResponse(
        @Schema(description = "삭제되지 않은 검수 대기 게시물 수")
        long pending,
        long approved,
        long rejected
) {

    public static AdminUserPostCountsResponse from(AdminUserPostCounts postCounts) {
        return new AdminUserPostCountsResponse(
                postCounts.pending(),
                postCounts.approved(),
                postCounts.rejected()
        );
    }
}
