package com.chalkak.backend.filter.infrastructure.persistence;

import com.chalkak.backend.filter.domain.Filter;
import com.chalkak.backend.post.domain.PostImageUpload;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface FilterJpaRepository extends JpaRepository<Filter, UUID> {

    @Query(value = """
            SELECT f.id FROM filters f
            WHERE f.artist_id = :artistId AND f.status = 'DRAFT' AND f.deleted_at IS NULL
                AND f.name IS NULL AND f.description IS NULL
                AND NOT EXISTS (SELECT 1 FROM filter_photos p WHERE p.filter_id = f.id)
            ORDER BY f.created_at DESC, f.id DESC
            LIMIT 1
            """, nativeQuery = true)
    Optional<UUID> findEmptyDraftId(@Param("artistId") UUID artistId);

    /**
     * 공개 범위 조건을 바꿀 때는 상세 조회용 {@link #findVisibleById(UUID, UUID)}도 함께 수정한다.
     */
    @Query("""
            SELECT f FROM Filter f
            JOIN f.artist a
            WHERE a.id = :artistId AND a.deletedAt IS NULL AND f.deletedAt IS NULL
                AND (a.id = :viewerId OR f.status = com.chalkak.backend.filter.domain.FilterStatus.PUBLIC)
            ORDER BY f.createdAt DESC, f.id DESC
            """)
    Slice<Filter> findVisibleByArtistId(
            @Param("artistId") UUID artistId,
            @Param("viewerId") UUID viewerId,
            Pageable pageable
    );

    @Query("""
            SELECT f FROM Filter f
            JOIN f.artist a
            WHERE f.id = :filterId AND a.deletedAt IS NULL AND f.deletedAt IS NULL
                AND (a.id = :viewerId OR f.status = com.chalkak.backend.filter.domain.FilterStatus.PUBLIC)
            """)
    Optional<Filter> findVisibleById(@Param("filterId") UUID filterId,
            @Param("viewerId") UUID viewerId);

    Optional<Filter> findByIdAndDeletedAtIsNull(UUID filterId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT f FROM Filter f WHERE f.id = :filterId AND f.deletedAt IS NULL")
    Optional<Filter> findActiveByIdForUpdate(@Param("filterId") UUID filterId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT f FROM Filter f WHERE f.id = :filterId")
    Optional<Filter> findByIdForUpdate(@Param("filterId") UUID filterId);

    @Query(value = """
            SELECT u.id FROM post_image_uploads u
            WHERE u.id IN (:uploadIds) AND u.user_id = :userId
                AND u.status = 'ISSUED' AND u.claimed_at IS NULL AND u.expires_at > :now
            """, nativeQuery = true)
    List<UUID> findPendingPhotoUploadIds(
            @Param("userId") UUID userId,
            @Param("uploadIds") List<UUID> uploadIds,
            @Param("now") Instant now
    );

    @Query(value = """
            SELECT upload_id
            FROM filter_photos
            WHERE filter_id = :filterId
            """, nativeQuery = true)
    List<UUID> findPhotoUploadIds(@Param("filterId") UUID filterId);

    @Query(value = """
            SELECT u.* FROM filter_photos p
            JOIN post_image_uploads u ON u.id = p.upload_id
            WHERE p.filter_id = :filterId
            ORDER BY p.sort_order
            """, nativeQuery = true)
    List<PostImageUpload> findPhotoUploads(@Param("filterId") UUID filterId);

    @Modifying
    @Query(value = "DELETE FROM filter_photos WHERE filter_id = :filterId", nativeQuery = true)
    void deletePhotoUploads(@Param("filterId") UUID filterId);

    @Modifying
    @Query(value = """
            INSERT INTO filter_photos (filter_id, upload_id, sort_order)
            VALUES (:filterId, :uploadId, :sortOrder)
            """, nativeQuery = true)
    void insertPhotoUpload(
            @Param("filterId") UUID filterId,
            @Param("uploadId") UUID uploadId,
            @Param("sortOrder") int sortOrder
    );
}
