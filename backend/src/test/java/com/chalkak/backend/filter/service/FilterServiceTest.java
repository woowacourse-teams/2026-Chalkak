package com.chalkak.backend.filter.service;

import static com.chalkak.backend.post.support.AuthorPostFixtures.createUser;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.chalkak.backend.exception.ForbiddenException;
import com.chalkak.backend.support.DatabaseCleaner;
import com.chalkak.backend.support.IntegrationTestSupport;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

class FilterServiceTest extends IntegrationTestSupport {

    @Autowired
    private FilterService filterService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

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
    @DisplayName("수정 필드 없이 서비스를 호출해도 다른 작가의 필터는 거절한다")
    void updateDraft_emptyUpdateForOtherArtist_rejectsAccess() {
        // Given
        UUID ownerId = createArtist();
        UUID filterId = filterService.prepareDraft(ownerId).filterId();
        UUID otherArtistId = createArtist();

        // When & Then
        assertThatThrownBy(() -> filterService.updateDraft(
                filterId,
                otherArtistId,
                null,
                null,
                null
        )).isInstanceOf(ForbiddenException.class)
                .hasMessage("본인의 필터가 아닙니다.");
    }

    private UUID createArtist() {
        UUID userId = createUser(jdbcTemplate);
        jdbcTemplate.update("UPDATE users SET role = 'ARTIST' WHERE id = ?", userId);
        return userId;
    }
}
