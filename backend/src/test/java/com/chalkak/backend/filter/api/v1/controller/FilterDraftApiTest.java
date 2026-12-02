package com.chalkak.backend.filter.api.v1.controller;

import static com.chalkak.backend.post.support.AuthorPostFixtures.createUser;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.chalkak.backend.auth.infrastructure.infra.token.access.JwtAccessTokenProvider;
import com.chalkak.backend.support.DatabaseCleaner;
import com.chalkak.backend.support.IntegrationTestSupport;
import com.jayway.jsonpath.JsonPath;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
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
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@AutoConfigureMockMvc
class FilterDraftApiTest extends IntegrationTestSupport {

    private static final String PATH = "/api/v1/filters";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private JwtAccessTokenProvider accessTokenProvider;

    @Autowired
    private PlatformTransactionManager transactionManager;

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
    @DisplayName("다시 생성하면 이미 있는 빈 초안의 ID를 반환한다")
    void createDraft_existingEmptyDraft_reusesItsId() throws Exception {
        // Given
        UUID artistId = createArtist();
        String draftId = createDraftId(artistId);

        // When & Then
        createDraft(artistId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.filterId").value(draftId));
        assertThat(countDrafts(artistId)).isEqualTo(1L);
    }

    @Test
    @DisplayName("빈 초안이 여러 개 있으면 가장 최근에 생성한 초안을 반환한다")
    void createDraft_multipleEmptyDrafts_reusesNewestDraft() throws Exception {
        // Given
        UUID artistId = createArtist();
        UUID olderDraft = UUID.fromString(createDraftId(artistId));
        jdbcTemplate.update("""
                UPDATE filters SET name = '작성 중', created_at = CURRENT_TIMESTAMP - INTERVAL '1 day'
                WHERE id = ?
                """, olderDraft);
        String newestDraftId = createDraftId(artistId);
        jdbcTemplate.update("UPDATE filters SET name = NULL WHERE id = ?", olderDraft);

        // When & Then
        createDraft(artistId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.filterId").value(newestDraftId));
        assertThat(countDrafts(artistId)).isEqualTo(2L);
    }

    @ParameterizedTest
    @ValueSource(strings = {"name", "description"})
    @DisplayName("이름 또는 설명을 저장한 초안이 있으면 다른 빈 초안을 생성한다")
    void createDraft_existingDraftWithText_createsNewDraft(String field) throws Exception {
        // Given
        UUID artistId = createArtist();
        String draftId = createDraftId(artistId);
        mockMvc.perform(patch(PATH + "/{filterId}", draftId)
                .header(HttpHeaders.AUTHORIZATION, bearerToken(artistId))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"%s":"따뜻한 필름"}
                        """.formatted(field)))
                .andExpect(status().isNoContent());

        // When
        String newDraftId = createDraftId(artistId);

        // Then
        assertThat(newDraftId).isNotEqualTo(draftId);
        createDraft(artistId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.filterId").value(newDraftId));
        assertThat(countDrafts(artistId)).isEqualTo(2L);
    }

    @Test
    @DisplayName("사진이 있는 초안, 타인 초안, 삭제한 초안과 공개 또는 비공개 필터는 재사용하지 않는다")
    void createDraft_noReusableDraft_createsNewDraft() throws Exception {
        // Given
        UUID artistId = createArtist();
        UUID photoDraft = insertFilter(
                artistId,
                "DRAFT",
                false
        );
        UUID uploadId = jdbcTemplate.queryForObject(
                """
                        INSERT INTO post_image_uploads (user_id, status, expires_at, claimed_at, image_metadata)
                        VALUES (?, 'READY', CURRENT_TIMESTAMP + INTERVAL '1 hour', CURRENT_TIMESTAMP, '{}'::jsonb)
                        RETURNING id
                        """,
                UUID.class,
                artistId
        );
        jdbcTemplate.update(
                "INSERT INTO filter_photos (filter_id, sort_order, upload_id) VALUES (?, 1, ?)",
                photoDraft,
                uploadId
        );
        UUID otherDraft = insertFilter(
                createArtist(),
                "DRAFT",
                false
        );
        UUID deleted = insertFilter(
                artistId,
                "DRAFT",
                true
        );
        UUID published = insertFilter(
                artistId,
                "PUBLIC",
                false
        );
        UUID hidden = insertFilter(
                artistId,
                "PRIVATE",
                false
        );

        // When
        UUID result = UUID.fromString(createDraftId(artistId));

        // Then
        assertThat(List.of(
                photoDraft,
                otherDraft,
                deleted,
                published,
                hidden
        )).doesNotContain(result);
        assertThat(countDrafts(artistId)).isEqualTo(2L);
    }

    @Test
    @DisplayName("동시에 두 번 생성하면 한 건만 저장하고 같은 초안 ID를 반환한다")
    void createDraft_concurrentRequests_returnsOneDraft() throws Exception {
        // Given
        UUID artistId = createArtist();
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        CountDownLatch firstCanCommit = new CountDownLatch(1);
        CompletableFuture<Integer> firstBackendPid = new CompletableFuture<>();
        CompletableFuture<Integer> secondBackendPid = new CompletableFuture<>();

        // When & Then
        try (var executor = Executors.newFixedThreadPool(2)) {
            var firstRequest = executor.submit(() -> transaction.execute(status -> {
                MockHttpServletResponse response = requestDraft(artistId);
                firstBackendPid.complete(getBackendPid());
                boolean canCommit = assertDoesNotThrow(
                        () -> firstCanCommit.await(15, TimeUnit.SECONDS));
                assertThat(canCommit).isTrue();
                return response;
            }));
            try {
                int blocker = firstBackendPid.get(5, TimeUnit.SECONDS);
                var secondRequest = executor.submit(() -> transaction.execute(status -> {
                    secondBackendPid.complete(getBackendPid());
                    return requestDraft(artistId);
                }));
                int waiter = secondBackendPid.get(5, TimeUnit.SECONDS);
                await().atMost(Duration.ofSeconds(5)).until(() -> Boolean.TRUE.equals(
                        jdbcTemplate.queryForObject(
                                "SELECT ? = ANY(pg_blocking_pids(?))",
                                Boolean.class,
                                blocker,
                                waiter
                        )));

                firstCanCommit.countDown();
                MockHttpServletResponse first = firstRequest.get(5, TimeUnit.SECONDS);
                MockHttpServletResponse second = secondRequest.get(5, TimeUnit.SECONDS);
                assertThat(first.getStatus()).isEqualTo(HttpStatus.CREATED.value());
                assertThat(second.getStatus()).isEqualTo(HttpStatus.OK.value());
                String firstDraftId = JsonPath.read(first.getContentAsString(), "$.filterId");
                String secondDraftId = JsonPath.read(second.getContentAsString(), "$.filterId");
                assertThat(firstDraftId).isEqualTo(secondDraftId);
                assertThat(countDrafts(artistId)).isEqualTo(1L);
            } finally {
                firstCanCommit.countDown();
            }
        }
    }

    @Test
    @DisplayName("이용 가능한 작가는 본문 없이 자신의 빈 필터 초안을 생성한다")
    void createDraft_activeArtist_persistsEmptyDraft() throws Exception {
        // Given
        UUID artistId = createArtist();

        // When
        String response = createDraft(artistId)
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();

        // Then
        String filterId = JsonPath.read(response, "$.filterId");
        Map<String, Object> draft = jdbcTemplate.queryForMap(
                "SELECT artist_id, status, name, description FROM filters WHERE id = ?",
                UUID.fromString(filterId));
        assertThat(draft.get("artist_id")).isEqualTo(artistId);
        assertThat(draft.get("status")).isEqualTo("DRAFT");
        assertThat(draft.get("name")).isNull();
        assertThat(draft.get("description")).isNull();
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM filter_photos", Long.class))
                .isZero();
    }

    @Test
    @DisplayName("일반 회원의 필터 초안 생성은 거절되고 초안이 저장되지 않는다")
    void createDraft_regularUser_returnsForbiddenWithoutSaving() throws Exception {
        // Given
        UUID userId = createUser(jdbcTemplate);

        // When & Then
        createDraft(userId)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("FORBIDDEN"))
                .andExpect(jsonPath("$.message").value("작가만 필터 초안을 만들 수 있습니다."));
        assertNoDrafts();
    }

    @Test
    @DisplayName("정지된 작가의 필터 초안 생성은 거절되고 초안이 저장되지 않는다")
    void createDraft_suspendedArtist_returnsForbiddenWithoutSaving() throws Exception {
        // Given
        UUID artistId = createArtist();
        jdbcTemplate.update("UPDATE users SET status = 'BANNED' WHERE id = ?", artistId);

        // When & Then
        createDraft(artistId)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("FORBIDDEN"));
        assertNoDrafts();
    }

    @Test
    @DisplayName("탈퇴한 작가는 기존 토큰으로 필터 초안을 생성할 수 없다")
    void createDraft_withdrawnArtist_returnsUnauthorizedWithoutSaving() throws Exception {
        // Given
        UUID artistId = createArtist();
        jdbcTemplate.update("UPDATE users SET deleted_at = CURRENT_TIMESTAMP WHERE id = ?",
                artistId);

        // When & Then
        createDraft(artistId)
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));
        assertNoDrafts();
    }

    @Test
    @DisplayName("인증 없이 필터 초안을 생성할 수 없다")
    void createDraft_unauthenticated_returnsUnauthorizedWithoutSaving() throws Exception {
        // When & Then
        mockMvc.perform(post(PATH)).andExpect(status().isUnauthorized());
        assertNoDrafts();
    }

    @Test
    @DisplayName("OpenAPI에 필터 초안 생성의 인증과 본문 없는 요청, 응답 계약이 노출된다")
    void createDraft_openApi_exposesContract() throws Exception {
        // Given
        String operation = "$.paths['" + PATH + "'].post";

        // When & Then
        mockMvc.perform(get("/v3/api-docs/user-api"))
                .andExpect(status().isOk())
                .andExpect(jsonPath(operation + ".security[0].accessToken").exists())
                .andExpect(jsonPath(operation + ".requestBody").doesNotExist())
                .andExpect(jsonPath(operation + ".responses['201'].content['*/*'].schema['$ref']")
                        .value("#/components/schemas/FilterDraftResponse"))
                .andExpect(jsonPath(operation + ".responses['200'].content['*/*'].schema['$ref']")
                        .value("#/components/schemas/FilterDraftResponse"))
                .andExpect(jsonPath(operation + ".responses['401']").exists())
                .andExpect(jsonPath(operation + ".responses['403']").exists());
    }

    private UUID createArtist() {
        UUID userId = createUser(jdbcTemplate);
        jdbcTemplate.update("UPDATE users SET role = 'ARTIST' WHERE id = ?", userId);
        return userId;
    }

    private ResultActions createDraft(UUID userId) throws Exception {
        return mockMvc.perform(post(PATH).header(HttpHeaders.AUTHORIZATION, bearerToken(userId)));
    }

    private String createDraftId(UUID artistId) throws Exception {
        String response = createDraft(artistId).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(response, "$.filterId");
    }

    private MockHttpServletResponse requestDraft(UUID artistId) {
        return assertDoesNotThrow(() -> createDraft(artistId).andReturn().getResponse());
    }

    private Integer getBackendPid() {
        return jdbcTemplate.queryForObject("SELECT pg_backend_pid()", Integer.class);
    }

    private String bearerToken(UUID userId) {
        return "Bearer " + accessTokenProvider.issueForSession(userId, UUID.randomUUID()).value();
    }

    private UUID insertFilter(
            UUID artistId,
            String status,
            boolean deleted
    ) {
        return jdbcTemplate.queryForObject(
                """
                        INSERT INTO filters (artist_id, status, published_at, deleted_at)
                        VALUES (?, ?, CASE WHEN ? <> 'DRAFT' THEN CURRENT_TIMESTAMP END,
                            CASE WHEN ? THEN CURRENT_TIMESTAMP END)
                        RETURNING id
                        """,
                UUID.class,
                artistId,
                status,
                status,
                deleted
        );
    }

    private Long countDrafts(UUID artistId) {
        return jdbcTemplate.queryForObject(
                "SELECT count(*) FROM filters WHERE artist_id = ? AND status = 'DRAFT' AND deleted_at IS NULL",
                Long.class,
                artistId
        );
    }

    private void assertNoDrafts() {
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM filters", Long.class))
                .isZero();
    }
}
