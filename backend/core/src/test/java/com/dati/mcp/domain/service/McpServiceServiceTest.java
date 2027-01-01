package com.dati.mcp.domain.service;

import com.dati.TestFixtures;
import com.dati.auth.authentication.User;
import com.dati.auth.domain.service.UserGroupService;
import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.mcp.domain.model.McpDataScopeType;
import com.dati.mcp.domain.model.McpService;
import com.dati.mcp.domain.model.McpServiceDataScope;
import com.dati.mcp.domain.model.McpServiceSnapshot;
import com.dati.mcp.domain.model.McpServiceStatus;
import com.dati.mcp.domain.model.McpToolType;
import com.dati.mcp.repository.dao.McpCustomToolDAO;
import com.dati.mcp.repository.dao.McpPrebuiltToolConfigDAO;
import com.dati.mcp.repository.dao.McpPromptDAO;
import com.dati.mcp.repository.dao.McpServiceDAO;
import com.dati.mcp.repository.dao.McpServiceDataScopeDAO;
import com.dati.mcp.repository.dao.McpServiceSnapshotDAO;
import com.dati.mcp.repository.po.McpPrebuiltToolConfigPO;
import com.dati.mcp.repository.po.McpServiceDataScopePO;
import com.dati.mcp.repository.po.McpServicePO;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.model.PrincipalType;
import com.dati.permission.domain.model.ResourceType;
import com.dati.permission.domain.service.PermissionService;
import com.dati.semantic.repository.dao.SubjectDAO;
import com.dati.semantic.repository.po.SubjectPO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("McpServiceService unit tests")
class McpServiceServiceTest {

    @Mock
    private McpServiceDAO mcpServiceDAO;

    @Mock
    private McpServiceDataScopeDAO dataScopeDAO;

    @Mock
    private McpServiceSnapshotDAO snapshotDAO;

    @Mock
    private McpPrebuiltToolConfigDAO prebuiltToolConfigDAO;

    @Mock
    private McpCustomToolDAO customToolDAO;

    @Mock
    private McpPromptDAO promptDAO;

    @Mock
    private PermissionService permissionService;

    @Mock
    private McpServiceDataScopeService dataScopeService;

    @Mock
    private UserGroupService userGroupService;

    @Mock
    private SubjectDAO subjectDAO;

    @Mock
    private McpActiveSnapshotCache snapshotCache;

    @Captor
    ArgumentCaptor<List<McpServiceDataScopePO>> captor;

    @InjectMocks
    private McpServiceService mcpServiceService;

    private McpService testService;
    private McpServicePO testServicePO;

    @Test
    void initializesNewServicesWithOnlyGovernedSemanticTools() {
        when(mcpServiceDAO.save(any())).thenReturn(testServicePO);
        mcpServiceService.createMcpService(testService, List.of(TestFixtures.createTestDataScope()));

        verify(prebuiltToolConfigDAO).saveAll(argThat(configs -> {
            var enabled = new java.util.HashSet<McpToolType>();
            var configured = new java.util.HashSet<McpToolType>();
            configs.forEach(config -> {
                if (config.getEnabled()) enabled.add(config.getToolType());
                if (testServicePO.getId().equals(config.getServiceId())) configured.add(config.getToolType());
            });
            return enabled.equals(Set.of(McpToolType.SEARCH_SEMANTICS, McpToolType.INSPECT_METRIC,
                    McpToolType.QUERY_METRIC, McpToolType.REPORT_QUERY_SESSION))
                && configured.size() == java.util.Arrays.stream(McpToolType.values()).filter(McpToolType::isPrebuilt).count();
        }));
        verify(customToolDAO, never()).saveAll(anyList());
    }

