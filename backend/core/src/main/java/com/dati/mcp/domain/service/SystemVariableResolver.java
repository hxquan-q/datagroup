package com.dati.mcp.domain.service;

import com.dati.auth.authentication.User;
import com.dati.base.RequestContext;
import com.dati.common.SystemVariableNames;
import com.dati.common.template.HandlebarsStyleParser;
import com.dati.mcp.domain.model.ToolError;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Resolves built-in system parameters (_user.id, _user.name, _user.display_name, _now, _date)
 * from server-side security context (RequestContext) and system clock.
 */
@Component
public class SystemVariableResolver {

    // Keep in sync with frontend SYSTEM_VARIABLES in template-completions.ts
    public static final Set<String> SYSTEM_VARIABLES = SystemVariableNames.ALL;

    private static final HandlebarsStyleParser TEMPLATES = new HandlebarsStyleParser();

    /**
     * Resolves all system variables based on the current request context and system time.
     */
    public Map<String, Object> resolve() {
        Map<String, Object> vars = new HashMap<>();
        User user = RequestContext.getUser();
        if (user != null) {
            vars.put("_user.id", user.getId());
            vars.put("_user.name", user.getName());
            vars.put("_user.display_name", user.getDisplayName());
        } else {
            vars.put("_user.id", null);
            vars.put("_user.name", null);
            vars.put("_user.display_name", null);
        }

        LocalDateTime now = LocalDateTime.now();
        vars.put("_now", now.format(SystemVariableNames.NOW_FORMATTER));
        vars.put("_date", now.toLocalDate().toString());
        return vars;
    }

    /**
     * Rejects a template that reads a {@code _user} variable while the current thread serves a
     * service-key call, which identifies no user, so the template never runs with them bound to NULL.
     *
     * @param owner the tool, metric or prompt that owns the template, e.g. {@code "Tool add_expense"}
     */
    public static void requireIdentity(String owner, String template) {
        if (!RequestContext.isServiceKeyCall()) {
            return;
        }
        List<String> used = TEMPLATES.parse(template).getVariables().stream()
            .filter(SystemVariableNames.USER::contains).sorted().toList();
        if (!used.isEmpty()) {
            throw new ToolExecuteException(ToolError.USER_IDENTITY_REQUIRED,
                owner + " (template reads " + String.join(", ", used) + ")");
        }
    }

    /**
     * Checks whether the given variable name represents a system-level built-in parameter.
     */
    public static boolean isSystemVariable(String name) {
        if (name == null) {
            return false;
        }
        return SYSTEM_VARIABLES.contains(name);
    }
}
