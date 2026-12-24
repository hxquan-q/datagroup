package com.dati.semantic.server.controller;

import com.dati.semantic.domain.service.SemanticAssistantService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@DisplayName("SemanticAssistantController unit tests")
class SemanticAssistantControllerTest {

    @Test
    @DisplayName("downloads the dictionary template as an xlsx attachment")
    void downloadsDictionaryTemplate() {
        SemanticAssistantService service = mock(SemanticAssistantService.class);
        byte[] template = {1, 2, 3};
        when(service.dictionaryTemplate("s1")).thenReturn(template);

        ResponseEntity<byte[]> response = new SemanticAssistantController(service).dictionaryTemplate("s1");

        assertThat(response.getBody()).isEqualTo(template);
        assertThat(response.getHeaders().getContentType())
            .hasToString("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        assertThat(response.getHeaders().getContentDisposition().isAttachment()).isTrue();
        assertThat(response.getHeaders().getContentDisposition().getFilename())
            .isEqualTo("field-dictionary-template.xlsx");
    }
}