    @BeforeEach
    void setUp() {
        testService = TestFixtures.createTestMcpService();
        testServicePO = TestFixtures.createTestMcpServicePO();
        User user = new User();
        user.setId(TestFixtures.TEST_USER_ID);
        user.setName(TestFixtures.TEST_USER_ID);
        RequestContext.setUser(user);
        lenient().when(permissionService.isAdmin(any(User.class))).thenReturn(false);
        lenient().when(userGroupService.groupIdsOf(TestFixtures.TEST_USER_ID))
                .thenReturn(Set.of(PrincipalType.ALL_USERS));
    }

    @AfterEach
    void tearDown() {
        RequestContext.getContext().clear();
    }

    @Test
    @DisplayName("Create MCP service - success with data scopes")
    void createMcpService_shouldReturnId() {
        // given
        McpServicePO savedPO = new McpServicePO();
        savedPO.setId(TestFixtures.TEST_MCP_SERVICE_ID);
        savedPO.setName(testService.getName());
        savedPO.setDescription(testService.getDescription());
        when(mcpServiceDAO.save(any(McpServicePO.class))).thenReturn(savedPO);

        // when
        String result = mcpServiceService.createMcpService(testService, List.of(TestFixtures.createTestDataScope()));

        // then
        assertThat(result).isEqualTo(TestFixtures.TEST_MCP_SERVICE_ID);
        verify(mcpServiceDAO).save(any(McpServicePO.class));
        verify(dataScopeDAO).saveAll(anyList());
    }

    @Test
    @DisplayName("Create MCP service - issues an encrypted access key on behalf of the creator")
    void createMcpService_issuesAccessKey() {
        ArgumentCaptor<McpServicePO> saved = ArgumentCaptor.forClass(McpServicePO.class);
        when(mcpServiceDAO.save(saved.capture())).thenReturn(testServicePO);

        mcpServiceService.createMcpService(testService, List.of(TestFixtures.createTestDataScope()));

        McpServicePO po = saved.getValue();
        assertThat(po.getAccessKey()).startsWith("enc:v1:");
        assertThat(com.dati.base.EncryptionUtils.decrypt(po.getAccessKey())).matches("mcp_[A-Za-z0-9_-]{43}");
        assertThat(po.getAccessKeyRotatedBy()).isEqualTo(testService.getCreatedBy());
        assertThat(po.getAccessKeyRotatedAt()).isNotNull();
    }

    @Test
    @DisplayName("Create MCP service - persists data scopes with service id")
    void createMcpService_withScopes_persistsScopes() {
        // given
        McpServicePO savedPO = new McpServicePO();
        savedPO.setId(TestFixtures.TEST_MCP_SERVICE_ID);
        when(mcpServiceDAO.save(any(McpServicePO.class))).thenReturn(savedPO);
        McpServiceDataScope scope = new McpServiceDataScope();
        scope.setScopeType(McpDataScopeType.DATA_SOURCE);
        scope.setReferenceId(TestFixtures.TEST_DATASOURCE_ID);

        // when
        mcpServiceService.createMcpService(testService, List.of(scope));

        // then
        assertThat(scope.getServiceId()).isEqualTo(TestFixtures.TEST_MCP_SERVICE_ID);
        verify(dataScopeDAO).saveAll(captor.capture());
        assertThat(captor.getValue()).hasSize(1);
        assertThat(captor.getValue().getFirst().getServiceId()).isEqualTo(TestFixtures.TEST_MCP_SERVICE_ID);
        assertThat(captor.getValue().getFirst().getReferenceId()).isEqualTo(TestFixtures.TEST_DATASOURCE_ID);
    }

