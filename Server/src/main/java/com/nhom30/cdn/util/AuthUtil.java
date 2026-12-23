package com.nhom30.cdn.util;

import com.nhom30.cdn.model.User;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;

import java.util.Arrays;

/**
 * Quản lý thông tin người dùng đăng nhập và kiểm tra phân quyền RBAC trên HttpSession.
 */
public final class AuthUtil {

    public static final String SESSION_USER = "CDN_CURRENT_USER";

    public static final String ROLE_ADMIN = "ADMIN";
    public static final String ROLE_OPERATOR = "OPERATOR";
    public static final String ROLE_VIEWER = "VIEWER";

    private AuthUtil() {
    }

    public static void setCurrentUser(HttpServletRequest req, User user) {
        HttpSession session = req.getSession(true);
        session.setMaxInactiveInterval(60 * 60); // 60 phút
        session.setAttribute(SESSION_USER, user);
    }

    public static User getCurrentUser(HttpServletRequest req) {
        HttpSession session = req.getSession(false);
        if (session == null) {
            return null;
        }
        Object obj = session.getAttribute(SESSION_USER);
        return (obj instanceof User) ? (User) obj : null;
    }

    public static boolean hasAnyRole(User user, String... allowedRoles) {
        if (user == null || user.getRoleName() == null) {
            return false;
        }
        return Arrays.stream(allowedRoles)
                .anyMatch(r -> r.equalsIgnoreCase(user.getRoleName()));
    }
}
