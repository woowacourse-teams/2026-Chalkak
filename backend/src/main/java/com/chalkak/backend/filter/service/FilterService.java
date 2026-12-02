package com.chalkak.backend.filter.service;

import com.chalkak.backend.exception.ErrorCode;
import com.chalkak.backend.exception.ForbiddenException;
import com.chalkak.backend.exception.NotFoundException;
import com.chalkak.backend.exception.UnauthorizedException;
import com.chalkak.backend.filter.domain.Filter;
import com.chalkak.backend.filter.repository.FilterRepository;
import com.chalkak.backend.filter.repository.FilterSlice;
import com.chalkak.backend.photo.service.ImageUrlProvider;
import com.chalkak.backend.post.domain.PostImageUpload;
import com.chalkak.backend.post.repository.PostImageStorage;
import com.chalkak.backend.post.repository.PostImageUploadRepository;
import com.chalkak.backend.user.domain.User;
import com.chalkak.backend.user.repository.UserRepository;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class FilterService {

    private static final String UPDATE_REQUIRES_ARTIST = "작가만 필터 초안을 수정할 수 있습니다.";

    private final UserRepository userRepository;
    private final FilterRepository filterRepository;
    private final PostImageUploadRepository postImageUploadRepository;
    private final PostImageStorage postImageStorage;
    private final ImageUrlProvider imageUrlProvider;
    private final TransactionTemplate readTransaction;
    private final TransactionTemplate writeTransaction;

    public FilterService(
            UserRepository userRepository,
            FilterRepository filterRepository,
            PostImageUploadRepository postImageUploadRepository,
            PostImageStorage postImageStorage,
            ImageUrlProvider imageUrlProvider,
            PlatformTransactionManager transactionManager
    ) {
        this.userRepository = userRepository;
        this.filterRepository = filterRepository;
        this.postImageUploadRepository = postImageUploadRepository;
        this.postImageStorage = postImageStorage;
        this.imageUrlProvider = imageUrlProvider;
        this.readTransaction = new TransactionTemplate(transactionManager);
        this.readTransaction.setReadOnly(true);
        this.writeTransaction = new TransactionTemplate(transactionManager);
    }

    @Transactional
    public FilterDraftResult prepareDraft(UUID userId) {
        // 같은 작가의 동시 요청이 모두 빈 초안이 없다고 판단하지 않도록 조회 전 작가 행을 잠근다.
        User artist = requireArtist(userRepository.findActiveByIdForUpdate(userId),
                "작가만 필터 초안을 만들 수 있습니다.");
        Optional<UUID> emptyDraftId = filterRepository.findEmptyDraftId(artist.getId());
        if (emptyDraftId.isPresent()) {
            return new FilterDraftResult(emptyDraftId.get(), false);
        }
        Filter draft = filterRepository.save(Filter.createDraft(artist, Instant.now()));
        return new FilterDraftResult(draft.getId(), true);
    }

    @Transactional(propagation = Propagation.NEVER)
    public void updateDraft(
            UUID filterId,
            UUID userId,
            String name,
            String description,
            List<UUID> uploadIds
    ) {
        Set<UUID> stagedUploadIds = findStagedUploadIds(
                filterId,
                userId,
                name,
                description,
                uploadIds
        );
        writeTransaction.executeWithoutResult(transaction -> saveDraftChanges(
                filterId,
                userId,
                name,
                description,
                uploadIds,
                stagedUploadIds
        ));
    }

    private void saveDraftChanges(
            UUID filterId,
            UUID userId,
            String name,
            String description,
            List<UUID> uploadIds,
            Set<UUID> stagedUploadIds
    ) {
        getActiveArtist(userId, UPDATE_REQUIRES_ARTIST);
        Filter filter = filterRepository.findActiveByIdForUpdate(filterId)
                .orElseThrow(this::filterNotFound);
        validateFilterOwner(filter, userId);
        Instant now = Instant.now();
        if (name != null || description != null) {
            filter.updateDraft(
                    name,
                    description,
                    now
            );
        }
        if (uploadIds != null) {
            List<UUID> replacementUploadIds = filter.replacePhotos(uploadIds, now).uploadIds();
            claimNewPhotos(
                    filterId,
                    userId,
                    replacementUploadIds,
                    stagedUploadIds
            );
            filterRepository.replacePhotoUploads(filterId, replacementUploadIds);
        }
    }

    @Transactional
    public void deleteDraft(UUID filterId, UUID userId) {
        getActiveArtist(userId, "작가만 필터 초안을 삭제할 수 있습니다.");
        Filter filter = filterRepository.findByIdForUpdate(filterId)
                .orElseThrow(this::filterNotFound);
        validateFilterOwner(filter, userId);
        filter.deleteDraft(Instant.now());
    }

    @Transactional(readOnly = true)
    public AuthorFilterListResult getAuthorFilters(
            UUID artistId,
            UUID viewerId,
            int page,
            int pageSize
    ) {
        if (!userRepository.existsActiveById(artistId)) {
            throw new NotFoundException(ErrorCode.BUSINESS_ERROR, "작성자를 찾을 수 없습니다.");
        }

        FilterSlice slice = filterRepository.findVisibleByArtistId(
                artistId,
                viewerId,
                page,
                pageSize
        );
        return AuthorFilterListResult.fromSlice(
                slice,
                page,
                pageSize
        );
    }

    @Transactional(readOnly = true)
    public FilterDetailResult getFilter(UUID filterId, UUID viewerId) {
        Filter filter = filterRepository.findVisibleById(filterId, viewerId)
                .orElseThrow(this::filterNotFound);
        boolean owner = filter.isOwnedBy(viewerId);
        List<FilterDetailResult.Photo> photos = filterRepository.findPhotoUploads(filterId).stream()
                .filter(upload -> owner || upload.isProcessed())
                .map(this::toPhoto)
                .toList();

        return FilterDetailResult.fromFilter(filter, photos);
    }

    private NotFoundException filterNotFound() {
        return new NotFoundException(ErrorCode.BUSINESS_ERROR, "필터를 찾을 수 없습니다.");
    }

    private void validateFilterOwner(Filter filter, UUID userId) {
        if (!filter.isOwnedBy(userId)) {
            throw new ForbiddenException(ErrorCode.FORBIDDEN, "본인의 필터가 아닙니다.");
        }
    }

    private User getActiveArtist(UUID userId, String notArtistMessage) {
        return requireArtist(userRepository.findActiveByIdForShare(userId), notArtistMessage);
    }

    private User requireArtist(Optional<User> user, String notArtistMessage) {
        User artist = user
                .orElseThrow(() -> new UnauthorizedException(
                        ErrorCode.UNAUTHORIZED,
                        "유효하지 않은 인증 정보입니다."));
        artist.validateAccessible();
        if (!artist.isArtist()) {
            throw new ForbiddenException(ErrorCode.FORBIDDEN, notArtistMessage);
        }
        return artist;
    }

    private Set<UUID> findStagedUploadIds(
            UUID filterId,
            UUID userId,
            String name,
            String description,
            List<UUID> uploadIds
    ) {
        if (uploadIds == null || uploadIds.isEmpty()) {
            return Set.of();
        }

        // 스토리지 응답을 기다리는 동안 이미지 처리 콜백이 업로드 행을 잠글 수 있게 한다.
        List<UUID> pendingUploadIds = readTransaction
                .execute(transaction -> findPendingPhotoUploadIds(
                        filterId,
                        userId,
                        name,
                        description,
                        uploadIds
                ));
        return pendingUploadIds.stream()
                .filter(postImageStorage::existsUploadedImage)
                .collect(Collectors.toSet());
    }

    private List<UUID> findPendingPhotoUploadIds(
            UUID filterId,
            UUID userId,
            String name,
            String description,
            List<UUID> uploadIds
    ) {
        requireArtist(userRepository.findActiveById(userId), UPDATE_REQUIRES_ARTIST);
        Filter filter = filterRepository.findActiveById(filterId)
                .orElseThrow(this::filterNotFound);
        validateFilterOwner(filter, userId);
        filter.validateDraftUpdate(
                name,
                description,
                uploadIds
        );
        return filterRepository.findPendingPhotoUploadIds(
                userId,
                uploadIds,
                Instant.now()
        );
    }

    private void claimNewPhotos(
            UUID filterId,
            UUID userId,
            List<UUID> uploadIds,
            Set<UUID> stagedUploadIds
    ) {
        if (uploadIds.isEmpty()) {
            return;
        }
        Set<UUID> currentUploadIds = filterRepository.findPhotoUploads(filterId).stream()
                .map(PostImageUpload::getId)
                .collect(Collectors.toSet());

        // 여러 초안에서 같은 업로드를 동시에 연결하더라도 업로드 행을 같은 순서로 잠근다.
        List<UUID> newUploadIds = uploadIds.stream()
                .filter(uploadId -> !currentUploadIds.contains(uploadId))
                .sorted()
                .toList();
        for (UUID uploadId : newUploadIds) {
            PostImageUpload upload = postImageUploadRepository.findByIdForUpdate(uploadId)
                    .filter(candidate -> candidate.isOwnedBy(userId))
                    .orElseThrow(this::createUploadedPhotoNotFoundException);
            upload.claim(Instant.now());
            if (!upload.isProcessed() && !stagedUploadIds.contains(uploadId)) {
                throw createUploadedPhotoNotFoundException();
            }
        }
    }

    private NotFoundException createUploadedPhotoNotFoundException() {
        return new NotFoundException(ErrorCode.BUSINESS_ERROR, "업로드한 사진을 찾을 수 없습니다.");
    }

    private FilterDetailResult.Photo toPhoto(PostImageUpload upload) {
        UUID uploadId = upload.getId();
        String originalImageUrl = null;
        String thumbnailImageUrl = null;
        if (upload.isProcessed()) {
            originalImageUrl = imageUrlProvider
                    .getUrl(postImageStorage.toOriginalStorageKey(uploadId));
            thumbnailImageUrl = imageUrlProvider
                    .getUrl(postImageStorage.toThumbnailStorageKey(uploadId));
        }

        return new FilterDetailResult.Photo(
                uploadId,
                upload.getStatus(),
                originalImageUrl,
                thumbnailImageUrl
        );
    }
}
