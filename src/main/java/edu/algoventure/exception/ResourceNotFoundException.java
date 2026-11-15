package edu.algoventure.exception;

public final class ResourceNotFoundException extends ApplicationException {
    public ResourceNotFoundException() {
        super(ApplicationError.RESOURCE_NOT_FOUND, "Không tìm thấy dữ liệu trong phạm vi tài khoản của bạn.");
    }
}
