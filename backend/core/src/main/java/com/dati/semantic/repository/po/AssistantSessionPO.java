package com.dati.semantic.repository.po;

import com.dati.base.pojo.BasePO;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.io.Serial;

/** One conversation thread of the floating assistant, owned by its creator. */
@Setter
@Getter
@Entity
@Table(name = "assistant_session")
public class AssistantSessionPO extends BasePO {

    @Serial
    private static final long serialVersionUID = 1L;

    @Column(length = 256)
    private String title;
}
