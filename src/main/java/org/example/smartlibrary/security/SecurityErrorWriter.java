package org.example.smartlibrary.security;

import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.example.smartlibrary.exception.ErrorCode;
import org.example.smartlibrary.exception.ErrorResponses;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

/** Writes the standard error envelope from security filters, which run outside Spring MVC. */
@Component
@RequiredArgsConstructor
class SecurityErrorWriter {

    private final JsonMapper jsonMapper;

    void write(HttpServletResponse response, ErrorCode code) throws IOException {
        response.setStatus(code.getHttpStatus().value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        jsonMapper.writeValue(response.getOutputStream(),
                ErrorResponses.body(code, code.getDefaultMessage(), List.of()));
    }
}
