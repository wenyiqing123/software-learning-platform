package edu.wfust.learning.ai;

import edu.wfust.learning.ai.agent.runtime.BulkheadRejectedException;
import edu.wfust.learning.ai.client.KnowledgeServiceUnavailableException;
import edu.wfust.learning.common.ErrorCodes;
import edu.wfust.learning.common.TraceHeaders;
import jakarta.validation.ConstraintViolationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;

@RestControllerAdvice
public class AiExceptionHandler {
    private static final Logger log = LoggerFactory.getLogger(AiExceptionHandler.class);

    public record ErrorResponse(String code, String message, boolean configured, String traceId) {
        public ErrorResponse(String code, String message, boolean configured) {
            this(code, message, configured, null);
        }
    }

    private ResponseEntity<ErrorResponse> error(HttpStatus status, String code, String message, boolean configured) {
        return ResponseEntity.status(status)
                .contentType(MediaType.APPLICATION_JSON)
                .body(new ErrorResponse(code, message, configured, MDC.get(TraceHeaders.MDC_KEY)));
    }

    @ExceptionHandler(BulkheadRejectedException.class)
    ResponseEntity<ErrorResponse> bulkheadRejected(BulkheadRejectedException ex) {
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .header("Retry-After", String.valueOf(ex.retryAfterSeconds()))
                .contentType(MediaType.APPLICATION_JSON)
                .body(new ErrorResponse(ex.code(), ex.getMessage(), true, MDC.get(TraceHeaders.MDC_KEY)));
    }

    @ExceptionHandler(AiFailure.class)
    ResponseEntity<ErrorResponse> failure(AiFailure failure) {
        return error(failure.status(), failure.code(), failure.getMessage(), failure.configured());
    }

    @ExceptionHandler(KnowledgeServiceUnavailableException.class)
    ResponseEntity<ErrorResponse> knowledge(KnowledgeServiceUnavailableException exception) {
        return failure(AiFailure.knowledge(exception));
    }

    @ExceptionHandler({MethodArgumentNotValidException.class, ConstraintViolationException.class,
            HttpMessageNotReadableException.class, HandlerMethodValidationException.class,
            MissingServletRequestParameterException.class, MissingServletRequestPartException.class})
    ResponseEntity<ErrorResponse> invalid(Exception exception) {
        return error(HttpStatus.BAD_REQUEST, ErrorCodes.INVALID_AI_REQUEST, "请求参数或文件格式无效。", true);
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    ResponseEntity<ErrorResponse> payloadTooLarge(MaxUploadSizeExceededException exception) {
        return error(HttpStatus.PAYLOAD_TOO_LARGE, ErrorCodes.INVALID_AI_REQUEST, "上传文件超过 15 MB 大小限制。", true);
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    ResponseEntity<ErrorResponse> methodNotSupported(HttpRequestMethodNotSupportedException exception) {
        return error(HttpStatus.METHOD_NOT_ALLOWED, ErrorCodes.METHOD_NOT_ALLOWED, "当前 AI 接口不支持该请求方法。", true);
    }

    @ExceptionHandler(AccessDeniedException.class)
    ResponseEntity<ErrorResponse> forbidden(AccessDeniedException exception) {
        return error(HttpStatus.FORBIDDEN, ErrorCodes.FORBIDDEN, "当前账号无权执行该操作。", true);
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<ErrorResponse> unexpected(Exception exception) {
        String traceId = MDC.get(TraceHeaders.MDC_KEY);
        log.error("AI request failed [traceId={}]", traceId, exception);
        return error(HttpStatus.INTERNAL_SERVER_ERROR, ErrorCodes.AI_INTERNAL_ERROR, "AI 请求暂时无法处理，请稍后重试。", true);
    }
}
