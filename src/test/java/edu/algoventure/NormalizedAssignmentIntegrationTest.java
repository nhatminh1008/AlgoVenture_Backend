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
  @Autowired ObjectMapper json;
  @Autowired EntityManager entities;
  @Autowired PersistenceFixture db;

  @Test void draftUpdateReusesKeysReordersRemovesAndRetainsCustomConfiguration() throws Exception {
    String owner=accounts.byEmail("instructor@algoventure.edu").id();
    String classroom=classrooms.save(owner,null,new SaveClassroomRequest("Normalized order", "", "sorting", ClassroomLevel.BASIC)).getId();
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
    assertEquals(3,db.scalar("SELECT count(*) FROM assignment_lessons WHERE assignment_id=?",Integer.class,created.getId()));
    assertEquals(0,db.scalar("SELECT count(*) FROM assignment_lessons WHERE assignment_id=? AND lesson_id='merge'",Integer.class,created.getId()));
    assertEquals(1,db.scalar("SELECT count(*) FROM assignment_lessons WHERE assignment_id=? AND configured",Integer.class,created.getId()));
    assertEquals(0,db.scalar("SELECT count(*) FROM information_schema.columns WHERE table_schema=current_schema() AND table_name='assignments' AND column_name IN ('lesson_ids','lesson_configs')",Integer.class));
  }

  @Test void explicitlyConfiguredEmptyObjectRemainsDifferentFromMissingConfiguration() throws Exception {
    String owner=accounts.byEmail("instructor@algoventure.edu").id();
    String classroom=classrooms.save(owner,null,new SaveClassroomRequest("Config presence", "", "sorting", ClassroomLevel.BASIC)).getId();
    String id=UUID.randomUUID().toString();
    repository.saveAndFlush(new Assignment(id,classroom,"Imported","",AssignmentStatus.DRAFT,null,
        "[\"bubble\",\"selection\"]","{\"bubble\":{}}"));
    entities.clear();
    var stored=repository.findById(id).orElseThrow();
    assertEquals(json.readTree("{\"bubble\":{}}"),json.readTree(stored.getLessonConfigs()));
    assertEquals(1,db.scalar("SELECT count(*) FROM assignment_lessons WHERE assignment_id=? AND configured",Integer.class,id));
  }
}
