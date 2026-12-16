package cn.fishery.shared;

import java.util.UUID;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.ResponseEntity;
import org.springframework.web.server.ResponseStatusException;

public record Result(String code, String message, Object data, String requestId) {
    public Result(String code, String message, Object data) {
        this(code,message,data,UUID.randomUUID().toString());
    }
    public static Result ok(Object data) { return new Result("OK","",data); }
}

@RestControllerAdvice
class ApiErrors {
    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<Result> handle(ResponseStatusException ex) {
        return ResponseEntity.status(ex.getStatusCode()).body(new Result(switch(ex.getStatusCode().value()){
            case 409 -> "STALE_VERSION";
            case 404 -> "NOT_FOUND";
            case 403 -> "FORBIDDEN";
            case 401 -> "LOGIN_REQUIRED";
            default -> "INVALID_FIELD";
        },ex.getReason(),null));
    }
}

