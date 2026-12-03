package com.chalkak.backend.filter.repository;

import com.chalkak.backend.filter.domain.Filter;
import com.chalkak.backend.post.domain.PostImageUpload;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface FilterRepository {

    Filter save(Filter filter);

    Optional<UUID> findEmptyDraftId(UUID artistId);

    FilterSlice findVisibleByArtistId(
            UUID artistId,
            UUID viewerId,
            int page,
            int pageSize
    );

    Optional<Filter> findVisibleById(UUID filterId, UUID viewerId);

    Optional<Filter> findActiveById(UUID filterId);

    Optional<Filter> findActiveByIdForUpdate(UUID filterId);

    Optional<Filter> findByIdForUpdate(UUID filterId);

    List<UUID> findPendingPhotoUploadIds(
            UUID userId,
            List<UUID> uploadIds,
            Instant now
    );

    List<UUID> findPhotoUploadIds(UUID filterId);

    List<PostImageUpload> findPhotoUploads(UUID filterId);

    void replacePhotoUploads(UUID filterId, List<UUID> uploadIds);
}
