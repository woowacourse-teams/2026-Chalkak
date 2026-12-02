package com.chalkak.backend.filter.api.v1.controller;

import static com.chalkak.backend.post.support.AuthorPostFixtures.createUser;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.chalkak.backend.auth.infrastructure.infra.token.access.JwtAccessTokenProvider;
import com.chalkak.backend.post.repository.PostImageStorage;
import com.chalkak.backend.support.DatabaseCleaner;
import com.chalkak.backend.support.IntegrationTestSupport;
import java.sql.Timestamp;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@AutoConfigureMockMvc
class FilterDraftUpdateApiTest extends IntegrationTestSupport {

    private static final String PATH = "/api/v1/filters/{filterId}";
    private static final String UPDATE_NAME = """
            {"name":"수정한 이름"}
            """;
    private static final String CLEAR_PHOTOS = """
            {"uploadIds":[]}
            """;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private JwtAccessTokenProvider accessTokenProvider;

    @MockitoBean
    private PostImageStorage postImageStorage;

    private DatabaseCleaner databaseCleaner;

    @BeforeEach
    void setUp() {
        databaseCleaner = new DatabaseCleaner(jdbcTemplate);
        databaseCleaner.clean();
    }

    @AfterEach
    void tearDown() {
        databaseCleaner.clean();
    }

    @Test
    @DisplayName("보낸 텍스트만 바꾸며 공백을 보내면 값을 지운다")
    void updateDraft_partialText_updatesOnlyProvidedFields() throws Exception {
        // Given
        UUID artistId = createArtist();
        UUID filterId = createFilter(artistId, "DRAFT");
        UUID uploadId = createUpload(artistId, "READY");
        updateDraft(
                artistId,
                filterId,
                photos(uploadId)
        ).andExpect(status().isNoContent());

        // When & Then
        updateDraft(
                artistId,
                filterId,
                """
                        {"name":"  수정한 이름  ","description":null,"uploadIds":null}
                        """
        ).andExpect(status().isNoContent());
        getDraft(artistId, filterId)
                .andExpect(jsonPath("$.name").value("수정한 이름"))
                .andExpect(jsonPath("$.description").value("기존 설명"))
                .andExpect(jsonPath("$.photos[0].uploadId").value(uploadId.toString()));

        updateDraft(
                artistId,
                filterId,
                """
                        {"description":"   "}
                        """
        ).andExpect(status().isNoContent());
        getDraft(artistId, filterId)
                .andExpect(jsonPath("$.name").value("수정한 이름"))
                .andExpect(jsonPath("$.description").doesNotExist())
                .andExpect(jsonPath("$.photos[0].uploadId").value(uploadId.toString()));
    }

