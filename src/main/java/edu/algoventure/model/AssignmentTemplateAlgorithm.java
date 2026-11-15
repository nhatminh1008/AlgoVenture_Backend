package edu.algoventure.model;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity @Table(name = "assignment_template_algorithms") @IdClass(AssignmentTemplateAlgorithmId.class)
@Getter @NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AssignmentTemplateAlgorithm {
  @Id @Column(name = "assignment_template_id", nullable = false, length = 36)
  private String assignmentTemplateId;
  @Id @Column(name = "algorithm_id", nullable = false, length = 50)
  private String algorithmId;
  @Column(name = "sort_order", nullable = false)
  private short sortOrder;
  @Column(name = "config_json", nullable = false, columnDefinition = "text")
  private String configJson;
  @Column(nullable = false)
  private boolean configured;
  @ManyToOne(fetch = FetchType.LAZY, optional = false)
  @JoinColumn(name = "assignment_template_id", insertable = false, updatable = false)
  private AssignmentTemplate assignmentTemplate;

  public AssignmentTemplateAlgorithm(AssignmentTemplate assignmentTemplate, String algorithmId, int order, String config, boolean configured) {
    this.assignmentTemplate = assignmentTemplate;
    this.assignmentTemplateId = assignmentTemplate.getId();
    this.algorithmId = algorithmId;
    update(order, config, configured);
  }

  public void update(int order, String config, boolean configured) {
    if (order < 1 || order > Short.MAX_VALUE) throw new IllegalArgumentException("Invalid lesson order");
    this.sortOrder = (short) order;
    this.configJson = config;
    this.configured = configured;
  }
}
