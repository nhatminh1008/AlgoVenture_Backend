package edu.algoventure.exception;

import edu.algoventure.enums.UserStatus;

public class AccountStatusException extends ApplicationException {
  public AccountStatusException(UserStatus status) {
    super(ApplicationError.ACCESS_DENIED, switch (status) {
      case DEACTIVATED -> "Tài khoản đã bị khóa.";
      case SUSPENDED -> "Tài khoản đang bị tạm khóa.";
      case PENDING -> "Tài khoản chưa được kích hoạt.";
      case ACTIVE -> "Tài khoản không thể đăng nhập.";
    });
  }
}
