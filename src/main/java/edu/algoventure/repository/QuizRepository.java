package edu.algoventure.repository;

import edu.algoventure.enums.QuizStatus;
import edu.algoventure.model.Quiz;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface QuizRepository extends JpaRepository<Quiz, String> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<Quiz> findByIdAndClassId(String id, String classId);

    @EntityGraph(attributePaths = "recipientUserIds")
    List<Quiz> findAllByClassIdInOrderByCreatedAt(List<String> classIds);

    interface DeadlineRow {
        String getId();
        String getClassId();
        java.time.LocalDate getDue();
        java.time.LocalTime getDueTime();
        boolean getRecipientScoped();
        String getRecipientId();
    }

    @Query("""
            select q.id as id, q.classId as classId, q.due as due, q.dueTime as dueTime,
                   q.recipientScoped as recipientScoped, recipient as recipientId
            from Quiz q left join q.recipientUserIds recipient
            where q.classId in :classIds and q.due is not null and q.archivedAt is null
              and q.status = edu.algoventure.enums.QuizStatus.PUBLISHED
            """)
    List<DeadlineRow> findPublishedDeadlines(List<String> classIds);

    Optional<Quiz> findByPublishRequestId(UUID publishRequestId);

    Optional<Quiz> findByClassIdAndIdAndStatusNot(String classId, String id, QuizStatus status);

    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("""
            select quiz from Quiz quiz where quiz.id = :id
              and (quiz.recipientScoped = false or :userId member of quiz.recipientUserIds)
              and exists (
                select 1 from Enrollment enrollment where enrollment.classId = quiz.classId and enrollment.userId = :userId)
            """)
    Optional<Quiz> lockForSubmission(String id, String userId);

    @Query("""
            select quiz from Quiz quiz where quiz.id = :id
              and quiz.status <> edu.algoventure.enums.QuizStatus.DRAFT
              and (quiz.recipientScoped = false or :userId member of quiz.recipientUserIds)
            """)
    Optional<Quiz> findForRecipient(String id, String userId);

    @Query("""
            select quiz from Quiz quiz where quiz.classId = :classId
              and quiz.status <> edu.algoventure.enums.QuizStatus.DRAFT
              and (:archivedClass = true or (quiz.status = edu.algoventure.enums.QuizStatus.PUBLISHED
                and quiz.archivedAt is null))
              and (quiz.recipientScoped = false or :userId member of quiz.recipientUserIds)
            order by quiz.createdAt
            """)
    List<Quiz> findLearnerQuizzes(String classId, String userId, boolean archivedClass);

    boolean existsByClassId(String classId);
}
