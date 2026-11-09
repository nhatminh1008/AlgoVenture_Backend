package edu.algoventure.persistence.repository;
import edu.algoventure.persistence.entity.ClassroomEntity;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
public interface ClassroomJpaRepository extends JpaRepository<ClassroomEntity,String> { Optional<ClassroomEntity> findByInviteCode(String inviteCode); }
