package pkqb.interceptor;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;
import pkqb.auth.LoginSessions;
import pkqb.enums.UserRole;

/** 管理端权限校验。仅复用当前请求查询的身份，授权回收后下一次请求即生效。 */
@Component
public class AdminInterceptor implements HandlerInterceptor {
    /** 登录校验必须先执行，缺少身份时返回 401，非管理员返回 403。 */
    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws Exception {
        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) return true;
        var identity = (LoginSessions.Identity) request.getAttribute(LoginSessions.ATTRIBUTE);
        if (identity != null && UserRole.ADMIN.matches(identity.role())) return true;
        response.setStatus(identity == null ? HttpServletResponse.SC_UNAUTHORIZED : HttpServletResponse.SC_FORBIDDEN);
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write(identity == null ? "{\"code\":401,\"message\":\"未登录\"}"
                : "{\"code\":403,\"message\":\"无管理员权限\"}");
        return false;
    }
}
