package edu.algoventure.service;
import edu.algoventure.model.BubbleTrace;
import edu.algoventure.repository.JdbcValues;

import edu.algoventure.exception.ApiException;
import edu.algoventure.repository.InstructorRepository;
import edu.algoventure.repository.UserRepository;
import edu.algoventure.persistence.entity.MaterialEntity;
import edu.algoventure.persistence.repository.MaterialJpaRepository;

import edu.algoventure.service.PortalService;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.springframework.http.*;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import static edu.algoventure.dto.PortalDtos.*;
import static edu.algoventure.dto.AdminDtos.PersonalProfile;

@org.springframework.stereotype.Service
@Transactional
public class InstructorServiceImpl implements InstructorService {
  private final InstructorRepository repository;
  private final PortalService store;

  private final UserRepository users;
  private final MaterialJpaRepository materials;

  public InstructorServiceImpl(PortalService store, UserRepository users, InstructorRepository repository, MaterialJpaRepository materials) { this.repository = repository;
    this.store = store;
    this.users = users;
    this.materials = materials;
  }

  public String owner(Authentication a) {
    return users.byEmail(a.getName()).id();
  }

  public Object updateMyProfile(Authentication a, PersonalProfile profile) {
    String id = owner(a);
    var updated = users.updatePersonal(id, profile.email(), profile.name());
    store.audit(id, "instructor.profile.update");
    return updated;
  }

  @Transactional(readOnly = true)
  public Map<String, Object> state(Authentication a) {
    return store.state(owner(a));
  }

  @Transactional(readOnly = true)
  public Object curriculum() {
    return store.catalog().topics;
  }

  @Transactional(readOnly = true)
  public Object practice(Authentication a, String id) {
    store.ownedClass(id,owner(a));
    var assignmentIds=new HashSet<>(repository.findPractice((r,n)->r.getString(1),id));
    var students=repository.findPractice2((r,n)->store.map("userId",r.getString(1),"name",r.getString(2)),id);
    for(var student:students) {
      int minigames=0,supplementary=0,observations=0,correct=0;
      var attempts=repository.findPractice3(student.get("userId"));
      for(var attempt:attempts) {
        var metadata=(Map<?,?>)store.decode((String)attempt.get("metadata"));
        // Only evidence explicitly attached to this class; free practice remains private here.
        if(!"classroom".equals(metadata.get("source")) || !assignmentIds.contains(metadata.get("assignmentId"))) continue;
        if("supplementary".equals(metadata.get("activity"))) supplementary++; else minigames++;
          if (!"bubble-v1".equals(metadata.get("engineVersion"))) continue;
        for(var row:repository.findPractice4(student.get("userId"),attempt.get("client_attempt_id"))) {
          var evaluation=(Map<?,?>)store.decode((String)row.get("evaluation"));
          if(Boolean.TRUE.equals(evaluation.get("firstResponse"))) { observations++; if(Boolean.TRUE.equals(evaluation.get("correct"))) correct++; }
        }
      }
      student.putAll(store.map("minigameAttempts",minigames,"supplementaryAttempts",supplementary,"observations",observations,"correctFirstResponses",correct));
    }
    return store.map("students",students,"knowledgeComponent",BubbleTrace.KNOWLEDGE_COMPONENT,"estimateStatus","not_available");
  }

  
  
  public Object createClass(Authentication a,   Classroom v) {
    return store.saveClass(owner(a), null, v);
  }

  
  public Object updateClass(Authentication a,  String id,   Classroom v) {
    return store.saveClass(owner(a), id, v);
  }

  
  
  public Object createAssignment(Authentication a,   Assignment v) {
    return store.saveAssignment(owner(a), null, v);
  }

  
  public Object updateAssignment(
      Authentication a,  String id,   Assignment v) {
    return store.saveAssignment(owner(a), id, v);
  }

  
  
  public Object createQuiz(Authentication a,   Quiz v) {
    return store.saveQuiz(owner(a), null, v);
  }

  
  public Object updateQuiz(Authentication a,  String id,   Quiz v) {
    return store.saveQuiz(owner(a), id, v);
  }

  
  
  public void deleteQuiz(Authentication a,  String id) {
    store.removeQuiz(owner(a), id);
  }

  public Map<String, Object> material(java.sql.ResultSet r) throws java.sql.SQLException {
    return store.map(
        "id",
        r.getString("id"),
        "classId",
        r.getString("class_id"),
        "title",
        r.getString("title"),
        "description",
        r.getString("description"),
        "filename",
        r.getString("filename"),
        "size",
        r.getLong("size"),
        "type",
        r.getString("type"),
        "uploadedAt",
        JdbcValues.timestamp(r, "uploaded_at"));
  }

  @Transactional(readOnly = true)
  public Object materials(Authentication a,  String cid) {
    store.ownedClass(cid, owner(a));
    return repository.findMaterials(
            (r, n) -> material(r),
            cid);
  }

  public static final Map<String, String> TYPES =
      Map.of(
          "pdf",
          "application/pdf",
          "txt",
          "text/plain",
          "docx",
          "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
          "pptx",
          "application/vnd.openxmlformats-officedocument.presentationml.presentation");

  
  
  public Object upload(
      Authentication a,
       String cid,
       MultipartFile file,
       String title,
       String description)
      throws IOException {
    String owner = owner(a);
    store.ownedClass(cid, owner);
    String filename = Objects.toString(file.getOriginalFilename(), "").replace('\\', '/');
    filename = filename.substring(filename.lastIndexOf('/') + 1);
    String extension = filename.substring(filename.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
    if (!TYPES.containsKey(extension)
        || file.isEmpty()
        || file.getSize() > 10 * 1024 * 1024
        || filename.length() > 255
        || filename.chars().anyMatch(Character::isISOControl))
      throw ApiException.bad("Tệp không hợp lệ. Hỗ trợ PDF, DOCX, PPTX, TXT tối đa 10 MB.");
    if (title.isBlank() || title.trim().length() > 120 || description.length() > 500)
      throw ApiException.bad("Tên tài liệu tối đa 120 ký tự, mô tả tối đa 500 ký tự.");
    String id = store.id();
    materials.saveAndFlush(new MaterialEntity(
        id, cid, title.trim(), description.trim(), filename, file.getSize(), TYPES.get(extension), file.getBytes()));
    store.audit(owner, "material.upload");
    return repository.findUpload( (r, n) -> material(r), id)
        .getFirst();
  }

  @Transactional(readOnly = true)
  public ResponseEntity<byte[]> download(
      Authentication a,  String cid,  String id) {
    store.ownedClass(cid, owner(a));
    return repository.findDownload(
            (r, n) ->
                ResponseEntity.ok()
                    .header(
                        HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment()
                            .filename(r.getString("filename"), StandardCharsets.UTF_8)
                            .build()
                            .toString())
                    .header("X-Content-Type-Options", "nosniff")
                    .contentType(MediaType.APPLICATION_OCTET_STREAM)
                    .body(r.getBytes("content")),
            id,
            cid)
        .stream()
        .findFirst()
        .orElseThrow(ApiException::missing);
  }

  
  
  public void deleteMaterial(Authentication a,  String cid,  String id) {
    String owner = owner(a);
    store.ownedClass(cid, owner);
    if (repository.findDeleteMaterial( Integer.class, id)
        > 0) throw ApiException.bad("Tài liệu đang được sử dụng bởi bộ câu hỏi.");
    materials.delete(materials.findByIdAndClassId(id, cid).orElseThrow(ApiException::missing));
    materials.flush();
    store.audit(owner, "material.delete");
  }
}
