package edu.algoventure.dto.response;

import java.util.List;

public record AdminUserPage(List<AccountResponse> items, int page, int size, long total, int totalPages) {}
