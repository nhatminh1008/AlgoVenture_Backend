package edu.algoventure.repository;

import java.time.OffsetDateTime;
import java.util.List;

import edu.algoventure.model.Material;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface MaterialRepository extends JpaRepository<Material, String> {
    Optional<Material> findByIdAndClassId(String id, String classId);

    List<Metadata> findAllByClassIdOrderByUploadedAtDesc(String classId);

    long countByIdInAndClassId(List<String> ids, String classId);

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
