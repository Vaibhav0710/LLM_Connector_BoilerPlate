package dev.vaibhavjain.llmconnector.web;

import dev.vaibhavjain.llmconnector.model.ModelUnavailableException;
import dev.vaibhavjain.llmconnector.model.UnknownModelException;
import dev.vaibhavjain.llmconnector.provider.ProviderException;
import dev.vaibhavjain.llmconnector.provider.ProviderTimeoutException;
import dev.vaibhavjain.llmconnector.usage.BudgetExceededException;
import java.util.List;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.FieldError;
import org.springframework.validation.ObjectError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * Turns every API error into an RFC 9457 problem response. Details are our own messages: they never carry a
 * provider's response body, a key or prompt text.
 */
@RestControllerAdvice
public class ApiExceptionHandler extends ResponseEntityExceptionHandler {

    @ExceptionHandler(UnknownModelException.class)
    ProblemDetail unknownModel(UnknownModelException ex) {
        return problem(HttpStatus.NOT_FOUND, "Unknown model", ex.getMessage());
    }

    @ExceptionHandler(ModelUnavailableException.class)
    ProblemDetail modelUnavailable(ModelUnavailableException ex) {
        return problem(HttpStatus.CONFLICT, "Model unavailable", ex.getMessage());
    }

    @ExceptionHandler(BudgetExceededException.class)
    ResponseEntity<ProblemDetail> budgetExceeded(BudgetExceededException ex) {
        ProblemDetail problem = problem(HttpStatus.TOO_MANY_REQUESTS, "Token budget used up", ex.getMessage());
        problem.setProperty("window", ex.window());
        problem.setProperty("resetsAt", ex.resetsAt().toString());
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .header(HttpHeaders.RETRY_AFTER, String.valueOf(ex.retryAfterSeconds()))
                .body(problem);
    }

    @ExceptionHandler(ProviderException.class)
    ProblemDetail providerFailed(ProviderException ex) {
        return problem(HttpStatus.BAD_GATEWAY, "Provider error", ex.getMessage());
    }

    @ExceptionHandler(ProviderTimeoutException.class)
    ProblemDetail providerTimedOut(ProviderTimeoutException ex) {
        return problem(HttpStatus.GATEWAY_TIMEOUT, "Provider timeout", ex.getMessage());
    }

    /** Adds one {@code "field: message"} line per broken rule, so callers can see what to fix. */
    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException ex,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        ProblemDetail problem = ex.getBody();
        List<String> errors = ex.getBindingResult().getAllErrors().stream()
                .map(ApiExceptionHandler::describe)
                .toList();
        problem.setProperty("errors", errors);
        return handleExceptionInternal(ex, problem, headers, status, request);
    }

    private static String describe(ObjectError error) {
        return error instanceof FieldError field
                ? field.getField() + ": " + field.getDefaultMessage()
                : error.getDefaultMessage();
    }

    private static ProblemDetail problem(HttpStatus status, String title, String detail) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setTitle(title);
        return problem;
    }
}
