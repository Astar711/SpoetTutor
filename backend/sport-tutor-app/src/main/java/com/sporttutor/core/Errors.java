package com.sporttutor.core;

import java.time.DateTimeException;
import java.util.Map;
import org.slf4j.*;
import org.springframework.dao.*;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

@RestControllerAdvice
public class Errors {
  @ExceptionHandler(Exception.class)
  ResponseEntity<?> handle(Exception ex) {
    Fault problem =
        switch (ex) {
          case Fault f -> f;
          case DataIntegrityViolationException e -> new Fault(409, "记录冲突，请勿重复操作");
          case org.springframework.beans.TypeMismatchException e -> new Fault(400, "参数格式不正确");
          case IllegalArgumentException e -> new Fault(400, "参数格式不正确");
          case DateTimeException e -> new Fault(400, "日期格式不正确");
          case org.springframework.http.converter.HttpMessageNotReadableException e ->
              new Fault(400, "请求格式错误");
          case org.springframework.web.ErrorResponse e ->
              new Fault(e.getStatusCode().value(), "请求无效或路径不存在");
          case DataAccessException e -> new Fault(503, "数据服务繁忙，请稍后重试");
          default -> new Fault(500, "服务异常，请提供追踪号");
        };
    if (problem.status >= 500)
      LoggerFactory.getLogger(Errors.class)
          .error(
              "trace={} exception={} dbError={} at={}",
              MDC.get("trace"),
              ex.getClass().getName(),
              ex instanceof DataAccessException failure
                      && failure.getMostSpecificCause() instanceof java.sql.SQLException error
                  ? error.getErrorCode() : null,
              java.util.Arrays.stream(ex.getStackTrace()).limit(6).toList());
    var response = ResponseEntity.status(problem.status);
    if (problem.status == 429) response.header("Retry-After", "60");
    return response.body(
        Map.of(
            "code",
            Fault.code(problem.status),
            "message",
            problem.getMessage(),
            "trace",
            String.valueOf(MDC.get("trace"))));
  }
}
