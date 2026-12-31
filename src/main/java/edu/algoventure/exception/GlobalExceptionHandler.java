package edu.algoventure.exception;

import edu.algoventure.dto.response.ApiErrorResponse;
import edu.algoventure.dto.response.MaintenanceState;
import org.springframework.http.CacheControl;

import java.util.LinkedHashMap;
import java.util.Map;

import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.ServletRequestBindingException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@RestControllerAdvice
public class GlobalExceptionHandler {
    @ExceptionHandler(MaintenanceException.class)
    public ResponseEntity<MaintenanceFailure> maintenance(MaintenanceException exception) {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).cacheControl(CacheControl.noStore())
                .body(new MaintenanceFailure(exception.getMessage(), "MAINTENANCE", exception.getMaintenance()));
    }

    public record MaintenanceFailure(String message, String code, MaintenanceState maintenance) {}

    @ExceptionHandler(ApplicationException.class)
    public ResponseEntity<ApiErrorResponse> handleApplicationException(ApplicationException exception) {
        HttpStatus status = switch (exception.getError()) {
            case VALIDATION_FAILED -> HttpStatus.BAD_REQUEST;
            case RESOURCE_NOT_FOUND -> HttpStatus.NOT_FOUND;
            case RESOURCE_CONFLICT, CLASSROOM_LOCKED, CHALLENGE_UNAVAILABLE,
                 ALGORITHM_MAINTENANCE, CHALLENGE_VERSION_CHANGED, SCENE_UPDATE_REQUIRED -> HttpStatus.CONFLICT;
            case AUTHENTICATION_FAILED -> HttpStatus.UNAUTHORIZED;
            case ACCESS_DENIED -> HttpStatus.FORBIDDEN;
            case RATE_LIMITED -> HttpStatus.TOO_MANY_REQUESTS;
            case SERVICE_UNAVAILABLE -> HttpStatus.SERVICE_UNAVAILABLE;
        };
        String code = switch (exception.getError()) {
            case CLASSROOM_LOCKED, CHALLENGE_UNAVAILABLE, ALGORITHM_MAINTENANCE,
                 CHALLENGE_VERSION_CHANGED, SCENE_UPDATE_REQUIRED -> exception.getError().name();
            default -> exception instanceof AccountStatusException accountStatus ? accountStatus.getCode() : null;
        };
        return ResponseEntity.status(status)
                .body(new ApiErrorResponse(exception.getMessage(), exception.getFields(), code));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public ApiErrorResponse handleInvalidBody(MethodArgumentNotValidException exception) {
        var errors = new LinkedHashMap<String, String>();
        exception.getBindingResult().getFieldErrors().forEach(error ->
                errors.putIfAbsent(error.getField(), error.getDefaultMessage()));
        String message = errors.entrySet().stream().findFirst()
                .map(error -> error.getKey() + ": " + error.getValue())
                .orElse("Dữ liệu không hợp lệ.");
        return new ApiErrorResponse(message, errors);
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    public ApiErrorResponse handleDataConflict(DataIntegrityViolationException exception) {
        for (Throwable cause = exception.getCause(); cause != null; cause = cause.getCause()) {
            if (cause instanceof ConstraintViolationException violation
                    && "uq_active_assignment_template_instructor_title".equals(violation.getConstraintName())) {
                String message = "Tên bộ thử thách này đã được sử dụng.";
                return new ApiErrorResponse(message, Map.of("title", message));
            }
        }
        return new ApiErrorResponse("Dữ liệu bị trùng hoặc vẫn đang được sử dụng.", null);
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class,
            ServletRequestBindingException.class, HandlerMethodValidationException.class})
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public ApiErrorResponse handleMalformedRequest() {
        return new ApiErrorResponse("Dữ liệu yêu cầu không hợp lệ.", null);
    }
}
