package com.chalkak.backend.filter.domain;

import com.chalkak.backend.exception.BusinessException;
import com.chalkak.backend.exception.ErrorCode;
import java.util.List;
import java.util.Set;
import java.util.UUID;

public record FilterPhotos(List<UUID> uploadIds) {

    public static final int MIN_COUNT = 1;
    public static final int MAX_COUNT = 5;

    public FilterPhotos {
        uploadIds = List.copyOf(uploadIds);
        if (uploadIds.size() < MIN_COUNT || uploadIds.size() > MAX_COUNT) {
            throw new BusinessException(ErrorCode.BUSINESS_ERROR, "소개 사진은 1~5장까지 연결할 수 있습니다.");
        }
        if (Set.copyOf(uploadIds).size() != uploadIds.size()) {
            throw new BusinessException(ErrorCode.BUSINESS_ERROR, "같은 소개 사진을 중복해서 연결할 수 없습니다.");
        }
    }
}
