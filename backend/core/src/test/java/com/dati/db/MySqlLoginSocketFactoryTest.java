package com.dati.db;

import com.mysql.cj.conf.DefaultPropertySet;
import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.sql.SQLException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MySqlLoginSocketFactoryTest {

    @Test
    void capsLoginWithoutChangingTheEstablishedConnectionTimeout() throws Exception {
        try (var server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            var factory = new MySqlLoginSocketFactory();
            try (Socket client = factory.connect(server.getInetAddress().getHostAddress(), server.getLocalPort(),
                    new DefaultPropertySet(), 0)) {
                client.setSoTimeout(12_000);
                factory.beforeHandshake();
                assertTrue(client.getSoTimeout() > 0 && client.getSoTimeout() <= 7_000);
                factory.afterHandshake();
                assertEquals(12_000, client.getSoTimeout());
            }
        }
    }

    @Test
    void givesTheQueryPoolTimeToReplaceAConnectionThatNeverGreets() throws Exception {
        try (var server = new ServerSocket(0, 2, InetAddress.getByName("127.0.0.1"))) {
            server.setSoTimeout(9_000);
            var connector = new JdbcConnector("jdbc:mysql://127.0.0.1:" + server.getLocalPort()
                    + "/test?socketFactory=" + MySqlLoginSocketFactory.class.getName(), "test", "");
            var caller = Thread.ofVirtual().start(() -> {
                try (var ignored = HikariPoolManager.getQueryConnection("stalled-mysql-login", connector)) {
                    // The test server never completes a login.
                } catch (SQLException expected) {
                    // The test interrupts the borrow after observing the replacement socket.
                }
            });
            try (Socket first = server.accept()) {
                first.setSoTimeout(8_500);
                assertEquals(-1, first.getInputStream().read(), "The timed-out login closes its socket");
                try (Socket replacement = server.accept()) {
                    assertTrue(caller.isAlive(), "The same borrower is still waiting");
                }
            } finally {
                caller.interrupt();
                caller.join(2_000);
                HikariPoolManager.close(connector);
            }
        }
    }
}
