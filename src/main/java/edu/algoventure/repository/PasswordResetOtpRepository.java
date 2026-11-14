package edu.algoventure.repository;

import edu.algoventure.model.PasswordResetOtp;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PasswordResetOtpRepository extends JpaRepository<PasswordResetOtp, String> {
}