    @Test
    @DisplayName("Create MCP service - initial scopes and preset tools record the current administrator")
    void createMcpService_recordsCurrentOperatorOnScopesAndPresetTools() {
        String adminId = "admin-7";
        User admin = new User();
        admin.setId(adminId);
        admin.setName("admin");
        RequestContext.setUser(admin);
        McpServicePO savedPO = new McpServicePO();
        savedPO.setId(TestFixtures.TEST_MCP_SERVICE_ID);
        when(mcpServiceDAO.save(any(McpServicePO.class))).thenReturn(savedPO);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<McpPrebuiltToolConfigPO>> toolsCaptor = ArgumentCaptor.forClass(List.class);

        mcpServiceService.createMcpService(testService, List.of(TestFixtures.createTestDataScope()));

        verify(dataScopeDAO).saveAll(captor.capture());
        assertThat(captor.getValue()).isNotEmpty().allSatisfy(scope -> {
            assertThat(scope.getCreatedBy()).isEqualTo(adminId);
            assertThat(scope.getUpdatedBy()).isEqualTo(adminId);
        });
        verify(prebuiltToolConfigDAO).saveAll(toolsCaptor.capture());
        assertThat(toolsCaptor.getValue()).isNotEmpty().allSatisfy(tool -> {
            assertThat(tool.getCreatedBy()).isEqualTo(adminId);
            assertThat(tool.getUpdatedBy()).isEqualTo(adminId);
        });
    }

    @Test
    @DisplayName("Create MCP service - normalizes and validates data scopes")
    void createMcpService_shouldNormalizeAndValidateScopes() {
        McpServicePO savedPO = new McpServicePO();
        savedPO.setId(TestFixtures.TEST_MCP_SERVICE_ID);
        when(mcpServiceDAO.save(any(McpServicePO.class))).thenReturn(savedPO);
        List<McpServiceDataScope> scopes = List.of(TestFixtures.createTestDataScope());

        mcpServiceService.createMcpService(testService, scopes);

        verify(dataScopeService).normalizeAndValidateScopes(scopes);
    }

    @Test
    @DisplayName("Create MCP service - empty data scopes rejected")
    void createMcpService_emptyScopes_throws() {
        DatiException ex = assertThrows(DatiException.class,
            () -> mcpServiceService.createMcpService(testService, List.of()));
        assertThat(ex.getCode()).isEqualTo(ErrorCode.MS_SERVICE_DATA_SCOPE_REQUIRED);
    }

    @Test
    @DisplayName("Update MCP service - success")
    void updateMcpService_shouldUpdateSuccessfully() {
        // given
        when(mcpServiceDAO.findById(TestFixtures.TEST_MCP_SERVICE_ID)).thenReturn(Optional.of(testServicePO));
        var changes = new McpService();
        changes.setName("Renamed service");
        changes.setDescription("Updated draft description");
        changes.setUpdatedBy("draft-editor");

        // when
        mcpServiceService.updateMcpService(TestFixtures.TEST_MCP_SERVICE_ID, changes);

        // then
        assertThat(testServicePO.getName()).isEqualTo("Renamed service");
        assertThat(testServicePO.getDescription()).isEqualTo("Updated draft description");
        assertThat(testServicePO.getUpdatedBy()).isEqualTo("draft-editor");
    }

    @Test
    @DisplayName("Update MCP service - throws when not found")
    void updateMcpService_shouldThrowWhenNotFound() {
        // given
        when(mcpServiceDAO.findById(TestFixtures.TEST_MCP_SERVICE_ID)).thenReturn(Optional.empty());

        // when & then
        DatiException exception = assertThrows(DatiException.class, () ->
            mcpServiceService.updateMcpService(TestFixtures.TEST_MCP_SERVICE_ID, testService)
        );
        assertThat(exception.getCode()).isEqualTo(ErrorCode.MS_SERVICE_NOT_FOUND);
        verify(mcpServiceDAO).findById(TestFixtures.TEST_MCP_SERVICE_ID);
        verify(mcpServiceDAO, never()).save(any());
    }

    @Test
    @DisplayName("Query MCP service detail - success")
    void getMcpService_shouldReturnService() {
        // given
        when(mcpServiceDAO.findById(TestFixtures.TEST_MCP_SERVICE_ID)).thenReturn(Optional.of(testServicePO));

        // when
        McpService result = mcpServiceService.getMcpService(TestFixtures.TEST_MCP_SERVICE_ID);

        // then
        assertThat(result.getId()).isEqualTo(TestFixtures.TEST_MCP_SERVICE_ID);
        assertThat(result.getName()).isEqualTo(testServicePO.getName());
    }

