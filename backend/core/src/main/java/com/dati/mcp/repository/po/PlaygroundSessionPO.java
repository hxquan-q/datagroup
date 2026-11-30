package com.dati.mcp.repository.po;

import com.dati.base.pojo.BaseResourcePO;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/** One saved proving-ground conversation: the full transcript as JSON for restore. */
@Getter
@Setter
@Entity
@Table(name = "playground_session")
public class PlaygroundSessionPO extends BaseResourcePO {

    private static final long serialVersionUID = 1L;

    @Column(name = "user_id", nullable = false)
    private String userId;

    @Column(name = "service_id", nullable = false)
    private String serviceId;

    @Column(name = "title")
    private String title;

    @Column(name = "transcript", columnDefinition = "CLOB")
    private String transcript;
}
