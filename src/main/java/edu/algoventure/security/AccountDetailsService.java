package edu.algoventure.security;

import edu.algoventure.exception.ApiException;
import edu.algoventure.model.UserStatus;
import edu.algoventure.repository.UserRepository;
import java.util.Locale;
import org.springframework.security.core.userdetails.*;
import org.springframework.stereotype.Service;

/** Adapts stored accounts to Spring Security authentication. */
@Service
public class AccountDetailsService implements UserDetailsService {
  private final UserRepository users;
  public AccountDetailsService(UserRepository users) { this.users=users; }

  @Override
  public UserDetails loadUserByUsername(String email) {
    try {
      var account = users.byEmail(email);
      return User.withUsername(account.email())
          .password(users.passwordHash(account.id()))
          .roles(account.role().toUpperCase(Locale.ROOT))
          .disabled(!account.status().equals(UserStatus.ACTIVE.value()))
          .build();
    } catch (ApiException ex) {
      throw new UsernameNotFoundException("Invalid credentials");
    }
  }
}
