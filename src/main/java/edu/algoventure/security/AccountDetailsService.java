package edu.algoventure.security;

import edu.algoventure.enums.UserStatus;
import edu.algoventure.exception.ResourceNotFoundException;
import edu.algoventure.service.AccountService;

import java.util.Locale;

import org.springframework.security.core.userdetails.*;
import org.springframework.stereotype.Service;

/**
 * Adapts stored accounts to Spring Security authentication.
 */
@Service
public class AccountDetailsService implements UserDetailsService {
    private final AccountService users;

    public AccountDetailsService(AccountService users) {
        this.users = users;
    }

    @Override
    public UserDetails loadUserByUsername(String email) {
        try {
            var account = users.byEmail(email);
            return User.withUsername(account.email())
                    .password(users.passwordHash(account.id()))
                    .roles(account.role().toUpperCase(Locale.ROOT))
                    .disabled(!account.status().equals(UserStatus.ACTIVE.value()))
                    .build();
        } catch (ResourceNotFoundException ex) {
            throw new UsernameNotFoundException("Invalid credentials");
        }
    }
}
