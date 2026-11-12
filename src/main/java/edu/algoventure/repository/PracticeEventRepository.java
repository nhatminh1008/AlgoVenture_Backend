package edu.algoventure.repository;

import edu.algoventure.model.PracticeEvent;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PracticeEventRepository extends JpaRepository<PracticeEvent, String> {
  Optional<PracticeEvent> findByUserIdAndClientId(String userId, String clientId);
  List<PracticeEvent> findTop50ByUserIdOrderByCompletedAtDescIdDesc(String userId);
}
