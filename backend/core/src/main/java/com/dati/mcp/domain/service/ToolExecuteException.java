package com.dati.mcp.domain.service;

import com.dati.mcp.domain.model.ToolError;

public class ToolExecuteException extends RuntimeException {

    private final ToolError error;

    public ToolExecuteException(ToolError error, Object... args) {
        super(error.format(args));
        this.error = error;
    }

    private ToolExecuteException(ToolError error, String message, ToolExecuteException cause) {
        super(message, cause);
        this.error = error;
    }

    /** Returns the same error with {@code detail} appended to the message. */
    public ToolExecuteException withDetail(String detail) {
        return new ToolExecuteException(error, getMessage() + detail, this);
    }

    public ToolError getToolError() {
        return error;
    }

    public String getErrorCategory() {
        return error.getCategory();
    }
}
