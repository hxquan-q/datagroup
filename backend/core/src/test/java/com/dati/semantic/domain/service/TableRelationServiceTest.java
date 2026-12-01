package com.dati.semantic.domain.service;

import com.dati.TestFixtures;
import com.dati.auth.authentication.User;
import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.datasource.repository.dao.ColumnInfoDAO;
import com.dati.datasource.repository.dao.DataSourceDAO;
import com.dati.datasource.repository.dao.TableForeignKeyDAO;
import com.dati.datasource.repository.po.ColumnInfoPO;
import com.dati.datasource.repository.po.DataSourcePO;
import com.dati.datasource.repository.po.TableForeignKeyPO;
import com.dati.db.DbType;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.model.ResourceType;
import com.dati.permission.domain.service.PermissionService;
import com.dati.semantic.domain.model.TableRelation;
import com.dati.semantic.repository.dao.ConceptRelationDAO;
import com.dati.semantic.repository.dao.SubjectDAO;
import com.dati.semantic.repository.dao.SubjectTableDAO;
import com.dati.semantic.repository.dao.TableRelationDAO;
import com.dati.semantic.repository.po.SubjectPO;
import com.dati.semantic.repository.po.ConceptRelationPO;
import com.dati.semantic.repository.po.SubjectTablePO;
import com.dati.semantic.repository.po.TableRelationPO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("TableRelationService unit tests")
class TableRelationServiceTest {
    @Mock private ConceptRelationDAO conceptRelationDAO;
    @Mock private TableRelationDAO tableRelationDAO;
    @Mock private SubjectDAO subjectDAO;
    @Mock private SubjectTableDAO subjectTableDAO;
    @Mock private ColumnInfoDAO columnInfoDAO;
    @Mock private DataSourceDAO dataSourceDAO;
    @Mock private TableForeignKeyDAO tableForeignKeyDAO;
    @Mock private PermissionService permissionService;
    @InjectMocks private TableRelationService service;

    @BeforeEach
    void setUp() {
        User user = new User();
        user.setId(TestFixtures.TEST_USER_ID);
        user.setName(TestFixtures.TEST_USER_ID);
        RequestContext.setUser(user);
        SubjectPO subject = new SubjectPO();
        subject.setId("subject-1");
        subject.setDatasourceId("ds-1");
        subject.setCreatedBy(TestFixtures.TEST_USER_ID);
        DataSourcePO dataSource = new DataSourcePO();
        dataSource.setId("ds-1");
        dataSource.setType(DbType.MYSQL);
        lenient().when(dataSourceDAO.findById("ds-1")).thenReturn(Optional.of(dataSource));
        lenient().when(subjectDAO.findById("subject-1")).thenReturn(Optional.of(subject));
        lenient().doAnswer(inv -> null).when(permissionService).requireCurrentUser(any(), anyString(), any(), anyString());
        lenient().when(tableRelationDAO.save(any(TableRelationPO.class))).thenAnswer(inv -> inv.getArgument(0));
        lenient().when(columnInfoDAO.existsByTableIdAndName(anyString(), anyString())).thenReturn(true);
        lenient().when(subjectTableDAO.findBySubjectIdAndTableId(anyString(), anyString()))
            .thenAnswer(inv -> Optional.of(new SubjectTablePO()));
    }

    @AfterEach
    void tearDown() { RequestContext.getContext().clear(); }

    @Test
    void blocksDeletingTableRelationReferencedByConceptRelations() {
        var join = new TableRelationPO();
        join.setSubjectId("subject-1");
        when(tableRelationDAO.findById("join")).thenReturn(Optional.of(join));
        var use = new ConceptRelationPO();
        use.setName("Contains station passes");
        when(conceptRelationDAO.findByTableRelationIdOrderByNameAscIdAsc("join")).thenReturn(List.of(use));

        assertThatThrownBy(() -> service.deleteRelation("join"))
            .isInstanceOfSatisfying(DatiException.class, error -> {
                assertThat(error.getCode()).isEqualTo(ErrorCode.SM_TABLE_RELATION_IN_USE);
                assertThat(error.getArgs()).containsExactly("Contains station passes");
            });
        verify(tableRelationDAO, never()).delete(any());
    }

    @Test
    void deletesTableRelationWithNoConceptRelations() {
        var join = new TableRelationPO();
        join.setSubjectId("subject-1");
        when(tableRelationDAO.findById("join")).thenReturn(Optional.of(join));

        service.deleteRelation("join");

        verify(tableRelationDAO).delete(join);
    }

    @Test
    @DisplayName("reading relation columns requires subject view permission")
    void readsRelationColumnsWithViewPermission() {
        service.getRelationColumns("subject-1", "fact-1");
        verify(permissionService).requireCurrentUser(ResourceType.SUBJECT, "subject-1", Permission.VIEW, TestFixtures.TEST_USER_ID);
        verify(columnInfoDAO).findByTableId("fact-1");
    }

