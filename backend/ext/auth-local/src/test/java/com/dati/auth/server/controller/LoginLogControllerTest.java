package com.dati.auth.server.controller;

import com.dati.auth.repository.dao.LoginLogRepository;
import com.dati.auth.repository.po.LoginLogPO;
import com.dati.base.pojo.PageReq;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("LoginLogController tests")
class LoginLogControllerTest {

    @Mock
    private LoginLogRepository loginLogRepository;

    @InjectMocks
    private LoginLogController controller;

    @Test
    @DisplayName("Lists login logs newest first with id as the tie-breaker for equal timestamps")
    void listOrdersByCreatedAtThenIdDescending() {
        when(loginLogRepository.findAll(any(Specification.class), any(Pageable.class)))
                .thenReturn(Page.<LoginLogPO>empty());

        controller.list(null, null, null, null, new PageReq());

        ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
        verify(loginLogRepository).findAll(any(Specification.class), pageable.capture());
        assertThat(pageable.getValue().getSort().toList())
                .containsExactly(Sort.Order.desc("createdAt"), Sort.Order.desc("id"));
    }
}
