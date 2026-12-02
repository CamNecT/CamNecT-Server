package CamNecT.server.global.common.util;

import CamNecT.server.global.common.response.ErrorResponse;
import CamNecT.server.global.common.response.ValidationErrorResponse;
import io.lettuce.core.RedisCommandTimeoutException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.slf4j.LoggerFactory;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.stereotype.Controller;
import org.springframework.web.context.request.async.AsyncRequestNotUsableException;

import java.io.IOException;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import org.junit.jupiter.api.Test;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.BeanPropertyBindingResult;
import org.springframework.validation.BindException;
import org.springframework.validation.FieldError;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class GlobalExceptionHandlerTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    @TestComponent
    @Controller
    static class StreamController {
        @GetMapping("/stream")
        void stream(HttpServletResponse response) throws IOException {
            response.setStatus(206);
            response.getOutputStream().write("partial".getBytes(StandardCharsets.UTF_8));
            response.flushBuffer();
            throw new AsyncRequestNotUsableException("Response write failed", new SocketException("Broken pipe"));
        }

        @GetMapping("/backend-io")
        void backendIo() throws IOException {
            throw new IOException("Broken pipe");
        }

        @GetMapping("/write-error")
        void writeError() throws IOException {
            throw new AsyncRequestNotUsableException("Write failed", new IOException("Unexpected I/O error"));
        }
    }

    @Test
    void clientDisconnectLeavesCommittedResponseAloneWhileOtherIoErrorsStillReturnJson() throws Exception {
        var mvc = MockMvcBuilders.standaloneSetup(new StreamController()).setControllerAdvice(handler).build();
        Logger logger = (Logger) LoggerFactory.getLogger(GlobalExceptionHandler.class);
        var events = new ListAppender<ILoggingEvent>();
        events.start();
        logger.addAppender(events);
        try {
            mvc.perform(get("/stream")).andExpect(status().isPartialContent()).andExpect(content().string("partial"));
            assertThat(events.list).noneMatch(event -> event.getLevel() == Level.ERROR);

            for (String path : java.util.List.of("/backend-io", "/write-error")) {
                mvc.perform(get(path)).andExpect(status().isInternalServerError()).andExpect(jsonPath("$.code").value(50000));
            }
            assertThat(events.list.stream().filter(e -> e.getLevel() == Level.ERROR)).hasSize(2);
        } finally {
            logger.detachAppender(events);
            events.stop();
        }
    }

    @Test
    void validationResponseContainsFieldAndMessageWithoutRejectedValue() {
        BeanPropertyBindingResult bindingResult = new BeanPropertyBindingResult(new Object(), "request");
        bindingResult.addError(new FieldError(
                "request", "title", null, false, new String[]{"NotBlank"}, null, "제목은 필수입니다."
        ));
        BindException exception = new BindException(bindingResult);
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getMethod()).thenReturn("POST");
        when(request.getRequestURI()).thenReturn("/api/community/posts");

        ValidationErrorResponse body = handler.handleValidation(exception, request).getBody();

        assertThat(body).isNotNull();
        assertThat(body.code()).isEqualTo(40000);
        assertThat(body.errors()).containsExactly(
                new ValidationErrorResponse.FieldViolation("title", "제목은 필수입니다.")
        );
    }

    @Test
    void redisTimeoutReturnsServiceUnavailableWithoutExposingInfrastructureDetails() {
        QueryTimeoutException exception = new QueryTimeoutException(
                "Redis command timed out",
                new RedisCommandTimeoutException("Command timed out")
        );
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getMethod()).thenReturn("POST");
        when(request.getRequestURI()).thenReturn("/api/auth/login");

        ResponseEntity<ErrorResponse> response = handler.handleUnexpected(exception, request);

        assertThat(response.getStatusCode().value()).isEqualTo(503);
        assertThat(response.getHeaders().getFirst("Retry-After")).isEqualTo("3");
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().code()).isEqualTo(50310);
        assertThat(response.getBody().message()).doesNotContainIgnoringCase("redis");
    }
}
