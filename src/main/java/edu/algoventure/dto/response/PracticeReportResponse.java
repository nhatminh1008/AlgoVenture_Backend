package edu.algoventure.dto.response;

import java.util.List;

import lombok.Value;

@Value
public class PracticeReportResponse {
    List<PracticeReportStudentResponse> students;
    String knowledgeComponent;
    String estimateStatus;
}
