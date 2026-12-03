package com.chalkak.backend.filter.service;

import java.util.UUID;

public record FilterDraftResult(UUID filterId, boolean created) {
}
