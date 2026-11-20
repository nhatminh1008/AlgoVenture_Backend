package edu.algoventure.service;

import edu.algoventure.dto.response.FeatureFlagResponse;
import edu.algoventure.cache.VersionedCache;
import edu.algoventure.exception.ResourceNotFoundException;
import edu.algoventure.model.FeatureToggle;
import edu.algoventure.repository.FeatureToggleRepository;

import java.util.List;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
@RequiredArgsConstructor
public class GameFeatures {
    private final FeatureToggleRepository features;
    private final VersionedCache cache;

    public List<FeatureFlagResponse> list() {
        return cache.list("features","flags",FeatureFlagResponse.class, () -> features.findAll().stream()
                .map(feature -> new FeatureFlagResponse(feature.getId(), feature.isEnabled()))
                .toList());
    }

    public boolean enabled(String id) {
        if (!cache.usable()) return features.findById(id).map(FeatureToggle::isEnabled).orElse(true);
        return list().stream().filter(flag -> flag.getId().equals(id)).findFirst().map(FeatureFlagResponse::isEnabled).orElse(true);
    }

    public void requireEnabled(String id) {
        if (!enabled(id)) throw new ResourceNotFoundException();
    }
}