    @Test
    @DisplayName("Query MCP service detail - denies without VIEW permission")
    void getMcpService_requiresViewPermission() {
        McpServicePO other = TestFixtures.createTestMcpServicePO();
        other.setCreatedBy("other-user");
        when(mcpServiceDAO.findById(TestFixtures.TEST_MCP_SERVICE_ID)).thenReturn(Optional.of(other));
        doThrow(new DatiException(ErrorCode.PERMISSION_DENIED))
                .when(permissionService).requireMcpService(other, Permission.VIEW);

        DatiException ex = assertThrows(DatiException.class,
                () -> mcpServiceService.getMcpService(TestFixtures.TEST_MCP_SERVICE_ID));
        assertThat(ex.getCode()).isEqualTo(ErrorCode.PERMISSION_DENIED);
    }

    @Test
    @DisplayName("Update MCP service - denies without EDIT permission")
    void updateMcpService_requiresEditPermission() {
        McpServicePO other = TestFixtures.createTestMcpServicePO();
        other.setCreatedBy("other-user");
        when(mcpServiceDAO.findById(TestFixtures.TEST_MCP_SERVICE_ID)).thenReturn(Optional.of(other));
        doThrow(new DatiException(ErrorCode.PERMISSION_DENIED))
                .when(permissionService).requireMcpService(other, Permission.EDIT);

        DatiException ex = assertThrows(DatiException.class,
                () -> mcpServiceService.updateMcpService(TestFixtures.TEST_MCP_SERVICE_ID, testService));
        assertThat(ex.getCode()).isEqualTo(ErrorCode.PERMISSION_DENIED);
    }

    @Test
    @DisplayName("Query MCP service detail - throws when not found")
    void getMcpService_shouldThrowWhenNotFound() {
        // given
        when(mcpServiceDAO.findById(TestFixtures.TEST_MCP_SERVICE_ID)).thenReturn(Optional.empty());

        // when & then
        DatiException exception = assertThrows(DatiException.class, () ->
            mcpServiceService.getMcpService(TestFixtures.TEST_MCP_SERVICE_ID)
        );
        assertThat(exception.getCode()).isEqualTo(ErrorCode.MS_SERVICE_NOT_FOUND);
    }

    @Test
    @DisplayName("Paged query - user sees published services whose active snapshot includes a readable subject")
    void listMcpServices_withoutFilter() {
        Pageable pageable = PageRequest.of(0, 10);
        var visible = publishedService("svc-visible", "Visible service", "visible-subject");
        var hidden = publishedService("svc-hidden", "Hidden service", "hidden-subject");
        stubReadableSubjects("visible-subject", pageable);
        when(mcpServiceDAO.findAllByStatus(eq(McpServiceStatus.PUBLISHED), any(Pageable.class)))
            .thenReturn(new PageImpl<>(List.of(visible, hidden)));

        Page<McpService> result = mcpServiceService.listMcpServices(null, null, null, pageable);

        assertThat(result.getContent()).extracting(McpService::getId).containsExactly("svc-visible");
        assertThat(result.getTotalElements()).isEqualTo(1);
    }

    @Test
    @DisplayName("Paged query - keyword matches name, code or exact id after snapshot filtering")
    void listMcpServices_withKeyword() {
        Pageable pageable = PageRequest.of(0, 10);
        var matching = publishedService("svc-match", "Test MCP Service", "visible-subject");
        var other = publishedService("svc-other", "Other service", "visible-subject");
        stubReadableSubjects("visible-subject", pageable);
        when(mcpServiceDAO.findAllByStatus(eq(McpServiceStatus.PUBLISHED), any(Pageable.class)))
            .thenReturn(new PageImpl<>(List.of(matching, other)));

        Page<McpService> result = mcpServiceService.listMcpServices("test", null, null, pageable);

        assertThat(result.getContent()).extracting(McpService::getId).containsExactly("svc-match");
    }

