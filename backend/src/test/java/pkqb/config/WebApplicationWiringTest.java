package pkqb.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.EnableAspectJAutoProxy;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import pkqb.enums.UserRole;
import pkqb.mapper.AuditLogMapper;
import pkqb.mapper.ClassMapper;
import pkqb.mapper.FileMapper;
import pkqb.mapper.ModelsMapper;
import pkqb.mapper.NotificationMapper;
import pkqb.mapper.ProcessingTaskMapper;
import pkqb.mapper.QuestionMapper;
import pkqb.mapper.QuestionResourceMapper;
import pkqb.mapper.RubricMapper;
import pkqb.mapper.UserApiKeyMapper;
import pkqb.mapper.UserMapper;
import pkqb.mapper.WrongQuestionMapper;
import pkqb.pojo.entity.ClassEntity;
import pkqb.pojo.entity.UserEntity;
import pkqb.service.OssService;
import pkqb.util.JwtUtil;
import redis.clients.jedis.JedisPooled;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 在内存中装配实际 Web 层、业务组件、切面及模型路由，不开启监听端口、调度器或外部连接。 */
@SpringJUnitWebConfig(WebApplicationWiringTest.OfflineWeb.class)
@TestPropertySource(properties = {
        "jwt.secret=offline-integration-test-signing-key-0000000",
        "jwt.expiration=60000",
        "spring.ai.dashscope.api-key=offline",
        "spring.ai.dashscope.chat.options.model=offline",
        "spring.ai.dashscope.chat.options.localhost-max-tokens=512",
        "spring.ai.dashscope.chat.options.personal-max-tokens=512"
})
@MockBean({AuditLogMapper.class, ClassMapper.class, FileMapper.class, ModelsMapper.class, NotificationMapper.class,
        ProcessingTaskMapper.class, QuestionMapper.class, QuestionResourceMapper.class, RubricMapper.class,
        UserApiKeyMapper.class, UserMapper.class, WrongQuestionMapper.class, PlatformTransactionManager.class,
        org.springframework.jdbc.core.JdbcTemplate.class, OssService.class, ChatModel.class, VectorStore.class, JedisPooled.class, StringRedisTemplate.class})
class WebApplicationWiringTest {

    /** 与字符串模板并存，保留登录服务的泛型注入约束。 */
    @MockBean
    private RedisTemplate<String, Object> redisTemplate;

    /** 仅导入业务相关配置，避免扫描启动类后自动初始化数据源和定时任务。 */
    @TestConfiguration(proxyBeanMethods = false)
    @EnableWebMvc
    @EnableAspectJAutoProxy(proxyTargetClass = true)
    @EnableTransactionManagement(proxyTargetClass = true)
    @ComponentScan(basePackages = "pkqb", excludeFilters = @ComponentScan.Filter(Configuration.class))
    @Import({WebConfig.class, ReactAgentConfig.class})
    static class OfflineWeb {
        /** 业务层使用真实 JSON 编解码器。 */
        @Bean
        ObjectMapper objectMapper() {
            return new ObjectMapper().findAndRegisterModules();
        }

        /** 显式事务入口保留真实模板，数据库操作由测试替身接管。 */
        @Bean
        TransactionTemplate transactionTemplate(PlatformTransactionManager manager) {
            return new TransactionTemplate(manager);
        }
    }

    /** 同一凭证在班级查询、管理端鉴权和改密失效后都应遵守当前身份。 */
    @Test
    void routesUseCurrentIdentityAndClass(@Autowired WebApplicationContext context,
                                          @Autowired UserMapper users, @Autowired ClassMapper classes,
                                          @Autowired JwtUtil tokens) throws Exception {
        var mvc = MockMvcBuilders.webAppContextSetup(context).build();
        String route = "/api/rubric/share-class";
        mvc.perform(get(route)).andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value(401));

        var student = new UserEntity();
        student.setClassId(23);
        var classroom = new ClassEntity();
        classroom.setId(23);
        classroom.setClassName("测试班");
        when(users.activeIdentity(7L)).thenReturn(new UserMapper.LoginIdentity("学生", UserRole.USER.code(), 3L));
        when(users.selectById(7L)).thenReturn(student);
        when(classes.selectById(23)).thenReturn(classroom);
        String token = tokens.generateToken(7L, "旧昵称", 3L);
        mvc.perform(get(route).header("token", token)).andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200)).andExpect(jsonPath("$.data.id").value(23))
                .andExpect(jsonPath("$.data.className").value("测试班"));
        mvc.perform(get("/api/admin/user/page").header("token", token)).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));

        when(users.activeIdentity(7L)).thenReturn(new UserMapper.LoginIdentity("学生", UserRole.USER.code(), 4L));
        mvc.perform(get(route).header("token", token)).andExpect(status().isUnauthorized());
    }
}
