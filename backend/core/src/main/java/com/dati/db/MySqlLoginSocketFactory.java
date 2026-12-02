package com.dati.db;

import com.mysql.cj.conf.PropertySet;
import com.mysql.cj.protocol.StandardSocketFactory;

import java.io.Closeable;
import java.io.IOException;

/** Bounds one MySQL login attempt so the pool can replace a stalled connection within its borrow window. */
public final class MySqlLoginSocketFactory extends StandardSocketFactory {
    private static final int MAX_LOGIN_ATTEMPT_MILLIS = 7_000;

    @Override
    public <T extends Closeable> T connect(String host, int port, PropertySet properties, int loginTimeout)
            throws IOException {
        int timeout = loginTimeout > 0 ? Math.min(loginTimeout, MAX_LOGIN_ATTEMPT_MILLIS) : MAX_LOGIN_ATTEMPT_MILLIS;
        return super.connect(host, port, properties, timeout);
    }
}
