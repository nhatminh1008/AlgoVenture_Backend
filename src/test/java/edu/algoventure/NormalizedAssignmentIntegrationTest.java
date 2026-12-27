package edu.algoventure;

import static org.junit.jupiter.api.Assertions.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import edu.algoventure.dto.request.*;
import edu.algoventure.enums.*;
import edu.algoventure.model.Assignment;
import edu.algoventure.repository.AssignmentRepository;
import edu.algoventure.service.*;
import jakarta.persistence.EntityManager;
import java.util.*;
import org.hibernate.Hibernate;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest @ActiveProfiles("test") @Transactional @Import(PersistenceFixture.class)
class NormalizedAssignmentIntegrationTest {
  @Autowired AssignmentService assignments;
  @Autowired AssignmentRepository repository;
  @Autowired ClassroomService classrooms;
  @Autowired AccountService accounts;
  @Autowired PortalService portal;
  @Autowired ObjectMapper json;
  @Autowired EntityManager entities;
  @Autowired PersistenceFixture db;

  @Test void learnerAssignmentReturnsTheRecipientCountWithoutLoadingOtherLearners() {
    String owner = accounts.idByEmail("instructor@algoventure.edu");
    String classroom = classrooms.save(owner, null,
        new SaveClassroomRequest("Recipient count", "", ClassroomLevel.BASIC)).getId();
    var learners = List.of(UUID.randomUUID().toString(), UUID.randomUUID().toString());
    for (String id : learners) {
      accounts.create(id, id + "@example.test", "Learner", "fixture", UserRole.LEARNER, UserStatus.ACTIVE);
      db.update("INSERT INTO enrollments(id, class_id, user_id) VALUES (?, ?, ?)",
          UUID.randomUUID().toString(), classroom, id);
    }
    var saved = assignments.save(owner, null, new SaveAssignmentRequest(classroom, "Assignment", "",
        AssignmentStatus.ACTIVE, java.time.LocalDate.now().plusDays(2), List.of("bubble")));
    entities.flush();
    entities.clear();

    var response = portal.learnerAssignment(learners.getFirst(), saved.getId(), "bubble");
    assertEquals(2, response.getRecipientCount());
    assertEquals(saved.getLessonIds(), response.getLessonIds());
    assertFalse(Hibernate.isInitialized(entities.find(Assignment.class, saved.getId()).getRecipientUserIds()));
  }

  @Test void assignmentsSortByTheTemplateTitleVisibleToTheInstructorAndRecipient() {
    String owner = accounts.idByEmail("instructor@algoventure.edu");
    String classroom = classrooms.save(owner, null,
        new SaveClassroomRequest("Assignment title order", "", ClassroomLevel.BASIC)).getId();
    String learner = UUID.randomUUID().toString();
    accounts.create(learner, "title-order@example.test", "Learner", "fixture", UserRole.LEARNER, UserStatus.ACTIVE);
    db.update("INSERT INTO enrollments(id, class_id, user_id) VALUES (?, ?, ?)",
        UUID.randomUUID().toString(), classroom, learner);
    for (String title : List.of("Alpha", "Beta")) {
      assignments.save(owner, null, new SaveAssignmentRequest(classroom, title, "", AssignmentStatus.ACTIVE,
          java.time.LocalDate.now().plusDays(2), List.of("bubble")));
    }
    // A historical template rename can leave the original assignment title in place.
    db.update("UPDATE assignment_templates SET title='Zulu' WHERE instructor_id=? AND title='Alpha'", owner);
    entities.clear();
    var expected = List.of("Beta", "Zulu");
    assertEquals(expected, repository.findClassAssignments(List.of(classroom)).stream().map(Assignment::getTitle).toList());
    assertEquals(expected, repository.findStudentAssignments(classroom, learner, true).stream().map(Assignment::getTitle).toList());
    assertEquals(expected, repository.findStudentAssignments(classroom, learner, false).stream().map(Assignment::getTitle).toList());
  }

  @Test void draftUpdateReusesKeysReordersRemovesAndRetainsCustomConfiguration() throws Exception {
    String owner=accounts.byEmail("instructor@algoventure.edu").id();
    String classroom=classrooms.save(owner,null,new SaveClassroomRequest("Normalized order", "", ClassroomLevel.BASIC)).getId();
    var custom=new AssignmentLessonConfigRequest(120,GameDifficulty.MEDIUM,List.of(4,2,3,1));
    var created=assignments.save(owner,null,new SaveAssignmentRequest(classroom,"Draft","",AssignmentStatus.DRAFT,null,
        List.of("bubble","selection","merge"),Map.of("bubble",custom)));
    entities.flush(); entities.clear();
    var changed=assignments.save(owner,created.getId(),new SaveAssignmentRequest(classroom,"Updated","",AssignmentStatus.DRAFT,null,
        List.of("selection","bubble","insertion"),Map.of("bubble",custom)));
    entities.flush(); entities.clear();
    var stored=repository.findById(created.getId()).orElseThrow();
    assertEquals(List.of("selection","bubble","insertion"),json.readValue(stored.getLessonIds(),List.class));
    assertEquals(changed.getLessonIds(),json.readValue(stored.getLessonIds(),List.class));
    assertEquals(json.valueToTree(Map.of("bubble",custom)),json.readTree(stored.getLessonConfigs()));
    assertEquals(3,db.scalar("SELECT count(*) FROM assignment_template_algorithms WHERE assignment_template_id=?",Integer.class,created.getAssignmentTemplateId()));
    assertEquals(0,db.scalar("SELECT count(*) FROM assignment_template_algorithms WHERE assignment_template_id=? AND algorithm_id='merge'",Integer.class,created.getAssignmentTemplateId()));
    assertEquals(1,db.scalar("SELECT count(*) FROM assignment_template_algorithms WHERE assignment_template_id=? AND configured",Integer.class,created.getAssignmentTemplateId()));
    assertEquals(0,db.scalar("SELECT count(*) FROM information_schema.columns WHERE table_schema=current_schema() AND table_name='assignments' AND column_name IN ('lesson_ids','lesson_configs')",Integer.class));
  }

  @Test void explicitlyConfiguredEmptyObjectRemainsDifferentFromMissingConfiguration() throws Exception {
    String owner=accounts.byEmail("instructor@algoventure.edu").id();
    String classroom=classrooms.save(owner,null,new SaveClassroomRequest("Config presence", "", ClassroomLevel.BASIC)).getId();
    String id=UUID.randomUUID().toString();
    var template = new edu.algoventure.model.AssignmentTemplate(id, owner, "Imported", "", "[\"bubble\",\"selection\"]", "{\"bubble\":{}}");
    entities.persist(template);
    repository.saveAndFlush(new Assignment(id, classroom, template, AssignmentStatus.DRAFT, null, List.of(), null));
    entities.clear();
    var stored=repository.findById(id).orElseThrow();
    assertEquals(json.readTree("{\"bubble\":{}}"),json.readTree(stored.getLessonConfigs()));
    assertEquals(1,db.scalar("SELECT count(*) FROM assignment_template_algorithms WHERE assignment_template_id=? AND configured",Integer.class,id));
  }
}
