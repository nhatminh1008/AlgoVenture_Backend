package edu.algoventure.model;

import java.io.Serializable;

import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;

@NoArgsConstructor @AllArgsConstructor @EqualsAndHashCode
public class AssignmentTemplateAlgorithmId implements Serializable {
  private String assignmentTemplateId;
  private String algorithmId;
}