    @Test
    @DisplayName("Paged query - user lists ignore the requested status and only return published services")
    void listMcpServices_withStatus() {
        Pageable pageable = PageRequest.of(0, 10);
        var service = publishedService("svc-1", "Service", "visible-subject");
        stubReadableSubjects("visible-subject", pageable);
        when(mcpServiceDAO.findAllByStatus(eq(McpServiceStatus.PUBLISHED), any(Pageable.class)))
            .thenReturn(new PageImpl<>(List.of(service)));

        Page<McpService> result = mcpServiceService.listMcpServices(null, McpServiceStatus.DRAFT, null, pageable);

        assertThat(result.getContent()).extracting(McpService::getId).containsExactly("svc-1");
        verify(mcpServiceDAO).findAllByStatus(eq(McpServiceStatus.PUBLISHED), any(Pageable.class));
    }

    @Test
    @DisplayName("Paged query - keyword and status combine with snapshot filtering and in-memory paging")
    void listMcpServices_withKeywordAndStatus() {
        Pageable pageable = PageRequest.of(1, 1);
        var first = publishedService("svc-1", "Test one", "visible-subject");
        var second = publishedService("svc-2", "Test two", "visible-subject");
        var third = publishedService("svc-3", "Test three", "visible-subject");
        stubReadableSubjects("visible-subject", PageRequest.of(0, 10));
        when(mcpServiceDAO.findAllByStatus(eq(McpServiceStatus.PUBLISHED), any(Pageable.class)))
            .thenReturn(new PageImpl<>(List.of(first, second, third)));

        Page<McpService> result = mcpServiceService.listMcpServices("test", McpServiceStatus.PUBLISHED, null,
            PageRequest.of(1, 1));

        assertThat(result.getTotalElements()).isEqualTo(3);
        assertThat(result.getContent()).extracting(McpService::getId).containsExactly("svc-2");
    }

    @Test
    @DisplayName("Paged query - admins see draft services with the requested status")
    void listMcpServices_adminUsesUnfilteredQuery() {
        Pageable pageable = PageRequest.of(0, 10);
        when(permissionService.isAdmin(any(User.class))).thenReturn(true);
        when(mcpServiceDAO.findAllByStatus(McpServiceStatus.DRAFT, pageable))
            .thenReturn(new PageImpl<>(List.of(testServicePO)));

        Page<McpService> result = mcpServiceService.listMcpServices(null, McpServiceStatus.DRAFT, null, pageable);

        assertThat(result.getContent()).extracting(McpService::getId)
            .containsExactly(TestFixtures.TEST_MCP_SERVICE_ID);
        verifyNoInteractions(subjectDAO, snapshotCache);
    }

    @Test
    @DisplayName("A subject filter narrows active releases before keyword filtering and pagination")
    void listBySubjectAndKeyword() {
        var other = publishedService("other", "Yield", "s2");
        var first = publishedService("first", "Yield by line", "s1");
        var unrelated = publishedService("unrelated", "Orders", "s1");
        var last = publishedService("last", "Yield by batch", "s1");
        when(mcpServiceDAO.findAllByStatus(eq(McpServiceStatus.PUBLISHED), any(Pageable.class)))
            .thenReturn(new PageImpl<>(List.of(other, first, unrelated, last)));

        var page = mcpServiceService.listMcpServices("yield", null, "s1", PageRequest.of(1, 1));

        verify(permissionService).requireSubject("s1", Permission.VIEW);
        assertThat(page.getTotalElements()).isEqualTo(2);
        assertThat(page.getContent()).extracting(McpService::getId).containsExactly("last");
    }

