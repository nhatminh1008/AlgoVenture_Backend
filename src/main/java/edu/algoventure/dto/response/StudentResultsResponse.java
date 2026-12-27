package edu.algoventure.dto.response;

import java.util.List;

public record StudentResultsResponse(List<ClassroomResponse> classes, List<StudentProgressResponse> students) {}
