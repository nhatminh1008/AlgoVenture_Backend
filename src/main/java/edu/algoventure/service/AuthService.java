package edu.algoventure.service;

import edu.algoventure.dto.response.CsrfTokenResponse;
import edu.algoventure.dto.response.HealthResponse;

import edu.algoventure.dto.request.LoginRequest;
import edu.algoventure.dto.request.UpdatePersonalProfileRequest;

import edu.algoventure.dto.response.AccountResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.util.Map;

import org.springframework.security.core.Authentication;
import org.springframework.security.web.csrf.CsrfToken;

public interface AuthService {
    HealthResponse health();

    CsrfTokenResponse csrf(CsrfToken token);

    AccountResponse login(LoginRequest request, HttpServletRequest httpRequest, HttpServletResponse httpResponse);

    AccountResponse me(Authentication authentication);

    AccountResponse profile(Authentication authentication);

    AccountResponse updateProfile(Authentication authentication, UpdatePersonalProfileRequest profile);
}