    @Test
    @DisplayName("Published services of a subject are filtered by active snapshot content")
    void listPublishedServicesBySubject_filtersByActiveSnapshot() {
        var included = publishedService("svc-in", "Included", "subject-1");
        var other = publishedService("svc-out", "Other", "subject-2");
        when(subjectDAO.existsById("subject-1")).thenReturn(true);
        when(mcpServiceDAO.findAllByStatus(eq(McpServiceStatus.PUBLISHED), any(Pageable.class)))
            .thenReturn(new PageImpl<>(List.of(included, other)));

        List<McpService> result = mcpServiceService.listPublishedServicesBySubject("subject-1");

        assertThat(result).extracting(McpService::getId).containsExactly("svc-in");
    }

    @Test
    @DisplayName("Published services of an unknown subject fail with SM_SUBJECT_NOT_FOUND")
    void listPublishedServicesBySubject_unknownSubject() {
        when(subjectDAO.existsById("missing")).thenReturn(false);

        DatiException ex = assertThrows(DatiException.class,
            () -> mcpServiceService.listPublishedServicesBySubject("missing"));
        assertThat(ex.getCode()).isEqualTo(ErrorCode.SM_SUBJECT_NOT_FOUND);
        verifyNoInteractions(mcpServiceDAO, snapshotCache);
    }

    private void stubReadableSubjects(String subjectId, Pageable pageable) {
        SubjectPO subject = new SubjectPO();
        subject.setId(subjectId);
        when(subjectDAO.findAllAccessible(eq(TestFixtures.TEST_USER_ID),
            eq(Set.of(PrincipalType.ALL_USERS)), eq(Pageable.unpaged())))
            .thenReturn(new PageImpl<>(List.of(subject), pageable, 1));
    }

    private McpServicePO publishedService(String id, String name, String subjectId) {
        McpServicePO po = new McpServicePO();
        po.setId(id);
        po.setCode(id);
        po.setName(name);
        po.setStatus(McpServiceStatus.PUBLISHED);
        po.setActiveVersionId(id + "-v1");
        po.setCreatedBy("someone");
        McpServiceSnapshot.SnapshotContent content = new McpServiceSnapshot.SnapshotContent();
        content.setDataScopes(List.of(new McpServiceSnapshot.DataScopeDraft(id, McpDataScopeType.SUBJECT, subjectId)));
        when(snapshotCache.get(id, id + "-v1")).thenReturn(content);
        return po;
    }

    @Nested
    @DisplayName("createMcpService - code validation")
    class CodeValidation {

        @Test
        @DisplayName("Blank code throws MS_SERVICE_CODE_REQUIRED")
        void shouldRejectNullCode() {
            McpService service = TestFixtures.createTestMcpService();
            service.setCode(null);

            DatiException ex = assertThrows(DatiException.class,
                () -> mcpServiceService.createMcpService(service, List.of()));
            assertThat(ex.getCode()).isEqualTo(ErrorCode.MS_SERVICE_CODE_REQUIRED);
        }

        @Test
        @DisplayName("Whitespace code throws MS_SERVICE_CODE_REQUIRED")
        void shouldRejectBlankCode() {
            McpService service = TestFixtures.createTestMcpService();
            service.setCode("   ");

            DatiException ex = assertThrows(DatiException.class,
                () -> mcpServiceService.createMcpService(service, List.of()));
            assertThat(ex.getCode()).isEqualTo(ErrorCode.MS_SERVICE_CODE_REQUIRED);
        }

        @Test
        @DisplayName("Code with uppercase letters throws MS_SERVICE_CODE_INVALID")
        void shouldRejectUpperCase() {
            McpService service = TestFixtures.createTestMcpService();
            service.setCode("TestService");

            DatiException ex = assertThrows(DatiException.class,
                () -> mcpServiceService.createMcpService(service, List.of()));
            assertThat(ex.getCode()).isEqualTo(ErrorCode.MS_SERVICE_CODE_INVALID);
        }

