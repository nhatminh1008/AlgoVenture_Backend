package edu.algoventure.exception;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

public class ApiException extends RuntimeException {
  public final HttpStatus status;

  public ApiException(HttpStatus status, String message) {
    super(message);
    this.status = status;
  }

  public static ApiException bad(String message) {
    return new ApiException(HttpStatus.BAD_REQUEST, message);
  }

  public static ApiException missing() {
    return new ApiException(
        HttpStatus.NOT_FOUND, "Không tìm thấy dữ liệu trong phạm vi tài khoản của bạn.");
  }
}

