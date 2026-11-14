package edu.algoventure.exception;

import edu.algoventure.enums.UserStatus;

public class AccountStatusException extends ApplicationException {
    public static final String DEACTIVATED_CODE = "ACCOUNT_DEACTIVATED";
    public static final String DEACTIVATED_MESSAGE = "Tài khoản của bạn đã bị vô hiệu hóa, vui lòng liên hệ Instructor.";

    public static final String SUSPENDED_CODE = "ACCOUNT_SUSPENDED";
    public static final String SUSPENDED_MESSAGE = "Tài khoản của bạn đã bị tạm khóa, vui lòng liên hệ Instructor.";

    private final UserStatus status;

    public AccountStatusException(UserStatus status) {
        super(ApplicationError.ACCESS_DENIED, switch (status) {
            case DEACTIVATED -> DEACTIVATED_MESSAGE;
            case SUSPENDED -> SUSPENDED_MESSAGE;
            case ACTIVE -> "Tài khoản không thể đăng nhập.";
        });
        this.status = status;
    }

    public String getCode() {
        return switch (status) {
            case DEACTIVATED -> DEACTIVATED_CODE;
            case SUSPENDED -> SUSPENDED_CODE;
            case ACTIVE -> null;
        };
    }
}
