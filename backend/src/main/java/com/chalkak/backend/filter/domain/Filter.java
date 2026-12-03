package com.chalkak.backend.filter.domain;

import com.chalkak.backend.exception.BusinessException;
import com.chalkak.backend.exception.ErrorCode;
import com.chalkak.backend.exception.ForbiddenException;
import com.chalkak.backend.user.domain.User;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.Generated;

@Entity
@Table(name = "filters")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Filter {

    private static final int MAX_NAME_LENGTH = 30;
    private static final int MAX_DESCRIPTION_LENGTH = 500;
    private static final String DRAFT_UPDATE_ERROR = "초안 상태의 필터만 수정할 수 있습니다.";

    @Id
    @Generated
    @ColumnDefault("uuidv7()")
    @Column(nullable = false, updatable = false)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "artist_id", nullable = false, updatable = false)
    private User artist;

    @Column(length = MAX_NAME_LENGTH)
    private String name;

    @Column(length = MAX_DESCRIPTION_LENGTH)
    private String description;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private FilterStatus status;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "deleted_at")
    private Instant deletedAt;

    public static Filter createDraft(User artist, Instant now) {
        Filter filter = new Filter();
        filter.artist = artist;
        filter.status = FilterStatus.DRAFT;
        filter.createdAt = now;
        filter.updatedAt = now;
        return filter;
    }

    public void validateDraftUpdate(
            UUID userId,
            String name,
            String description,
            List<UUID> uploadIds
    ) {
        validateOwnedDraft(userId, DRAFT_UPDATE_ERROR);
        if (name != null) {
            normalizeName(name);
        }
        if (description != null) {
            normalizeDescription(description);
        }
        new FilterPhotos(uploadIds);
    }

    public void updateDraft(
            UUID userId,
            String name,
            String description,
            Instant now
    ) {
        validateOwnedDraft(userId, DRAFT_UPDATE_ERROR);
        if (name != null) {
            this.name = normalizeName(name);
        }
        if (description != null) {
            this.description = normalizeDescription(description);
        }
        updatedAt = now;
    }

    public FilterPhotos replacePhotos(
            UUID userId,
            List<UUID> uploadIds,
            Instant now
    ) {
        validateOwnedDraft(userId, DRAFT_UPDATE_ERROR);
        FilterPhotos photos = new FilterPhotos(uploadIds);
        updatedAt = now;
        return photos;
    }

    public void deleteDraft(UUID userId, Instant now) {
        validateOwnedDraft(userId, "초안 상태의 필터만 삭제할 수 있습니다.");
        if (deletedAt == null) {
            deletedAt = now;
            updatedAt = now;
        }
    }

    public boolean isOwnedBy(UUID userId) {
        return artist.getId().equals(userId);
    }

    public void validateOwner(UUID userId) {
        if (!isOwnedBy(userId)) {
            throw new ForbiddenException(ErrorCode.FORBIDDEN, "본인의 필터가 아닙니다.");
        }
    }

    private void validateOwnedDraft(UUID userId, String notDraftMessage) {
        validateOwner(userId);
        if (status != FilterStatus.DRAFT) {
            throw new BusinessException(ErrorCode.BUSINESS_ERROR, notDraftMessage);
        }
    }

    private static String normalizeName(String name) {
        return normalizeText(
                name,
                MAX_NAME_LENGTH,
                "필터 이름"
        );
    }

    private static String normalizeDescription(String description) {
        return normalizeText(
                description,
                MAX_DESCRIPTION_LENGTH,
                "필터 설명"
        );
    }

    private static String normalizeText(
            String value,
            int maxLength,
            String fieldName
    ) {
        String normalized = value.strip();
        if (normalized.indexOf('\0') >= 0) {
            throw new BusinessException(ErrorCode.BUSINESS_ERROR,
                    fieldName + "에 사용할 수 없는 문자가 포함되어 있습니다.");
        }
        if (normalized.codePointCount(0, normalized.length()) > maxLength) {
            throw new BusinessException(ErrorCode.BUSINESS_ERROR,
                    fieldName + "은 최대 " + maxLength + "자까지 입력할 수 있습니다.");
        }
        return normalized.isEmpty() ? null : normalized;
    }
}
