package com.dati;

import com.dati.semantic.domain.service.SemanticIndexService;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@SpringBootTest
@ActiveProfiles("test")
class DatiApplicationTests {

    @MockitoBean
    private SemanticIndexService semanticIndexService;

    @Test
    void contextLoads() {
    }

}
