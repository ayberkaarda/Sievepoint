package dev.sievepoint.server.web;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;

/** Builds RFC 9457 problems. Each has a stable {@code code} that clients can switch on. */
public final class Problems {

    private Problems() {}

    public static ProblemDetail of(ApiException e) {
        ProblemDetail problem = problem(e.status(), e.code(), e.status().getReasonPhrase(), e.getMessage());
        e.properties().forEach(problem::setProperty);
        return problem;
    }

    public static ProblemDetail problem(HttpStatus status, String code, String title, String detail) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setTitle(title);
        problem.setProperty("code", code);
        return problem;
    }
}
