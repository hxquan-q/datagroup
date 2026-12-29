package com.dati.mcp.server.oauth;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.RequestAttributeSecurityContextRepository;
import org.springframework.security.web.savedrequest.SavedRequest;
import org.springframework.web.util.WebUtils;

import java.net.URI;
import java.util.UUID;

final class McpPersonalOAuthLoginFlow {
    private static final String FORM = McpPersonalOAuthLoginFlow.class.getName() + ".form";
    private static final String RESUME = McpPersonalOAuthLoginFlow.class.getName() + ".resume";
    static final String FORM_ID = "request_id";

    private record LoginForm(String id, String query) {
    }

    private record Resume(String query, Authentication authentication) {
    }

    private McpPersonalOAuthLoginFlow() {
    }

    static String start(HttpServletRequest request, SavedRequest saved) {
        String id = UUID.randomUUID().toString();
        String query = URI.create(saved.getRedirectUrl()).getRawQuery();
        request.getSession().setAttribute(FORM, new LoginForm(id, query));
        return id;
    }

    static void verifyForm(HttpServletRequest request) {
        var session = request.getSession(false);
        if (session == null || !(session.getAttribute(FORM) instanceof LoginForm form)
                || !form.id().equals(request.getParameter(FORM_ID))) {
            throw new BadCredentialsException("Invalid authorization form");
        }
        request.setAttribute(FORM, form);
    }

    static String resumeAfterLogin(HttpServletRequest request, Authentication authentication) {
        var session = request.getSession(false);
        var form = (LoginForm) request.getAttribute(FORM);
        synchronized (WebUtils.getSessionMutex(session)) {
            if (!form.equals(session.getAttribute(FORM))) {
                return null;
            }
            session.removeAttribute(FORM);
            session.setAttribute(RESUME, new Resume(form.query(), authentication));
            return form.query();
        }
    }

    static void authorizeOnce(HttpServletRequest request, HttpServletResponse response,
                              RequestAttributeSecurityContextRepository securityContexts) {
        var session = request.getSession(false);
        if (session == null) {
            return;
        }
        Resume resume;
        synchronized (WebUtils.getSessionMutex(session)) {
            if (!(session.getAttribute(RESUME) instanceof Resume saved)
                    || !saved.query().equals(request.getQueryString())) {
                return;
            }
            session.removeAttribute(RESUME);
            resume = saved;
        }
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(resume.authentication());
        securityContexts.saveContext(context, request, response);
    }
}
