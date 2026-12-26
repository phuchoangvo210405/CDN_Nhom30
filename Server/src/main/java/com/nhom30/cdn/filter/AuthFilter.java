package com.nhom30.cdn.filter;

import com.nhom30.cdn.model.User;
import com.nhom30.cdn.util.AuthUtil;
import com.nhom30.cdn.util.JsonUtil;
import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.annotation.WebFilter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;

/**
 * Filter kiểm tra đăng nhập (401) và phân quyền RBAC (403) cho mọi REST API /api/*.
 */
@WebFilter("/api/*")
public class AuthFilter implements Filter {

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {

        HttpServletRequest req = (HttpServletRequest) request;
        HttpServletResponse resp = (HttpServletResponse) response;
        req.setCharacterEncoding("UTF-8");

        String path = req.getRequestURI().substring(req.getContextPath().length());
        String method = req.getMethod().toUpperCase();

        // Cho phép gọi API đăng nhập / đăng xuất mà không cần session
        if (path.equals("/api/auth/login") || path.equals("/api/auth/logout")) {
            chain.doFilter(request, response);
            return;
        }

        User user = AuthUtil.getCurrentUser(req);
        if (user == null) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_UNAUTHORIZED, "Chưa đăng nhập");
            return;
        }

        // Ma trận phân quyền RBAC
        if (path.startsWith("/api/users")) {
            if (!AuthUtil.hasAnyRole(user, AuthUtil.ROLE_ADMIN)) {
                JsonUtil.sendError(resp, HttpServletResponse.SC_FORBIDDEN, "Chỉ ADMIN mới được quản lý tài khoản");
                return;
            }
        } else if (path.startsWith("/api/nodes") && !method.equals("GET")) {
            if (!AuthUtil.hasAnyRole(user, AuthUtil.ROLE_ADMIN)) {
                JsonUtil.sendError(resp, HttpServletResponse.SC_FORBIDDEN, "Chỉ ADMIN mới được quản lý Edge Node");
                return;
            }
        } else if ((path.startsWith("/api/contents") || path.startsWith("/api/alerts")) && !method.equals("GET")) {
            if (!AuthUtil.hasAnyRole(user, AuthUtil.ROLE_ADMIN, AuthUtil.ROLE_OPERATOR)) {
                JsonUtil.sendError(resp, HttpServletResponse.SC_FORBIDDEN, "Tài khoản VIEWER không có quyền thao tác");
                return;
            }
        }

        chain.doFilter(request, response);
    }
}
