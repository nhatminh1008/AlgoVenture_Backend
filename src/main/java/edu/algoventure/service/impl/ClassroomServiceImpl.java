package edu.algoventure.service.impl;

import edu.algoventure.dto.request.SaveClassroomRequest;
import edu.algoventure.enums.UserRole;
import edu.algoventure.enums.UserStatus;
import edu.algoventure.dto.response.ClassroomResponse;
import edu.algoventure.exception.ApplicationException;
import edu.algoventure.exception.ResourceNotFoundException;
import edu.algoventure.model.Classroom;
import edu.algoventure.repository.AccountRepository;
import edu.algoventure.repository.ClassroomRepository;
import edu.algoventure.service.AuditService;
import edu.algoventure.service.ClassroomService;
import edu.algoventure.service.ClassroomJoinCodeService;
import edu.algoventure.service.PortalService;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Locale;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional
public class ClassroomServiceImpl implements ClassroomService {
    private final ClassroomRepository classrooms;
    private final ClassroomJoinCodeService joinCodes;
    private final AccountRepository accounts;
    private final PortalService portal;
    private final AuditService auditService;
    private final org.springframework.beans.factory.ObjectProvider<edu.algoventure.service.ClassroomOperations> operations;

    @Override
    public ClassroomResponse save(String owner, String classId, SaveClassroomRequest request) {
        if (classId == null) requireActiveInstructor(owner);
        Classroom existing = classId == null ? null : classrooms.findFirstByIdAndInstructorId(classId, owner)
                .orElseThrow(ResourceNotFoundException::new);
        return saveClassroom(owner, existing, request);
    }

    @Override
    public void archive(String owner, String classId) {
        var classroom = classrooms.lockForUpdate(classId)
                .filter(value -> value.getInstructorId().equals(owner)).orElseThrow(ResourceNotFoundException::new);
        if (classroom.getArchivedAt() != null) return;
        operations.getObject().requireSettled(classId);
        archiveWithJoinCodes(classroom);
        auditService.log(owner, "classroom.archive");
    }

    @Override
    public ClassroomResponse setLocked(String admin, String classId, boolean locked) {
        var classroom = classrooms.lockForUpdate(classId).orElseThrow(ResourceNotFoundException::new);
        if (locked != (classroom.getLockedAt() != null)) {
            classroom.setLocked(locked);
            classrooms.flush();
            auditService.log(admin, locked ? "classroom.lock" : "classroom.unlock");
        }
        return portal.classroom(classroom);
    }

    private ClassroomResponse saveClassroom(String owner, Classroom existing, SaveClassroomRequest request) {
        if (existing != null) ensureActive(existing);
        String name = request.getName().trim();
        String key = name.toLowerCase(Locale.ROOT);
        String description = request.getDescription().trim();
        Classroom classroom;
        if (existing == null) {
            String id = portal.id();
            classroom = classrooms.save(new Classroom(id, owner, name, key, description,
                    request.getLevel()));
        } else {
            existing.update(name, key, description, request.getLevel());
            classroom = existing;
        }
        classrooms.flush();
        auditService.log(owner, "classroom.save");
        return portal.classroom(classroom);
    }

    private void archiveWithJoinCodes(Classroom classroom) {
        var now = OffsetDateTime.now(ZoneOffset.UTC);
        classroom.archive(now);
        joinCodes.expire(classroom.getId(), now);
    }

    private void requireActiveInstructor(String id) {
        // A shared account lock permits the audit foreign-key check while serializing role/status changes.
        if (accounts.lockByIdWithRoleAndStatus(id, UserRole.INSTRUCTOR, UserStatus.ACTIVE).isPresent()) return;
        if (!accounts.existsById(id)) throw new ResourceNotFoundException();
        throw ApplicationException.validationFailed("Chọn Instructor đang hoạt động.");
    }

    private void ensureActive(Classroom classroom) {
        if (classroom.getLockedAt() != null) throw ApplicationException.classroomLocked();
        if (classroom.getArchivedAt() != null) throw ApplicationException.resourceConflict("Lớp học đã lưu trữ.");
    }
}