    @Test
    @DisplayName("relation columns retain physical foreign keys independently of recommendations")
    void relationColumnsIncludePhysicalForeignKeys() {
        ColumnInfoPO linked = new ColumnInfoPO();
        linked.setName("WO_ID");
        ColumnInfoPO unlinked = new ColumnInfoPO();
        unlinked.setName("NOTE");
        TableForeignKeyPO key = new TableForeignKeyPO();
        key.setColumnName("WO_ID");
        when(columnInfoDAO.findByTableId("fact-1")).thenReturn(List.of(linked, unlinked));
        when(tableForeignKeyDAO.findByTableId("fact-1")).thenReturn(List.of(key));
        assertThat(service.getRelationColumns("subject-1", "fact-1"))
            .extracting(column -> column.getForeignKey())
            .containsExactly(true, false);
    }

    @Test
    @DisplayName("create stores a governed fact-to-dimension relation")
    void createStoresRelation() {
        TableRelation item = relation();
        TableRelation created = service.createRelation("subject-1", item);
        assertThat(created.getSubjectId()).isEqualTo("subject-1");
        assertThat(created.getCardinality()).isEqualTo("MANY_TO_ONE");
        assertThat(created.getRevision()).isEqualTo(1);
    }

    @Test
    @DisplayName("create rejects tables outside the subject")
    void createRejectsForeignTable() {
        when(subjectTableDAO.findBySubjectIdAndTableId("subject-1", "fact-1")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.createRelation("subject-1", relation()))
            .isInstanceOf(DatiException.class);
    }

    @Test
    @DisplayName("create rejects a duplicate fact-to-dimension join")
    void createRejectsDuplicateJoin() {
        TableRelation item = relation();
        TableRelationPO existing = new TableRelationPO();
        existing.setId("rel-existing");
        existing.setFactTableId("fact-1");
        existing.setFactColumn("WO_ID");
        existing.setDimensionTableId("dim-1");
        existing.setDimensionColumn("ID");
        when(tableRelationDAO.findBySubjectId("subject-1")).thenReturn(java.util.List.of(existing));

        assertThatThrownBy(() -> service.createRelation("subject-1", item))
            .isInstanceOf(DatiException.class);
    }

    @Test
    @DisplayName("create allows case-distinct columns on case-sensitive databases")
    void createAllowsCaseDistinctColumnsOnPostgres() {
        DataSourcePO postgres = new DataSourcePO();
        postgres.setId("ds-1");
        postgres.setType(DbType.POSTGRESQL);
        when(dataSourceDAO.findById("ds-1")).thenReturn(Optional.of(postgres));
        TableRelationPO existing = new TableRelationPO();
        existing.setId("rel-existing");
        existing.setFactTableId("fact-1");
        existing.setFactColumn("WO_ID");
        existing.setDimensionTableId("dim-1");
        existing.setDimensionColumn("ID");
        when(tableRelationDAO.findBySubjectId("subject-1")).thenReturn(java.util.List.of(existing));

        TableRelation created = service.createRelation("subject-1", relation());

        assertThat(created.getFactColumn()).isEqualTo("wo_id");
    }

    @Test
    @DisplayName("update rejects a duplicate join before mutating the stored relation")
    void updateRejectsDuplicateBeforeMutation() {
        TableRelationPO po = new TableRelationPO();
        po.setId("rel-1");
        po.setSubjectId("subject-1");
        po.setFactTableId("fact-1");
        po.setDimensionTableId("dim-1");
        po.setFactColumn("source_id");
        po.setDimensionColumn("id");
        TableRelationPO existing = new TableRelationPO();
        existing.setId("rel-2");
        existing.setFactTableId("fact-1");
        existing.setFactColumn("wo_id");
        existing.setDimensionTableId("dim-1");
        existing.setDimensionColumn("ID");
        when(tableRelationDAO.findById("rel-1")).thenReturn(Optional.of(po));
        when(tableRelationDAO.findBySubjectId("subject-1")).thenReturn(java.util.List.of(po, existing));
        TableRelation patch = new TableRelation();
        patch.setFactColumn("WO_ID");

        assertThatThrownBy(() -> service.updateRelation("rel-1", patch)).isInstanceOf(DatiException.class);
        assertThat(po.getFactColumn()).isEqualTo("source_id");
        assertThat(po.getDimensionColumn()).isEqualTo("id");
    }

    @Test
    @DisplayName("update increments revision and rejects unsupported cardinality")
    void updateValidatesCardinality() {
        TableRelationPO po = new TableRelationPO();
        po.setId("rel-1");
        po.setSubjectId("subject-1");
        po.setFactTableId("fact-1");
        po.setDimensionTableId("dim-1");
        po.setFactColumn("wo_id");
        po.setDimensionColumn("id");
        po.setCardinality("MANY_TO_ONE");
        po.setRevision(1);
        when(tableRelationDAO.findById("rel-1")).thenReturn(Optional.of(po));
        TableRelation patch = new TableRelation();
        patch.setCardinality("BAD");
        assertThatThrownBy(() -> service.updateRelation("rel-1", patch)).isInstanceOf(DatiException.class);
        patch.setCardinality("ONE_TO_ONE");
        TableRelation updated = service.updateRelation("rel-1", patch);
        assertThat(updated.getRevision()).isEqualTo(2);
    }

    private TableRelation relation() {
        TableRelation item = new TableRelation();
        item.setFactTableId("fact-1");
        item.setFactColumn("wo_id");
        item.setDimensionTableId("dim-1");
        item.setDimensionColumn("id");
        item.setOwner("owner");
        return item;
    }
}
