package edu.algoventure.service;

import edu.algoventure.dto.request.LoginRequest;
import edu.algoventure.dto.request.UpdatePersonalProfileRequest;

import edu.algoventure.dto.response.AccountResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.security.core.Authentication;

public interface AuthService {
    AccountResponse login(LoginRequest request, HttpServletRequest httpRequest, HttpServletResponse httpResponse);

    AccountResponse me(Authentication authentication);

    AccountResponse profile(Authentication authentication);

    AccountResponse updateProfile(Authentication authentication, UpdatePersonalProfileRequest profile);
}
