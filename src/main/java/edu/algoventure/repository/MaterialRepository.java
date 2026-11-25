package edu.algoventure.repository;

import java.time.OffsetDateTime;
import java.util.List;

import edu.algoventure.model.Material;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface MaterialRepository extends JpaRepository<Material, String> {
    Optional<Material> findByIdAndClassId(String id, String classId);

    long countByClassIdAndIdIn(String classId, List<String> ids);

    List<Metadata> findAllByClassIdOrderByUploadedAtDesc(String classId);

    interface Metadata {
        String getId();

        String getClassId();

        String getTitle();

        String getDescription();

        String getFilename();

        long getSize();

        String getType();

        OffsetDateTime getUploadedAt();
    }
}
