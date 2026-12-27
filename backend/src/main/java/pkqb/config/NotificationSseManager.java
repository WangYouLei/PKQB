package pkqb.config;

import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import pkqb.auth.LoginSessions;

import java.io.IOException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/** 管理当前应用实例内的通知连接，断线期间的通知依旧可以从通知列表查询。 */
@Slf4j
@Component
@RequiredArgsConstructor
public class NotificationSseManager {
    /** 业务通知发送前复核凭证，避免已经退出或改密的连接继续接收数据。 */
    private final LoginSessions sessions;
    /** 按用户主键分组，同一账号可以在多台设备订阅。 */
    private final ConcurrentHashMap<Long, CopyOnWriteArrayList<Subscription>> connections = new ConcurrentHashMap<>();

    /**
     * 每个连接独立保存身份，退出一台设备不能影响另一台。
     * @param identity 登录拦截器验证的身份，不包含原始登录凭证
     * @param emitter 当前 HTTP 响应的事件发送器
     */
    private record Subscription(LoginSessions.Identity identity, SseEmitter emitter) { }

    /** 订阅时限不超过本次登录的剩余有效期，注册和移除都按用户原子更新。 */
    public SseEmitter register(LoginSessions.Identity identity) {
        var emitter = new SseEmitter(Math.max(1L, identity.expiresAt() - System.currentTimeMillis()));
        var subscription = new Subscription(identity, emitter);
        emitter.onCompletion(() -> remove(subscription));
        emitter.onTimeout(() -> remove(subscription));
        emitter.onError(error -> remove(subscription));
        connections.compute(identity.userId(), (id, current) -> {
            var list = current == null ? new CopyOnWriteArrayList<Subscription>() : current;
            list.add(subscription);
            return list;
        });
        send(subscription, SseEmitter.event().comment("connected"));
        return emitter;
    }

    /** 向目标用户仍然有效的各设备发送一条 JSON 通知，返回是否至少有一条发送成功。 */
    public boolean sendToUser(Long userId, String message) {
        var subscriptions = connections.get(userId);
        if (subscriptions == null) return false;
        boolean sent = false;
        for (var subscription : subscriptions) {
            try {
                if (!sessions.current(subscription.identity())) {
                    close(subscription);
                    continue;
                }
                sent |= send(subscription, SseEmitter.event().name("notification").data(message, MediaType.APPLICATION_JSON));
            } catch (RuntimeException ex) {
                log.warn("通知连接暂时无法核验，已跳过本次推送，userId={}，异常类型={}", userId, ex.getClass().getSimpleName());
            }
        }
        return sent;
    }

    /** 返回当前节点是否有该用户的订阅连接。 */
    public boolean isUserOnline(Long userId) {
        return connections.containsKey(userId);
    }

    /** 返回当前节点的订阅用户数，多台设备只计算一次。 */
    public int getOnlineCount() {
        return connections.size();
    }

    /** 发送失败只移除索引，网络断开时由容器收尾异步请求。 */
    private boolean send(Subscription subscription, SseEmitter.SseEventBuilder event) {
        try {
            subscription.emitter().send(event);
            return true;
        } catch (IOException | IllegalStateException ex) {
            remove(subscription);
            return false;
        }
    }

    /** 只移除对应设备，保护同一时刻刚建立的其他连接。 */
    private void remove(Subscription subscription) {
        connections.computeIfPresent(subscription.identity().userId(), (id, list) -> {
            list.remove(subscription);
            return list.isEmpty() ? null : list;
        });
    }

    /** 主动结束过期订阅并清除引用。 */
    private void close(Subscription subscription) {
        remove(subscription);
        subscription.emitter().complete();
    }

    /** 心跳只发送注释，无业务内容，不为每个在线设备定时查询数据库。 */
    @Scheduled(fixedDelay = 25_000)
    public void sendHeartbeat() {
        long now = System.currentTimeMillis();
        connections.values().forEach(list -> list.forEach(subscription -> {
            if (subscription.identity().expiresAt() <= now) close(subscription);
            else send(subscription, SseEmitter.event().comment("ping"));
        }));
    }

    /** 应用停止时关闭仍然存活的连接，不保留跨实例静态状态。 */
    @PreDestroy
    public void destroy() {
        connections.values().forEach(list -> list.forEach(this::close));
    }
}
