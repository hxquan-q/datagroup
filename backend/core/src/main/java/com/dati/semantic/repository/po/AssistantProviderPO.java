package com.dati.semantic.repository.po;

import com.dati.base.pojo.BaseResourcePO;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.ColumnDefault;

import java.io.Serial;

/** An OpenAI-compatible model provider the assistant can use. */
@Setter
@Getter
@Entity
@Table(name = "assistant_provider")
public class AssistantProviderPO extends BaseResourcePO {

    @Serial
    private static final long serialVersionUID = 1L;

    @Column(name = "base_url", nullable = false, length = 512)
    private String baseUrl;

    @Column(name = "api_key", length = 2048)
    private String apiKey;

    @ColumnDefault("true")
    private Boolean enabled = true;
}
