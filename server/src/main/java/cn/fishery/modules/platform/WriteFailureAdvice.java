package cn.fishery.modules.platform;

import cn.fishery.shared.Result;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.annotation.Order;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

/** Record a rejected business write after the service transaction has rolled back. */
@RestControllerAdvice(basePackages={"cn.fishery.modules.platform","cn.fishery.modules.fleet","cn.fishery.modules.crew","cn.fishery.modules.license","cn.fishery.modules.compliance","cn.fishery.modules.voyage"})
@Order(0)
class WriteFailureAdvice {
    private final AuditService audit;
    WriteFailureAdvice(AuditService audit){this.audit=audit;}

    @ExceptionHandler({ResponseStatusException.class,HttpMessageNotReadableException.class,
            MethodArgumentTypeMismatchException.class,org.springframework.dao.DataAccessException.class})
    ResponseEntity<Result> handle(Exception ex,HttpServletRequest request) {
        int status=ex instanceof ResponseStatusException failure?failure.getStatusCode().value():
                ex instanceof org.springframework.dao.DataAccessException?500:400;
        String reason=ex instanceof ResponseStatusException failure?failure.getReason():
                status==500?"服务暂时不可用":"请检查输入格式";
        var result=new Result(switch(status){
            case 401 -> "LOGIN_REQUIRED";
            case 403 -> "FORBIDDEN";
            case 404 -> "NOT_FOUND";
            case 409 -> "STALE_VERSION";
            case 503 -> "CHECK_UNAVAILABLE";
            case 500 -> "SERVER_ERROR";
            default -> "INVALID_FIELD";
        },reason,null);
        if("POST".equals(request.getMethod()) && request.getUserPrincipal()!=null) {
            String route=String.valueOf(request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE));
            audit.failure(request.getUserPrincipal().getName(),route,status,result);
        }
        return ResponseEntity.status(status).body(result);
    }
}
