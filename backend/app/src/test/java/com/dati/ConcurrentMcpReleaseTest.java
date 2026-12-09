package com.dati;

import com.dati.auth.authentication.User;
import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.mcp.domain.model.McpServiceSnapshot;
import com.dati.mcp.domain.service.McpServicePublishService;
import com.dati.mcp.repository.dao.McpServiceSnapshotDAO;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.time.Duration;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.Mockito.doAnswer;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:concurrent-mcp-release;MODE=MySQL;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=15000")
@ActiveProfiles("test")
class ConcurrentMcpReleaseTest {
    private static final String SERVICE = "concurrent-release";
    private static final String OWNER = "concurrent-release-owner";
    private static final String ORIGINAL_NAME = "First release name";
    private static final String DRAFT_NAME = "New draft name";
    private static final long WAIT_SECONDS = 6;

    @Autowired private JdbcTemplate jdbc;
    @Autowired private McpServicePublishService publisher;
    @MockitoSpyBean private McpServiceSnapshotDAO snapshots;

    @Test
    void concurrentPublishAndRollbackUseUniqueNumbersAndRetryFromCurrentState() throws Exception {
        createFixture();
        var original = asOwner(() -> publisher.publish(SERVICE, "Initial version"));
        assertThat(original.getVersionNumber()).isEqualTo(1);
        jdbc.update("update mcp_service set name = ? where id = ?", DRAFT_NAME, SERVICE);

        var firstRead = new CountDownLatch(1);
        var secondRead = new CountDownLatch(1);
        var letFirstFinish = new CountDownLatch(1);
        var publishingThread = new AtomicReference<Thread>();
        var publishingSession = new AtomicReference<Integer>();
        doAnswer(invocation -> {
            var max = jdbc.queryForObject(
                "select max(version_number) from mcp_service_snapshot where service_id = ?", Integer.class, SERVICE);
            if (Thread.currentThread() == publishingThread.get()) {
                publishingSession.set(jdbc.queryForObject("select session_id()", Integer.class));
                firstRead.countDown();
                assertThat(letFirstFinish.await(WAIT_SECONDS, TimeUnit.SECONDS)).isTrue();
            } else {
                secondRead.countDown();
            }
            return max;
        }).when(snapshots).findMaxVersionNumberByServiceId(SERVICE);

        McpServiceSnapshot released;
        try (var jobs = Executors.newFixedThreadPool(2)) {
            var first = jobs.submit(() -> {
                publishingThread.set(Thread.currentThread());
                return asOwner(() -> publisher.publish(SERVICE, "Current draft"));
            });
            try {
                if (!firstRead.await(WAIT_SECONDS, TimeUnit.SECONDS)) {
                    first.get();
                    throw new AssertionError("The first transaction did not reach the allocator");
                }
                var second = jobs.submit(() -> asOwner(() -> publisher.rollback(SERVICE, 1, null, "Concurrent restore")));
                awaitAllocatorContention(publishingSession.get(), secondRead);
                letFirstFinish.countDown();
                released = first.get(WAIT_SECONDS, TimeUnit.SECONDS);
                assertThat(released.getVersionNumber()).isEqualTo(2);
                var conflict = catchThrowable(() -> second.get(WAIT_SECONDS, TimeUnit.SECONDS));
                assertThat(asOwner(() -> publisher.getSnapshots(SERVICE))).extracting(McpServiceSnapshot::getVersionNumber)
                    .containsExactly(2, 1);
                assertThat(conflict).isInstanceOf(ExecutionException.class)
                    .hasCauseInstanceOf(DatiException.class)
                    .cause().isInstanceOfSatisfying(DatiException.class,
                        error -> {
                            assertThat(error.getCode()).isEqualTo(ErrorCode.MS_SERVICE_VERSION_CONFLICT);
                            assertThat(error.getCode().getStatus()).isEqualTo(409);
                        });
            } finally {
                letFirstFinish.countDown();
            }
        }

        assertThat(jdbc.queryForObject("select active_version_id from mcp_service where id = ?", String.class, SERVICE))
            .isEqualTo(released.getId());
        assertThat(jdbc.queryForObject("select name from mcp_service where id = ?", String.class, SERVICE))
            .isEqualTo(DRAFT_NAME);

        var restored = asOwner(() -> publisher.rollback(SERVICE, 1, null, "Retry on current version"));
        assertThat(restored.getVersionNumber()).isEqualTo(3);
        assertThat(restored.getContent().getServiceInfo().getName()).isEqualTo(ORIGINAL_NAME);
        assertThat(asOwner(() -> publisher.getSnapshots(SERVICE))).extracting(McpServiceSnapshot::getVersionNumber)
            .containsExactly(3, 2, 1);
    }

    private void awaitAllocatorContention(int publishingSession, CountDownLatch secondRead) {
        long deadline = System.nanoTime() + Duration.ofSeconds(WAIT_SECONDS - 1).toNanos();
        while (System.nanoTime() < deadline) {
            if (secondRead.getCount() == 0 || jdbc.queryForObject(
                "select count(*) from information_schema.sessions where blocker_id = ?", Integer.class, publishingSession) > 0) {
                return;
            }
            LockSupport.parkNanos(Duration.ofMillis(10).toNanos());
        }
        throw new AssertionError("The second transaction did not reach the allocator or wait on its service lock");
    }

    private <T> T asOwner(Callable<T> action) throws Exception {
        var user = new User();
        user.setId(OWNER);
        user.setName(OWNER);
        RequestContext.setUser(user);
        try {
            return action.call();
        } finally {
            RequestContext.clear();
        }
    }

    private void createFixture() {
        jdbc.update("""
            insert into subject (id, datasource_id, name, created_by, created_at, updated_at)
            values ('release-subject', 'release-source', 'Synthetic subject', ?, current_timestamp, current_timestamp)
            """, OWNER);
        jdbc.update("""
            insert into mcp_service (id, code, name, status, created_by, created_at, updated_at)
            values (?, ?, ?, 'DRAFT', ?, current_timestamp, current_timestamp)
            """, SERVICE, SERVICE, ORIGINAL_NAME, OWNER);
        jdbc.update("""
            insert into mcp_service_data_scope (id, service_id, scope_type, reference_id, created_at, updated_at)
            values ('release-scope', ?, 'SUBJECT', 'release-subject', current_timestamp, current_timestamp)
            """, SERVICE);
    }
}
