package pkqb.support;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import com.baomidou.mybatisplus.core.toolkit.GlobalConfigUtils;
import org.apache.ibatis.mapping.Environment;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.transaction.support.TransactionTemplate;
import pkqb.config.MybatisPlusConfig;
import pkqb.mapper.*;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import javax.sql.DataSource;

/** 每个用例使用独立测试库和生产 Mapper。默认使用 H2，可显式选择本机专用 MySQL 测试账号，不读取应用连接配置。 */
public abstract class DatabaseFixture {

    /** 用于检查落库值和构造历史数据。 */
    protected JdbcTemplate jdbc;
    /** 使用同一数据源管理 Mapper 的事务。 */
    protected TransactionTemplate transactions;
    /** 与生产环境一致的分页和字段填充配置。 */
    private SqlSessionTemplate sessions;

    /** 只有显式启用测试参数才走真实 MySQL 方言。 */
    protected final boolean mysql = Boolean.getBoolean("pkqb.test.mysql");
    /** 只在成功创建独占测试库后赋值，避免清理其他数据库。 */
    private String ownedDatabase;
    /** 仅用于新建和释放本用例的临时库。 */
    private JdbcTemplate testAdmin;

    /** 默认内存数据库兼容 MySQL，真实环境必须为固定本机地址和专用测试账号。 */
    private DataSource dataSource() {
        if (!mysql) {
            JdbcDataSource source = new JdbcDataSource();
            source.setURL("jdbc:h2:mem:" + UUID.randomUUID()
                    + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;NON_KEYWORDS=USER,CLASS,FILE,TYPE,VALUE;DB_CLOSE_DELAY=-1");
            return source;
        }
        int port = Integer.parseInt(System.getenv("PKQB_TEST_MYSQL_PORT"));
        String password = System.getenv("PKQB_TEST_MYSQL_PASSWORD");
        if (port < 1 || port > 65535 || password == null || password.isBlank()) {
            throw new IllegalArgumentException("请配置独立的本地 MySQL 测试端口及口令");
        }
        String prefix = "jdbc:mysql://127.0.0.1:" + port + "/";
        String options = "?characterEncoding=UTF-8&connectionTimeZone=Asia/Shanghai&connectTimeout=3000";
        testAdmin = new JdbcTemplate(new DriverManagerDataSource(prefix + options, "pkqb_fixture", password));
        String database = "pkqb_test_" + UUID.randomUUID().toString().replace("-", "");
        testAdmin.execute("CREATE DATABASE `" + database + "` CHARACTER SET utf8mb4");
        ownedDatabase = database;
        return new DriverManagerDataSource(prefix + database + options, "pkqb_fixture", password);
    }

    /** 在同一条连接上按原顺序执行整个脚本，保留 MySQL 会话变量及 PREPARE 的语义。 */
    protected void runMysqlScript(String resource) {
        if (!mysql || ownedDatabase == null) throw new IllegalStateException("需要独立 MySQL 测试库");
        var scripts = new ResourceDatabasePopulator(new ClassPathResource(resource));
        scripts.setSqlScriptEncoding(StandardCharsets.UTF_8.name());
        scripts.execute(java.util.Objects.requireNonNull(jdbc.getDataSource()));
    }

    /** 创建两个班级和三个账号，仅在 H2 测试中剥离不支持的 MySQL 存储选项。 */
    @BeforeEach
    protected void createDatabase() throws IOException {
        DataSource source = dataSource();
        jdbc = new JdbcTemplate(source);
        if (mysql) {
            runMysqlScript("db/schema.sql");
        } else {
            String schema = new ClassPathResource("db/schema.sql").getContentAsString(StandardCharsets.UTF_8)
                    .replace("SET NAMES utf8mb4;", "")
                    .replaceAll(" ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='[^']*'", "");
            jdbc.execute(schema);
        }
        jdbc.update("INSERT INTO class(id,class_name) VALUES(1,'一班'),(2,'二班')");
        jdbc.update("INSERT INTO user(id,username,password_hash,student_no,class_id) VALUES "
                + "(1,'甲','test','001',1),(2,'乙','test','002',1),(3,'丙','test','003',2)");

        MybatisConfiguration config = new MybatisConfiguration();
        config.setEnvironment(new Environment("test", new SpringManagedTransactionFactory(), source));
        config.setMapUnderscoreToCamelCase(true);
        MybatisPlusConfig production = new MybatisPlusConfig();
        config.addInterceptor(production.mybatisPlusInterceptor());
        GlobalConfigUtils.getGlobalConfig(config).setMetaObjectHandler(production.metaObjectHandler());
        List.of(ProcessingTaskMapper.class, ClassMapper.class, UserMapper.class, RubricMapper.class, QuestionMapper.class,
                QuestionResourceMapper.class, FileMapper.class, WrongQuestionMapper.class,
                ModelsMapper.class, UserApiKeyMapper.class, NotificationMapper.class, AuditLogMapper.class)
                .forEach(config::addMapper);
        sessions = new SqlSessionTemplate(new MybatisSqlSessionFactoryBuilder().build(config));
        transactions = new TransactionTemplate(new DataSourceTransactionManager(source));
    }

    /** 取得绑定到当前测试数据库的 Mapper。 */
    protected <T> T mapper(Class<T> type) {
        return sessions.getMapper(type);
    }

    /** 直接调用事务方法时，模拟服务代理的事务边界。 */
    protected <T> T inTransaction(Supplier<T> action) {
        return transactions.execute(status -> action.get());
    }

    /** 仅回收当前用例成功创建的临时库，不关闭外部数据库进程。 */
    @AfterEach
    protected void closeDatabase() {
        if (!mysql) {
            if (jdbc != null) jdbc.execute("SHUTDOWN");
        } else if (ownedDatabase != null && ownedDatabase.matches("pkqb_test_[0-9a-f]{32}")) {
            testAdmin.execute("DROP DATABASE `" + ownedDatabase + "`");
        }
    }
}
