package com.firststep.tcg;

import java.util.Map;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestControllerAdvice
public class ApiErrors {

    @ExceptionHandler({org.springframework.http.converter.HttpMessageNotReadableException.class,
            org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class,
            org.springframework.web.multipart.support.MissingServletRequestPartException.class})
    ResponseEntity<?> malformed(Exception ex) {
        return ResponseEntity.badRequest().body(Map.of("message", "รูปแบบข้อมูลไม่ถูกต้อง กรุณาตรวจสอบอีกครั้ง"));
    }

    @ExceptionHandler(org.springframework.validation.BindException.class)
    ResponseEntity<?> invalid(org.springframework.validation.BindException ex) {

        String message = ex.getBindingResult()
                .getFieldErrors()
                .stream()
                .map(error -> error.isBindingFailure() ? "รูปแบบข้อมูลไม่ถูกต้อง กรุณาตรวจสอบอีกครั้ง" : error.getDefaultMessage())
                .filter(msg -> msg != null && !msg.isBlank())
                .findFirst()
                .orElse("ข้อมูลไม่ถูกต้อง กรุณาตรวจสอบอีกครั้ง");

        return ResponseEntity.badRequest()
                .body(Map.of("message", message));
    }

    @ExceptionHandler(org.springframework.web.multipart.MaxUploadSizeExceededException.class)
    ResponseEntity<?> uploadTooLarge() {
        return ResponseEntity.status(413).body(Map.of("message", "รูปแต่ละไฟล์ต้องไม่เกิน 5 MB และอัปโหลดได้สูงสุด 5 รูป"));
    }

    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<?> status(ResponseStatusException ex) {
        return ResponseEntity.status(ex.getStatusCode()).body(Map.of("message", ObjectsText.reason(ex)));
    }

    private static class ObjectsText {

        static String reason(ResponseStatusException ex) {
            return ex.getReason() == null ? "ไม่สามารถดำเนินการได้" : ex.getReason();
        }
    }
}
