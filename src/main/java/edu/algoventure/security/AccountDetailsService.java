package edu.algoventure.security;

import edu.algoventure.repository.AccountRepository;

import java.util.Locale;

import org.springframework.security.core.userdetails.*;
import org.springframework.stereotype.Service;

/**
 * Adapts stored accounts to Spring Security authentication.
 */
@Service
public class AccountDetailsService implements UserDetailsService {
    private final AccountRepository accounts;

    public AccountDetailsService(AccountRepository accounts) {
        this.accounts = accounts;
    }

    @Override
    public UserDetails loadUserByUsername(String email) {
        var account = accounts.findByEmail(email.toLowerCase(Locale.ROOT))
                .orElseThrow(() -> new UsernameNotFoundException("Invalid credentials"));
        return User.withUsername(account.getEmail())
                .password(account.getPasswordHash())
                .authorities(account.getRole().authority())
                .disabled(!account.getStatus().allowsAuthentication())
                .build();
    }
}
