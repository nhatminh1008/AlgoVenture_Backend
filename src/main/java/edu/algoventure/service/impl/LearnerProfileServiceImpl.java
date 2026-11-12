package edu.algoventure.service.impl;

import edu.algoventure.exception.ResourceNotFoundException;
import edu.algoventure.model.LearnerProfile;
import edu.algoventure.repository.AccountRepository;
import edu.algoventure.repository.LearnerProfileRepository;
import edu.algoventure.service.LearnerProfileService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class LearnerProfileServiceImpl implements LearnerProfileService {
  private final AccountRepository accounts;
  private final LearnerProfileRepository profiles;

  @Override
  @Transactional
  public void ensureProfile(String userId, String accountName) {
    accounts.lockById(userId).orElseThrow(ResourceNotFoundException::new);
    if (!profiles.existsById(userId)) {
      String displayName = accountName.substring(0, Math.min(24, accountName.length()));
      profiles.saveAndFlush(new LearnerProfile(userId, displayName));
    }
  }
}
