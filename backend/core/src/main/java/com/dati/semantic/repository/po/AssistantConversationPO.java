package com.dati.semantic.repository.po;

import com.dati.base.pojo.BasePO;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

@Entity
@Table(name = "assistant_conversation", indexes = @Index(columnList = "created_by,last_activity"))
@Getter
@Setter
public class AssistantConversationPO extends BasePO {
    @Column(length = 200)
    private String title;

    @Column(name = "last_activity", nullable = false)
    private Instant lastActivity;
}
