package com.dati.semantic.repository.po;

import com.dati.base.pojo.BasePO;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.io.Serial;
import java.util.List;
import java.util.Map;

/** One user or assistant message inside an assistant session. */
@Setter
@Getter
@Entity
@Table(name = "assistant_message")
public class AssistantMessagePO extends BasePO {

    @Serial
    private static final long serialVersionUID = 1L;

    @Column(name = "session_id", nullable = false, length = 36)
    private String sessionId;

    @Column(nullable = false, length = 16)
    private String role;

    @Column(columnDefinition = "text")
    private String content;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "json")
    private List<Map<String, Object>> proposals;
}
