package com.dati.semantic.repository.po;

import com.dati.base.pojo.BasePO;
import com.dati.semantic.domain.model.AssistantMode;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.io.Serial;

/** One conversation thread, owned by its creator. Its mode is fixed when the conversation is created. */
@Setter
@Getter
@Entity
@Table(name = "assistant_session")
public class AssistantSessionPO extends BasePO {

    @Serial
    private static final long serialVersionUID = 1L;

    @Column(length = 256)
    private String title;

    @Enumerated(EnumType.STRING)
    @Column(length = 16, nullable = false)
    private AssistantMode mode;
}
