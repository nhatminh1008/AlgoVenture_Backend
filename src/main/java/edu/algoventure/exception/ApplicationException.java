package edu.algoventure.exception;

import java.util.Map;

public class ApplicationException extends RuntimeException {
    private final ApplicationError error;
    private final Map<String, String> fields;

    protected ApplicationException(ApplicationError error, String message) {
        this(error, message, null);
    }

    private ApplicationException(ApplicationError error, String message, Map<String, String> fields) {
        super(message);
        this.error = error;
        this.fields = fields;
    }

    public ApplicationError getError() {
        return error;
    }

    public static ApplicationException validationFailed(String message) {
        return new ApplicationException(ApplicationError.VALIDATION_FAILED, message);
    }

    public static ApplicationException validationFailed(String message, Map<String, String> fields) {
        return new ApplicationException(ApplicationError.VALIDATION_FAILED, message, fields);
    }

    public Map<String, String> getFields() {
        return fields;
    }

    public static ApplicationException resourceConflict(String message) {
        return new ApplicationException(ApplicationError.RESOURCE_CONFLICT, message);
    }

    public static ApplicationException classroomLocked() {
        return new ApplicationException(ApplicationError.CLASSROOM_LOCKED, "Lớp học đang tạm khóa để xử lý sự cố. Vui lòng thử lại sau.");
    }

    public static ApplicationException algorithmMaintenance() {
        return new ApplicationException(ApplicationError.ALGORITHM_MAINTENANCE,
                "Thuật toán đang được bảo trì. Hãy tiếp tục trên thiết bị này khi bảo trì kết thúc.");
    }

    public static ApplicationException sceneChanged() {
        return new ApplicationException(ApplicationError.CHALLENGE_VERSION_CHANGED,
                "Lượt cũ không tương thích với màn mới. Hệ thống giữ dữ liệu để xác minh.");
    }

    public static ApplicationException sceneUpdateRequired() {
        return new ApplicationException(ApplicationError.SCENE_UPDATE_REQUIRED,
                "Hãy cập nhật ứng dụng để sử dụng màn chơi mới.");
    }

    public static ApplicationException challengeUnavailable(String message) {
        return new ApplicationException(ApplicationError.CHALLENGE_UNAVAILABLE, message);
    }

    public static ApplicationException authenticationFailed(String message) {
        return new ApplicationException(ApplicationError.AUTHENTICATION_FAILED, message);
    }

    public static ApplicationException accessDenied(String message) {
        return new ApplicationException(ApplicationError.ACCESS_DENIED, message);
    }

    public static ApplicationException rateLimited(String message) {
        return new ApplicationException(ApplicationError.RATE_LIMITED, message);
    }

    public static ApplicationException serviceUnavailable(String message) {
        return new ApplicationException(ApplicationError.SERVICE_UNAVAILABLE, message);
    }
}
