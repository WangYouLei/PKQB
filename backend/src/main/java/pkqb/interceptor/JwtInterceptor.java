package pkqb.interceptor;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;
import pkqb.auth.LoginSessions;

/** 校验每次受保护请求并向业务接口提供当前有效的账号身份。 */
@Component
@RequiredArgsConstructor
public class JwtInterceptor implements HandlerInterceptor {
    /** 统一处理登录、退出及密码变更后的凭证失效。 */
    private final LoginSessions sessions;

    /** 预检请求直接放行，认证失败按既有约定返回 HTTP 401 和 JSON 错误。 */
    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws Exception {
        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) return true;
        var identity = sessions.authenticate(request);
        if (identity == null) {
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            response.setContentType("application/json;charset=UTF-8");
            response.getWriter().write("{\"code\":401,\"message\":\"未登录或token已过期\"}");
            return false;
        }
        request.setAttribute(LoginSessions.ATTRIBUTE, identity);
        request.setAttribute("userId", identity.userId());
        request.setAttribute("username", identity.username());
        return true;
    }
}
