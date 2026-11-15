package edu.algoventure.dto.response;

import lombok.Value;

@Value
public class MaterialResponse {
    String id;
    String classId;
    String title;
    String description;
    String filename;
    long size;
    String type;
    String uploadedAt;
}
