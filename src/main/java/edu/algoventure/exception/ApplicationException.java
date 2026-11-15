package edu.algoventure.exception;

public class ApplicationException extends RuntimeException {
    private final ApplicationError error;

    protected ApplicationException(ApplicationError error, String message) {
        super(message);
        this.error = error;
    }

    public ApplicationError getError() {
        return error;
    }

    public static ApplicationException validationFailed(String message) {
        return new ApplicationException(ApplicationError.VALIDATION_FAILED, message);
    }

    public static ApplicationException resourceConflict(String message) {
        return new ApplicationException(ApplicationError.RESOURCE_CONFLICT, message);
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