    @Test
    @DisplayName("빈 배열로 소개 사진 연결을 모두 해제해도 이미 사용한 업로드 기록은 남는다")
    void updateDraft_emptyUploadIds_clearsPhotosAndPreservesClaims() throws Exception {
        // Given
        UUID artistId = createArtist();
        UUID filterId = createFilter(artistId, "DRAFT");
        UUID firstPhoto = createUpload(artistId, "READY");
        UUID secondPhoto = createUpload(artistId, "READY");
        updateDraft(
                artistId,
                filterId,
                photos(firstPhoto, secondPhoto)
        ).andExpect(status().isNoContent());
        Timestamp firstClaimedAt = getClaimedAt(firstPhoto);
        Timestamp secondClaimedAt = getClaimedAt(secondPhoto);
        assertThat(getPhotoIds(filterId)).containsExactly(firstPhoto, secondPhoto);

        // When
        updateDraft(
                artistId,
                filterId,
                CLEAR_PHOTOS
        ).andExpect(status().isNoContent());

        // Then
        getDraft(artistId, filterId)
                .andExpect(jsonPath("$.name").value("기존 이름"))
                .andExpect(jsonPath("$.description").value("기존 설명"))
                .andExpect(jsonPath("$.photos").isEmpty());
        assertThat(getPhotoIds(filterId)).isEmpty();
        assertThat(getClaimedAt(firstPhoto)).isNotNull().isEqualTo(firstClaimedAt);
        assertThat(getClaimedAt(secondPhoto)).isNotNull().isEqualTo(secondClaimedAt);

        updateDraft(
                artistId,
                filterId,
                photos(firstPhoto)
        ).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("이미 사용된 사진입니다."));
        assertThat(getPhotoIds(filterId)).isEmpty();
    }

    @Test
    @DisplayName("사진 목록을 순서대로 교체하며 이미 연결한 사진의 순서를 다시 바꿀 수 있다")
    void updateDraft_replacePhotos_preservesOrderAndClaims() throws Exception {
        // Given
        UUID artistId = createArtist();
        UUID filterId = createFilter(artistId, "DRAFT");
        UUID ready = createUpload(artistId, "READY");
        UUID processing = createUpload(artistId, "ISSUED");
        UUID replacement = createUpload(artistId, "READY");
        given(postImageStorage.existsUploadedImage(processing)).willReturn(true);
        updateDraft(
                artistId,
                filterId,
                photos(ready, processing)
        ).andExpect(status().isNoContent());
        var firstClaimedAt = getClaimedAt(ready);

        // When & Then
        updateDraft(
                artistId,
                filterId,
                photos(processing, ready)
        ).andExpect(status().isNoContent());
        getDraft(artistId, filterId)
                .andExpect(jsonPath("$.photos[0].uploadId").value(processing.toString()))
                .andExpect(jsonPath("$.photos[0].status").value("ISSUED"))
                .andExpect(jsonPath("$.photos[1].uploadId").value(ready.toString()));
        updateDraft(
                artistId,
                filterId,
                photos(replacement, ready)
        ).andExpect(status().isNoContent());
        assertThat(getPhotoIds(filterId)).containsExactly(replacement, ready);
        assertThat(getClaimedAt(ready)).isNotNull().isEqualTo(firstClaimedAt);
        assertThat(getClaimedAt(replacement)).isNotNull();
        assertThat(getClaimedAt(processing)).isNotNull();
        verify(postImageStorage).existsUploadedImage(processing);
        verify(postImageStorage, never()).existsUploadedImage(ready);
    }

    @Test
    @DisplayName("실제 파일이 없는 업로드를 연결하면 기존 사진과 필터 정보를 보존한다")
    void updateDraft_missingUploadedFile_preservesDraft() throws Exception {
        // Given
        UUID artistId = createArtist();
        UUID filterId = createFilter(artistId, "DRAFT");
        UUID current = createUpload(artistId, "READY");
        UUID valid = createUpload(artistId, "READY");
        UUID missing = createUpload(artistId, "ISSUED");
        assertThat(valid.compareTo(missing)).isNegative();
        updateDraft(
                artistId,
                filterId,
                photos(current)
        ).andExpect(status().isNoContent());

        // When
        updateDraft(
                artistId,
                filterId,
                """
                        {"name":"새 이름","uploadIds":["%s","%s"]}
                        """.formatted(valid, missing)
        ).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("업로드한 사진을 찾을 수 없습니다."));

        // Then
        getDraft(artistId, filterId).andExpect(jsonPath("$.name").value("기존 이름"));
        assertThat(getPhotoIds(filterId)).containsExactly(current);
        assertThat(getClaimedAt(valid)).isNull();
        assertThat(getClaimedAt(missing)).isNull();
    }

    @Test
    @DisplayName("파일 확인 중 사진이 처리 완료되면 임시 파일이 없어도 연결한다")
    void updateDraft_readyDuringFileCheck_connectsProcessedPhoto() throws Exception {
        // Given
        UUID artistId = createArtist();
        UUID filterId = createFilter(artistId, "DRAFT");
        UUID uploadId = createUpload(artistId, "ISSUED");
        given(postImageStorage.existsUploadedImage(uploadId)).willAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            try (var executor = Executors.newSingleThreadExecutor()) {
                executor.submit(() -> jdbcTemplate.update(
                        """
                                WITH locked_upload AS (
                                    SELECT id FROM post_image_uploads WHERE id = ? FOR UPDATE NOWAIT
                                )
                                UPDATE post_image_uploads u SET status = 'READY', image_metadata = '{}'::jsonb
                                FROM locked_upload WHERE u.id = locked_upload.id
                                """,
                        uploadId
                )).get(5, TimeUnit.SECONDS);
            }
            return false;
        });

        // When & Then
        updateDraft(
                artistId,
                filterId,
                photos(uploadId)
        ).andExpect(status().isNoContent());
        getDraft(artistId, filterId).andExpect(jsonPath("$.photos[0].status").value("READY"));
        assertThat(getClaimedAt(uploadId)).isNotNull();
    }

    @Test
    @DisplayName("파일 확인 중 작가 권한이 회수되면 사진을 연결하지 않는다")
    void updateDraft_artistRoleRevokedDuringFileCheck_rejectsUpdate() throws Exception {
        // Given
        UUID artistId = createArtist();
        UUID filterId = createFilter(artistId, "DRAFT");
        UUID uploadId = createUpload(artistId, "ISSUED");
        given(postImageStorage.existsUploadedImage(uploadId)).willAnswer(invocation -> {
            jdbcTemplate.update("UPDATE users SET role = 'USER' WHERE id = ?", artistId);
            return true;
        });

        // When
        updateDraft(
                artistId,
                filterId,
                photos(uploadId)
        ).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("작가만 필터 초안을 수정할 수 있습니다."));

        // Then
        assertThat(getPhotoIds(filterId)).isEmpty();
        assertThat(getClaimedAt(uploadId)).isNull();
    }

    @Test
    @DisplayName("사진과 함께 보낸 필터 이름이 너무 길면 파일을 확인하기 전에 거절한다")
    void updateDraft_invalidNameWithPendingPhoto_rejectsBeforeFileCheck() throws Exception {
        // Given
        UUID artistId = createArtist();
        UUID filterId = createFilter(artistId, "DRAFT");
        UUID uploadId = createUpload(artistId, "ISSUED");

        // When
        updateDraft(
                artistId,
                filterId,
                """
                        {"name":"%s","uploadIds":["%s"]}
                        """.formatted("가".repeat(31), uploadId)
        ).andExpect(status().isBadRequest());

        // Then
        verify(postImageStorage, never()).existsUploadedImage(uploadId);
    }

    @Test
    @DisplayName("다른 회원의 사진 때문에 수정이 실패하면 기존 내용을 보존하고 새 사진의 선점을 되돌린다")
    void updateDraft_otherMembersUpload_rollsBackEntireUpdate() throws Exception {
        // Given
        UUID artistId = createArtist();
        UUID filterId = createFilter(artistId, "DRAFT");
        UUID current = createUpload(artistId, "READY");
        UUID valid = createUpload(artistId, "READY");
        UUID other = createUpload(createUser(jdbcTemplate), "ISSUED");
        assertThat(valid.compareTo(other)).isNegative();
        updateDraft(
                artistId,
                filterId,
                photos(current)
        ).andExpect(status().isNoContent());

        // When
        updateDraft(
                artistId,
                filterId,
                """
                        {"name":"새 이름","uploadIds":["%s","%s"]}
                        """.formatted(valid, other)
        ).andExpect(status().isNotFound());

        // Then
        getDraft(artistId, filterId).andExpect(jsonPath("$.name").value("기존 이름"));
        assertThat(getPhotoIds(filterId)).containsExactly(current);
        assertThat(getClaimedAt(valid)).isNull();
        verify(postImageStorage, never()).existsUploadedImage(other);
    }

    @Test
    @DisplayName("두 초안이 같은 사진을 동시에 연결하면 한쪽만 성공한다")
    void updateDraft_concurrentPhotoClaims_allowsOnlyOneFilter() throws Exception {
        // Given
        UUID artistId = createArtist();
        UUID first = createFilter(artistId, "DRAFT");
        UUID second = createFilter(artistId, "DRAFT");
        UUID uploadId = createUpload(artistId, "READY");
        CyclicBarrier start = new CyclicBarrier(2);

        // When & Then
        try (var executor = Executors.newFixedThreadPool(2)) {
            var firstResult = executor.submit(() -> updateAfterBarrier(
                    start,
                    artistId,
                    first,
                    uploadId
            ));
            var secondResult = executor.submit(() -> updateAfterBarrier(
                    start,
                    artistId,
                    second,
                    uploadId
            ));
            assertThat(List.of(firstResult.get(10, TimeUnit.SECONDS),
                    secondResult.get(10, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(204, 400);
        }
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM filter_photos WHERE upload_id = ?",
                Integer.class,
                uploadId
        )).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"PUBLIC", "PRIVATE"})
    @DisplayName("공개했거나 비공개로 내린 필터는 수정할 수 없다")
    void updateDraft_nonDraft_returnsBadRequest(String filterStatus) throws Exception {
        // Given
        UUID artistId = createArtist();
        UUID filterId = createFilter(artistId, filterStatus);
        UUID uploadId = createUpload(artistId, "READY");

        // When & Then
        updateDraft(
                artistId,
                filterId,
                UPDATE_NAME
        ).andExpect(status().isBadRequest());
        updateDraft(
                artistId,
                filterId,
                photos(uploadId)
        ).andExpect(status().isBadRequest());
        updateDraft(
                artistId,
                filterId,
                CLEAR_PHOTOS
        ).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("초안 상태의 필터만 수정할 수 있습니다."));
        assertThat(getPhotoIds(filterId)).isEmpty();
        assertThat(getClaimedAt(uploadId)).isNull();
    }

    @Test
    @DisplayName("다른 작가의 공개 필터 수정은 초안 상태와 파일을 확인하기 전에 거절한다")
    void updateDraft_otherArtistsPublicFilter_returnsForbiddenBeforeStorageCheck()
            throws Exception {
        // Given
        UUID filterId = createFilter(createArtist(), "PUBLIC");
        UUID otherArtistId = createArtist();
        UUID uploadId = createUpload(otherArtistId, "ISSUED");

        // When & Then
        updateDraft(
                otherArtistId,
                filterId,
                UPDATE_NAME
        ).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("본인의 필터가 아닙니다."));
        updateDraft(
                otherArtistId,
                filterId,
                CLEAR_PHOTOS
        ).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("본인의 필터가 아닙니다."));
        updateDraft(
                otherArtistId,
                filterId,
                photos(uploadId)
        ).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("본인의 필터가 아닙니다."));
        verify(postImageStorage, never()).existsUploadedImage(uploadId);
    }

    @Test
    @DisplayName("다른 작가, 권한이 회수된 작성자, 정지된 작성자의 수정은 거절한다")
    void updateDraft_withoutArtistPermission_returnsForbidden() throws Exception {
        UUID artistId = createArtist();
        UUID filterId = createFilter(artistId, "DRAFT");
        updateDraft(
                createArtist(),
                filterId,
                CLEAR_PHOTOS
        ).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("본인의 필터가 아닙니다."));

        UUID uploadId = createUpload(artistId, "ISSUED");
        jdbcTemplate.update("UPDATE users SET role = 'USER' WHERE id = ?", artistId);
        updateDraft(
                artistId,
                filterId,
                photos(uploadId)
        ).andExpect(status().isForbidden());
        verify(postImageStorage, never()).existsUploadedImage(uploadId);

        jdbcTemplate.update("UPDATE users SET role = 'ARTIST', status = 'BANNED' WHERE id = ?",
                artistId);
        updateDraft(
                artistId,
                filterId,
                UPDATE_NAME
        ).andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("이미 사용한 사진, 처리 실패 사진, 만료된 사진은 새로 연결할 수 없다")
    void updateDraft_invalidUploadState_returnsBadRequest() throws Exception {
        UUID artistId = createArtist();
        UUID filterId = createFilter(artistId, "DRAFT");
        UUID used = createUpload(artistId, "READY");
        UUID rejected = createUpload(artistId, "REJECTED");
        UUID expired = createUpload(artistId, "READY");
        jdbcTemplate.update(
                "UPDATE post_image_uploads SET claimed_at = CURRENT_TIMESTAMP WHERE id = ?", used);
        jdbcTemplate.update(
                "UPDATE post_image_uploads SET expires_at = CURRENT_TIMESTAMP WHERE id = ?",
                expired);

        List<UUID> invalidUploads = List.of(
                used,
                rejected,
                expired
        );
        for (UUID uploadId : invalidUploads) {
            updateDraft(
                    artistId,
                    filterId,
                    photos(uploadId)
            ).andExpect(status().isBadRequest());
        }
        assertThat(getPhotoIds(filterId)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"uploadIds\":null}", "{\"uploadIds\":[null]}",
            "{\"uploadIds\":[\"1-1-1-1-1\"]}"})
    @DisplayName("수정할 값이 없거나 업로드 목록 형식이 잘못되면 거절한다")
    void updateDraft_invalidBody_returnsBadRequest(String body) throws Exception {
        UUID artistId = createArtist();
        updateDraft(
                artistId,
                createFilter(artistId, "DRAFT"),
                body
        ).andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("사진이 중복되거나 6장 이상이면 거절한다")
    void updateDraft_invalidPhotoCountOrDuplicate_returnsBadRequest() throws Exception {
        UUID artistId = createArtist();
        UUID filterId = createFilter(artistId, "DRAFT");
        UUID uploadId = createUpload(artistId, "READY");
        updateDraft(
                artistId,
                filterId,
                photos(uploadId, uploadId)
        ).andExpect(status().isBadRequest());
        updateDraft(
                artistId,
                filterId,
                photos(
                        uploadId,
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        UUID.randomUUID()
                )
        ).andExpect(status().isBadRequest());
        assertThat(getClaimedAt(uploadId)).isNull();
    }

    @Test
    @DisplayName("이름은 공백 제거 후 코드 포인트 30자까지 저장하고 31자는 거절한다")
    void updateDraft_nameLengthBoundary_countsCodePoints() throws Exception {
        UUID artistId = createArtist();
        UUID filterId = createFilter(artistId, "DRAFT");
        String name = "🌲".repeat(30);
        updateDraft(
                artistId,
                filterId,
                "{\"name\":\" %s \"}".formatted(name)
        ).andExpect(status().isNoContent());
        updateDraft(
                artistId,
                filterId,
                "{\"name\":\"%s!\"}".formatted(name)
        ).andExpect(status().isBadRequest());
        getDraft(artistId, filterId).andExpect(jsonPath("$.name").value(name));
    }

    @Test
    @DisplayName("OpenAPI에 필터 수정의 토큰 인증, 요청과 204 응답 계약이 노출된다")
    void updateDraft_openApi_exposesContract() throws Exception {
        String operation = "$.paths['" + PATH + "'].patch";
        String photosProperty = "$.components.schemas.FilterDraftUpdateRequest.properties.uploadIds";
        mockMvc.perform(get("/v3/api-docs/user-api"))
                .andExpect(status().isOk())
                .andExpect(jsonPath(operation + ".security[0].accessToken").exists())
                .andExpect(jsonPath(
                        operation + ".requestBody.content['application/json'].schema['$ref']")
                        .value("#/components/schemas/FilterDraftUpdateRequest"))
                .andExpect(jsonPath(operation + ".responses['204']").exists())
                .andExpect(jsonPath(photosProperty + ".maxItems").value(5))
                .andExpect(jsonPath(photosProperty + ".description")
                        .value("소개 사진 업로드 ID 목록. 빈 배열은 연결을 모두 해제하고, 생략 또는 null이면 유지합니다."));
    }

    private int updateAfterBarrier(
            CyclicBarrier start,
            UUID artistId,
            UUID filterId,
            UUID uploadId
    ) throws Exception {
        start.await(5, TimeUnit.SECONDS);
        return updateDraft(
                artistId,
                filterId,
                photos(uploadId)
        ).andReturn().getResponse().getStatus();
    }

    private UUID createArtist() {
        UUID userId = createUser(jdbcTemplate);
        jdbcTemplate.update("UPDATE users SET role = 'ARTIST' WHERE id = ?", userId);
        return userId;
    }

    private UUID createFilter(UUID artistId, String filterStatus) {
        return jdbcTemplate.queryForObject(
                """
                        INSERT INTO filters (artist_id, name, description, status, published_at)
                        VALUES (?, '기존 이름', '기존 설명', ?, CASE WHEN ? = 'DRAFT' THEN NULL ELSE CURRENT_TIMESTAMP END)
                        RETURNING id
                        """,
                UUID.class,
                artistId,
                filterStatus,
                filterStatus
        );
    }

    private UUID createUpload(UUID userId, String uploadStatus) {
        return jdbcTemplate.queryForObject(
                """
                        INSERT INTO post_image_uploads (user_id, status, expires_at, image_metadata, rejection_reason)
                        VALUES (?, CAST(? AS post_image_upload_status), CURRENT_TIMESTAMP + INTERVAL '1 hour',
                            CASE WHEN ? = 'READY' THEN '{}'::jsonb END, CASE WHEN ? = 'REJECTED' THEN 'CORRUPTED_IMAGE' END)
                        RETURNING id
                        """,
                UUID.class,
                userId,
                uploadStatus,
                uploadStatus,
                uploadStatus
        );
    }

    private List<UUID> getPhotoIds(UUID filterId) {
        return jdbcTemplate.queryForList(
                "SELECT upload_id FROM filter_photos WHERE filter_id = ? ORDER BY sort_order",
                UUID.class,
                filterId
        );
    }

    private Timestamp getClaimedAt(UUID uploadId) {
        return jdbcTemplate.queryForObject(
                "SELECT claimed_at FROM post_image_uploads WHERE id = ?",
                Timestamp.class,
                uploadId
        );
    }

    private String photos(UUID... uploadIds) {
        return "{\"uploadIds\":%s}".formatted(List.of(uploadIds).stream()
                .map(id -> "\"" + id + "\"")
                .toList());
    }

    private ResultActions updateDraft(
            UUID viewerId,
            UUID filterId,
            String body
    ) throws Exception {
        return mockMvc.perform(patch(PATH, filterId)
                .header(HttpHeaders.AUTHORIZATION, bearerToken(viewerId))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private ResultActions getDraft(UUID viewerId, UUID filterId) throws Exception {
        return mockMvc
                .perform(get(PATH, filterId).header(HttpHeaders.AUTHORIZATION,
                        bearerToken(viewerId)))
                .andExpect(status().isOk());
    }

    private String bearerToken(UUID userId) {
        return "Bearer " + accessTokenProvider.issueForSession(userId, UUID.randomUUID()).value();
    }
}