        @Test
        @DisplayName("Code with special characters throws MS_SERVICE_CODE_INVALID")
        void shouldRejectSpecialChars() {
            McpService service = TestFixtures.createTestMcpService();
            service.setCode("test service!");

            DatiException ex = assertThrows(DatiException.class,
                () -> mcpServiceService.createMcpService(service, List.of()));
            assertThat(ex.getCode()).isEqualTo(ErrorCode.MS_SERVICE_CODE_INVALID);
        }

        @Test
        @DisplayName("Code with Chinese characters throws MS_SERVICE_CODE_INVALID")
        void shouldRejectChineseChars() {
            McpService service = TestFixtures.createTestMcpService();
            service.setCode("我的服务");

            DatiException ex = assertThrows(DatiException.class,
                () -> mcpServiceService.createMcpService(service, List.of()));
            assertThat(ex.getCode()).isEqualTo(ErrorCode.MS_SERVICE_CODE_INVALID);
        }

        @Test
        @DisplayName("Code starting with hyphen throws MS_SERVICE_CODE_INVALID")
        void shouldRejectLeadingHyphen() {
            McpService service = TestFixtures.createTestMcpService();
            service.setCode("-test");

            DatiException ex = assertThrows(DatiException.class,
                () -> mcpServiceService.createMcpService(service, List.of()));
            assertThat(ex.getCode()).isEqualTo(ErrorCode.MS_SERVICE_CODE_INVALID);
        }

        @Test
        @DisplayName("Code ending with hyphen throws MS_SERVICE_CODE_INVALID")
        void shouldRejectTrailingHyphen() {
            McpService service = TestFixtures.createTestMcpService();
            service.setCode("test-");

            DatiException ex = assertThrows(DatiException.class,
                () -> mcpServiceService.createMcpService(service, List.of()));
            assertThat(ex.getCode()).isEqualTo(ErrorCode.MS_SERVICE_CODE_INVALID);
        }

        @Test
        @DisplayName("Code longer than 64 chars throws MS_SERVICE_CODE_INVALID")
        void shouldRejectTooLong() {
            McpService service = TestFixtures.createTestMcpService();
            service.setCode("a".repeat(65));

            DatiException ex = assertThrows(DatiException.class,
                () -> mcpServiceService.createMcpService(service, List.of()));
            assertThat(ex.getCode()).isEqualTo(ErrorCode.MS_SERVICE_CODE_INVALID);
        }

        @Test
        @DisplayName("Existing code throws MS_SERVICE_CODE_EXISTS")
        void shouldRejectDuplicateCode() {
            McpService service = TestFixtures.createTestMcpService();
            service.setCode("duplicate-code");
            when(mcpServiceDAO.existsByCode("duplicate-code")).thenReturn(true);

            DatiException ex = assertThrows(DatiException.class,
                () -> mcpServiceService.createMcpService(service, List.of()));
            assertThat(ex.getCode()).isEqualTo(ErrorCode.MS_SERVICE_CODE_EXISTS);
        }

        @Test
        @DisplayName("Valid code creates successfully")
        void shouldAcceptValidCode() {
            McpService service = TestFixtures.createTestMcpService();
            service.setCode("my-service-01");
            when(mcpServiceDAO.existsByCode("my-service-01")).thenReturn(false);
            when(mcpServiceDAO.save(any())).thenAnswer(inv -> {
                McpServicePO po = inv.getArgument(0);
                po.setId(TestFixtures.TEST_MCP_SERVICE_ID);
                return po;
            });

            String id = mcpServiceService.createMcpService(service, List.of(TestFixtures.createTestDataScope()));
            assertThat(id).isEqualTo(TestFixtures.TEST_MCP_SERVICE_ID);
        }
    }

    @Nested
    @DisplayName("deleteMcpService - cascade delete")
    class DeleteService {

