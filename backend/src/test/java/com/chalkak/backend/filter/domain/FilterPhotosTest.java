package com.chalkak.backend.filter.domain;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.chalkak.backend.exception.BusinessException;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class FilterPhotosTest {

    @Test
    @DisplayName("요청 DTO를 거치지 않아도 사진이 6장이면 거절한다")
    void create_exceedsPhotoLimit_throwsException() {
        // Given
        List<UUID> uploadIds = IntStream.range(0, 6)
                .mapToObj(index -> new UUID(0, index + 1))
                .toList();

        // When & Then
        assertThatThrownBy(() -> new FilterPhotos(uploadIds))
                .isInstanceOf(BusinessException.class)
                .hasMessage("소개 사진은 5장까지 연결할 수 있습니다.");
    }
}
