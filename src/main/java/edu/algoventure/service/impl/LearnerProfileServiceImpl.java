package edu.algoventure.service.impl;

import edu.algoventure.exception.ResourceNotFoundException;
import edu.algoventure.repository.AccountRepository;
import edu.algoventure.service.LearnerProfileService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class LearnerProfileServiceImpl implements LearnerProfileService {
    private final AccountRepository accounts;

    @Override
    @Transactional
    public void ensureProfile(String userId, String accountName) {
        var account = accounts.lockById(userId).orElseThrow(ResourceNotFoundException::new);
        if (account.getGameId() == null) {
            String displayName = accountName.substring(0, Math.min(24, accountName.length()));
            accounts.initializeGameProfile(userId, displayName);
        }
    }
}
