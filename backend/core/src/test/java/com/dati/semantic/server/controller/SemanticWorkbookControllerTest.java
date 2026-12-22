package com.dati.semantic.server.controller;

import com.dati.auth.authentication.User;
import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.semantic.domain.model.SemanticWorkbook.Row;
import com.dati.semantic.domain.model.SemanticWorkbook.Sheet;
import com.dati.semantic.domain.service.SemanticWorkbookExportService;
import com.dati.semantic.domain.service.SemanticWorkbookImportService;
import com.dati.semantic.domain.service.SemanticWorkbookImportService.Applied;
import com.dati.semantic.domain.service.SemanticWorkbookImportService.Preview;
import com.dati.semantic.domain.service.SemanticWorkbookPlanner.Plan;
import com.dati.semantic.domain.service.SemanticWorkbookSigningKey;
import com.dati.semantic.server.assembler.SemanticWorkbookPreviewAssembler;
import com.dati.semantic.server.pojo.SemanticWorkbookPreview;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockMultipartFile;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("SemanticWorkbookController unit tests")
class SemanticWorkbookControllerTest {

    private static final String XLSX_CONTENT_TYPE =
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    private static final SecretKey SIGNING_KEY = new SecretKeySpec(
        "unit-test-semantic-workbook-signing-key".getBytes(StandardCharsets.UTF_8),
        "HmacSHA256");

    private SemanticWorkbookExportService exports;
    private SemanticWorkbookImportService imports;
    private SemanticWorkbookPreviewAssembler assembler;
    private SemanticWorkbookSigningKey signingKey;
    private SemanticWorkbookController controller;

    @BeforeEach
    void setUp() {
        exports = mock(SemanticWorkbookExportService.class);
        imports = mock(SemanticWorkbookImportService.class);
        assembler = mock(SemanticWorkbookPreviewAssembler.class);
        signingKey = mock(SemanticWorkbookSigningKey.class);
        when(signingKey.get()).thenReturn(SIGNING_KEY);
        controller = new SemanticWorkbookController(exports, imports, assembler, signingKey);
    }

    @AfterEach
    void tearDown() {
        RequestContext.clear();
    }

    @Test
    @DisplayName("downloads the exported xlsx with an attachment file name")
    void downloadsExportedWorkbook() {
        byte[] workbook = {1, 2, 3, 4};
        when(exports.export("subject/1", SIGNING_KEY)).thenReturn(workbook);

        ResponseEntity<byte[]> response = controller.download("subject/1");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getHeaders().getContentType()).isNotNull();
        assertThat(response.getHeaders().getContentType().toString()).isEqualTo(XLSX_CONTENT_TYPE);
        assertThat(response.getHeaders().getContentDisposition().getFilename())
            .isEqualTo("semantic-workbook-subject_1.xlsx");
        assertThat(response.getHeaders().getContentDisposition().isAttachment()).isTrue();
        assertThat(response.getBody()).isEqualTo(workbook);
        verify(exports).export("subject/1", SIGNING_KEY);
    }

    @Test
    @DisplayName("previews an uploaded file and assembles the frontend preview contract")
    void previewsUploadedWorkbook() {
        byte[] content = {5, 6, 7};
        MockMultipartFile file = new MockMultipartFile("file", "semantic.xlsx",
            XLSX_CONTENT_TYPE, content);
        List<Row> uploadedRows = List.of(new Row(Sheet.TABLE, 2, "row-1",
            Map.of("schema", "sales", "table", "orders")));
        Plan plan = new Plan(List.of(), List.of());
        List<String> warnings = List.of("shared impact");
        Preview preview = new Preview("preview-token", uploadedRows, plan, warnings);
        SemanticWorkbookPreview assembled = new SemanticWorkbookPreview(
            "preview-token", List.of(), warnings, List.of());
        when(imports.preview("subject-1", content, SIGNING_KEY)).thenReturn(preview);
        when(assembler.toPreview("preview-token", uploadedRows, plan, warnings)).thenReturn(assembled);

        SemanticWorkbookPreview response = controller.preview("subject-1", file);

        assertThat(response).isSameAs(assembled);
        verify(imports).preview("subject-1", content, SIGNING_KEY);
        verify(assembler).toPreview("preview-token", uploadedRows, plan, warnings);
        verify(signingKey).get();
    }

    @Test
    @DisplayName("applies the workbook with the current user id and returns the stable result record")
    void appliesUploadedWorkbookAsCurrentUser() {
        byte[] content = {8, 9};
        MockMultipartFile file = new MockMultipartFile("file", "semantic.xlsx",
            XLSX_CONTENT_TYPE, content);
        User actor = new User();
        actor.setId("actor-1");
        RequestContext.setUser(actor);
        Applied applied = new Applied(1, 2, 3, "INDEX_SYNC_FAILED");
        when(imports.apply("subject-1", content, "preview-token", SIGNING_KEY, "actor-1"))
            .thenReturn(applied);

        Applied response = controller.apply("subject-1", file, "preview-token");

        assertThat(response).isSameAs(applied);
        verify(imports).apply("subject-1", content, "preview-token", SIGNING_KEY, "actor-1");
    }

    @Test
    @DisplayName("accepts the exact 10 MiB boundary and rejects empty, oversized and tokenless requests")
    void validatesWorkbookSizeAndToken() {
        byte[] atLimit = new byte[(int) SemanticWorkbookController.MAX_WORKBOOK_BYTES];
        MockMultipartFile atLimitFile = new MockMultipartFile("file", "limit.xlsx",
            XLSX_CONTENT_TYPE, atLimit);
        Preview preview = new Preview("token", List.of(), new Plan(List.of(), List.of()), List.of());
        when(imports.preview("subject-1", atLimit, SIGNING_KEY)).thenReturn(preview);
        when(assembler.toPreview("token", List.of(), preview.plan(), List.of()))
            .thenReturn(new SemanticWorkbookPreview("token", List.of(), List.of(), List.of()));

        controller.preview("subject-1", atLimitFile);

        verify(imports).preview("subject-1", atLimit, SIGNING_KEY);

        MockMultipartFile oversized = new MockMultipartFile("file", "too-large.xlsx",
            XLSX_CONTENT_TYPE, new byte[(int) SemanticWorkbookController.MAX_WORKBOOK_BYTES + 1]);
        assertThatThrownBy(() -> controller.preview("subject-1", oversized))
            .isInstanceOfSatisfying(DatiException.class, error -> {
                assertThat(error.getStatus()).isEqualTo(400);
                assertThat(error.getCode()).isEqualTo(ErrorCode.INVALID_PARAMETER);
                assertThat(error.getMessage()).contains("10 MB");
            });

        MockMultipartFile empty = new MockMultipartFile("file", "empty.xlsx",
            XLSX_CONTENT_TYPE, new byte[0]);
        assertThatThrownBy(() -> controller.apply("subject-1", empty, "token"))
            .isInstanceOfSatisfying(DatiException.class, error -> {
                assertThat(error.getStatus()).isEqualTo(400);
                assertThat(error.getCode()).isEqualTo(ErrorCode.INVALID_PARAMETER);
            });

        assertThatThrownBy(() -> controller.apply("subject-1", atLimitFile, "  "))
            .isInstanceOfSatisfying(DatiException.class, error -> {
                assertThat(error.getStatus()).isEqualTo(400);
                assertThat(error.getCode()).isEqualTo(ErrorCode.INVALID_PARAMETER);
            });
        verify(imports, never()).apply(anyString(), any(), anyString(), any(), any());
    }
}
