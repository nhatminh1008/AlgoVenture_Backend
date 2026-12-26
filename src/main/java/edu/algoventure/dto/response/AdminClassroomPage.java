package edu.algoventure.dto.response;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.util.List;

public record AdminClassroomPage(List<Item> items, int page, int pages, long total) {
    public record Item(@JsonUnwrapped ClassroomResponse classroom, String instructorName) {}
}
