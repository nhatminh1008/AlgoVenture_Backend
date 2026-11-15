package edu.algoventure.service;

import edu.algoventure.dto.response.FeatureFlagResponse;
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

    public List<FeatureFlagResponse> list() {
        return features.findAll().stream()
                .map(feature -> new FeatureFlagResponse(feature.getId(), feature.isEnabled()))
                .toList();
    }

    public boolean enabled(String id) {
        return features.findById(id).map(FeatureToggle::isEnabled).orElse(true);
    }

    public void requireEnabled(String id) {
        if (!enabled(id)) throw new ResourceNotFoundException();
    }
}
