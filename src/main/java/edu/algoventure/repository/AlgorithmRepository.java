package edu.algoventure.repository;

import edu.algoventure.enums.AlgorithmStatus;
import jakarta.persistence.LockModeType;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import edu.algoventure.model.Algorithm;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AlgorithmRepository extends JpaRepository<Algorithm, String> {
    Optional<Algorithm> findByIdAndStatus(String id, AlgorithmStatus status);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select algorithm from Algorithm algorithm where algorithm.id = :id")
    Optional<Algorithm> lockById(String id);

    long countByStatusNot(AlgorithmStatus status);

    List<Algorithm> findAllByStatusNotOrderByTopicIdAscNameAsc(AlgorithmStatus status);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    List<Algorithm> findAllByStatusNotOrderById(AlgorithmStatus status);

    @Query("select algorithm from Algorithm algorithm where algorithm.status <> :retired order by algorithm.id")
    List<Algorithm> findCurrent(AlgorithmStatus retired);

    @Query(value = "select revision from shared_cache_versions where domain='algorithms'", nativeQuery = true)
    long currentRevision();

    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("select algorithm from Algorithm algorithm where algorithm.id in :ids order by algorithm.id")
    List<Algorithm> lockForDelivery(List<String> ids);
}