        @Test
        @DisplayName("Deletes all child tables then the service itself")
        void delete_shouldCascadeAllChildren() {
            // given
            when(mcpServiceDAO.findById(TestFixtures.TEST_MCP_SERVICE_ID))
                    .thenReturn(Optional.of(testServicePO));

            // when
            mcpServiceService.deleteMcpService(TestFixtures.TEST_MCP_SERVICE_ID);

            // then
            verify(snapshotDAO).deleteAllByServiceId(TestFixtures.TEST_MCP_SERVICE_ID);
            verify(dataScopeDAO).deleteAllByServiceId(TestFixtures.TEST_MCP_SERVICE_ID);
            verify(prebuiltToolConfigDAO).deleteAllByServiceId(TestFixtures.TEST_MCP_SERVICE_ID);
            verify(customToolDAO).deleteAllByServiceId(TestFixtures.TEST_MCP_SERVICE_ID);
            verify(promptDAO).deleteAllByServiceId(TestFixtures.TEST_MCP_SERVICE_ID);
            verify(mcpServiceDAO).deleteById(TestFixtures.TEST_MCP_SERVICE_ID);
            verify(permissionService).onResourceDeleted(
                    ResourceType.MCP_SERVICE, TestFixtures.TEST_MCP_SERVICE_ID);
        }

        @Test
        @DisplayName("Service not found throws MS_SERVICE_NOT_FOUND")
        void delete_shouldThrowWhenServiceNotFound() {
            // given
            when(mcpServiceDAO.findById(TestFixtures.TEST_MCP_SERVICE_ID)).thenReturn(Optional.empty());

            // when & then
            DatiException ex = assertThrows(DatiException.class, () ->
                    mcpServiceService.deleteMcpService(TestFixtures.TEST_MCP_SERVICE_ID));
            assertThat(ex.getCode()).isEqualTo(ErrorCode.MS_SERVICE_NOT_FOUND);
            verify(mcpServiceDAO, never()).deleteById(any());
        }
    }

    @Nested
    @DisplayName("updateMcpService - code protection")
    class CodeProtection {

        @Test
        @DisplayName("Code field is ignored on update (not modified)")
        void shouldNotUpdateCode() {
            McpServicePO existingPO = TestFixtures.createTestMcpServicePO();
            existingPO.setCode("original-code");
            when(mcpServiceDAO.findById(TestFixtures.TEST_MCP_SERVICE_ID))
                .thenReturn(Optional.of(existingPO));

            McpService update = new McpService();
            update.setName("New Name");
            update.setCode("hacked-code");  // 尝试修改 code

            mcpServiceService.updateMcpService(TestFixtures.TEST_MCP_SERVICE_ID, update);

            assertThat(existingPO.getCode()).isEqualTo("original-code");
            assertThat(existingPO.getName()).isEqualTo("New Name");
        }
    }

    @Test
    @DisplayName("Create MCP service - propagates a failed scope existence check")
    void createMcpService_propagatesScopeValidationFailure() {
        McpService service = TestFixtures.createTestMcpService();
        when(mcpServiceDAO.existsByCode(service.getCode())).thenReturn(false);
        org.mockito.Mockito.doThrow(new DatiException(ErrorCode.DS_NOT_FOUND, TestFixtures.TEST_DATASOURCE_ID))
                .when(dataScopeService).validateScopePermission(anyList());

        DatiException ex = assertThrows(DatiException.class,
                () -> mcpServiceService.createMcpService(service, List.of(TestFixtures.createTestDataScope())));
        assertThat(ex.getCode()).isEqualTo(ErrorCode.DS_NOT_FOUND);
    }

    @Test
    @DisplayName("Create MCP service - non-admin is rejected before validation")
    void createMcpService_requiresAdmin() {
        doThrow(new DatiException(ErrorCode.PERMISSION_DENIED)).when(permissionService).requireAdmin();
        McpService service = TestFixtures.createTestMcpService();

        DatiException ex = assertThrows(DatiException.class,
                () -> mcpServiceService.createMcpService(service, List.of(TestFixtures.createTestDataScope())));

        assertThat(ex.getCode()).isEqualTo(ErrorCode.PERMISSION_DENIED);
        verifyNoInteractions(mcpServiceDAO, dataScopeDAO);
    }
}
