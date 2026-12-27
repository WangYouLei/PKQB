package pkqb.service.impl;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import pkqb.support.DatabaseFixture;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

/** 验证旧数据回填及脚本重跑。真实 MySQL 执行原脚本，H2 仅适配不支持的方言。 */
class SchemaUpgradeTest extends DatabaseFixture {

    /** 保证新装库和 V3 增量升级后的表结构、唯一索引、持久化编码及中文说明保持一致。 */
    @Test
    void freshSchemaContainsEveryLearningTableAndComment() throws Exception {
        String current = new ClassPathResource("db/schema.sql").getContentAsString(StandardCharsets.UTF_8)
                .replace("\r\n", "\n");
        String upgrade = new ClassPathResource("db/migration/V4__learning_workspace.sql")
                .getContentAsString(StandardCharsets.UTF_8).replace("\r\n", "\n");
        var definitions = Pattern.compile("CREATE TABLE IF NOT EXISTS `([a-z_]+)` \\(.*?\\n\\) ENGINE=[^;]+;",
                Pattern.DOTALL).matcher(upgrade);
        var names = new java.util.HashSet<String>();
        while (definitions.find()) {
            String table = definitions.group(1);
            String ddl = definitions.group();
            assertTrue(names.add(table), "重复建表 " + table);
            assertTrue(current.contains(ddl), "新装与升级的建表定义不一致 " + table);
            ddl.lines().map(String::strip).filter(line -> line.startsWith("`") || line.startsWith(") ENGINE="))
                    .forEach(line -> assertTrue(line.matches(".*COMMENT[ =]+'[^']*[\\p{IsHan}][^']*'.*"),
                            table + " 缺少中文注释 " + line));
        }
        assertEquals(19, names.size(), "应覆盖全部 V4 新表");
    }

    /** 模拟新功能升级中断后重跑，确保保存中的私人草稿和原有班级数据均不丢失。 */
    @Test
    void learningUpgradeResumesAndReplays() throws Exception {
        String file = "db/migration/V4__learning_workspace.sql";
        String sql = new ClassPathResource(file).getContentAsString(StandardCharsets.UTF_8)
                .replaceAll("(?m)^--.*$", "").replace("SET NAMES utf8mb4;", "")
                .replaceAll(" ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='[^']*'", "");
        var tables = Pattern.compile("CREATE TABLE IF NOT EXISTS `([a-z_]+)`").matcher(sql)
                .results().map(m -> m.group(1)).toList();
        assertTrue(tables.containsAll(java.util.List.of("practice_session", "paper_draft", "question_origin", "topic_retest")));
        for (String table : tables) jdbc.execute("DROP TABLE `" + table + "`");
        if (mysql) runMysqlScript(file);
        else jdbc.execute(sql);
        jdbc.update("INSERT INTO paper_draft(id,owner_id,title,content_json) VALUES('demo',1,'草稿','{}')");
        jdbc.execute("DROP TABLE question_origin");
        if (mysql) runMysqlScript(file);
        else jdbc.execute(sql);
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM question_origin", Integer.class));
        assertEquals("草稿", jdbc.queryForObject("SELECT title FROM paper_draft WHERE id='demo'", String.class));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM practice_attempt", Integer.class));
        assertEquals(1, jdbc.queryForObject("SELECT class_id FROM `user` WHERE id=1", Integer.class));
    }

    /** 从 MySQL 条件语句提取被保护的列或索引定义。 */
    private static final Pattern GUARDED_DDL = Pattern.compile(
            "TABLE_NAME = '([^']+)' AND (COLUMN|INDEX)_NAME = '([^']+)'\\s*\\), 'SELECT 1', '(ALTER TABLE [^\\n]+)'\\);");

    /** 读入升级脚本并在当前数据库执行其中的增量定义、回填和核对语句。 */
    private int upgrade() throws Exception {
        String sql = new ClassPathResource("db/migration/V2__repair_rubric_review_and_uploads.sql")
                .getContentAsString(StandardCharsets.UTF_8).replaceAll("(?m)^--.*$", "");
        int applied = applyGuarded(sql);
        if (mysql) {
            runMysqlScript("db/migration/V2__repair_rubric_review_and_uploads.sql");
            return applied;
        }
        int create = sql.indexOf("CREATE TABLE IF NOT EXISTS");
        jdbc.execute(sql.substring(create, sql.indexOf(';', create))
                .replaceAll(" ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='[^']*'", ""));
        jdbc.execute(sql.substring(sql.indexOf("UPDATE `user`")));
        return applied;
    }

    /** 统计执行前缺少的列和索引。在 H2 下将条件 DDL 适配为可执行语法。 */
    private int applyGuarded(String sql) {
        var changes = GUARDED_DDL.matcher(sql);
        int applied = 0;
        while (changes.find()) {
            boolean column = changes.group(2).equals("COLUMN");
            String catalog = column ? "columns" : mysql ? "statistics" : "indexes";
            String name = column ? "column_name" : "index_name";
            int count = jdbc.queryForObject("SELECT COUNT(*) FROM information_schema." + catalog
                    + " WHERE table_schema=" + (mysql ? "DATABASE()" : "CURRENT_SCHEMA")
                    + " AND table_name=? AND " + name + "=?",
                    Integer.class, changes.group(1), changes.group(3));
            if (count == 0) {
                if (mysql) {
                    applied++;
                    continue;
                }
                String ddl = changes.group(4).replace("''", "'")
                        .replaceFirst("ALTER TABLE (.+) ADD UNIQUE KEY (\\w+) ", "CREATE UNIQUE INDEX $2 ON $1 ")
                        .replaceFirst("ALTER TABLE (.+) ADD KEY (\\w+) ", "CREATE INDEX $2 ON $1 ");
                jdbc.execute(ddl);
                applied++;
            }
        }
        return applied;
    }

    /** 兼容 V2 后的存量表，模拟按顺序补齐新增列、唯一约束及三张新表。 */
    private int upgradeV3() throws Exception {
        String sql = new ClassPathResource("db/migration/V3__durable_tasks_and_snapshots.sql")
                .getContentAsString(StandardCharsets.UTF_8).replaceAll("(?m)^--.*$", "");
        int applied = applyGuarded(sql);
        if (mysql) {
            runMysqlScript("db/migration/V3__durable_tasks_and_snapshots.sql");
            return applied;
        }
        int create = sql.indexOf("CREATE TABLE IF NOT EXISTS");
        jdbc.execute(sql.substring(create, sql.indexOf("SELECT id AS admission_id"))
                .replaceAll(" ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='[^']*'", ""));
        return applied;
    }

    /** 旧记录不伪造版本或资源快照，重复升级保留已有任务及锁行。 */
    @Test
    void durableUpgradeReplaysAndPreservesUnknownVersions() throws Exception {
        for (String table : new String[]{"wrong_attempt", "processing_task", "upload_admission"}) {
            jdbc.execute("DROP TABLE " + table);
        }
        for (String name : new String[]{"uk_user_active_name", "uk_user_active_student_no", "uk_file_rubric_owner"}) {
            // H2 把建表语句中的 UNIQUE KEY 解析为约束，并给底层索引另取名称。
            jdbc.execute("ALTER TABLE " + (name.startsWith("uk_user") ? "user" : "file") + (mysql ? " DROP INDEX " : " DROP CONSTRAINT ") + name);
        }
        for (String column : new String[]{"user.active_username", "user.active_student_no", "user.model_config_version", "user.auth_version",
                "file.source_version", "file.export_active", "wrong_question.source_version", "wrong_question.resource_snapshot_json",
                "notification.task_id"}) {
            jdbc.execute("ALTER TABLE " + column.replace(".", " DROP COLUMN "));
        }
        jdbc.update("INSERT INTO file(user_id,rubric_id,file_name,minio_key) VALUES(1,2,'old','key')");
        assertEquals(12, upgradeV3());
        assertEquals(0L, jdbc.queryForObject("SELECT auth_version FROM user WHERE id=1", Long.class));
        assertNull(jdbc.queryForObject("SELECT source_version FROM file", Long.class));
        assertEquals(0L, jdbc.queryForObject("SELECT model_config_version FROM user WHERE id=1", Long.class));
        jdbc.update("INSERT INTO wrong_attempt(user_id, attempt_id, request_digest) VALUES(1,'key','digest')");
        assertEquals(0, upgradeV3());
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM upload_admission", Integer.class));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM wrong_attempt", Integer.class));
        assertThrows(org.springframework.dao.DuplicateKeyException.class, () ->
                jdbc.update("INSERT INTO file(user_id,rubric_id,file_name,minio_key) VALUES(1,2,'dup','dup')"));
        assertThrows(org.springframework.dao.DuplicateKeyException.class, () ->
                jdbc.update("UPDATE user SET student_no='001' WHERE id=2"));
        jdbc.update("UPDATE user SET deleted=1 WHERE id=1");
        assertEquals(1, jdbc.update("UPDATE user SET student_no='001' WHERE id=2"));
    }

    /** 模拟缺少 V1 和 V2 的旧环境，两次升级结果一致，未知归属与主动分享保持原状。 */
    @Test
    void backfillsWithoutOverwritingNewerKeysOrPublicShares() throws Exception {
        for (String index : new String[]{"idx_rubric_class", "idx_question_order", "idx_file_cleanup",
                "idx_wrong_page", "idx_file_owner", "idx_models_user_channel"}) {
            String table = switch (index) {
                case "idx_rubric_class" -> "rubric";
                case "idx_question_order" -> "question";
                case "idx_wrong_page" -> "wrong_question";
                case "idx_models_user_channel" -> "models";
                default -> "file";
            };
            jdbc.execute("DROP INDEX " + index + (mysql ? " ON `" + table + "`" : ""));
        }
        jdbc.execute("DROP TABLE user_api_key");
        jdbc.execute("ALTER TABLE models DROP COLUMN model_channel");
        jdbc.execute("ALTER TABLE models DROP COLUMN multi_model");
        jdbc.execute("ALTER TABLE models DROP COLUMN enable_thinking");
        jdbc.execute("ALTER TABLE user DROP COLUMN model_channel");
        jdbc.execute("ALTER TABLE rubric DROP COLUMN class_id");
        jdbc.execute("ALTER TABLE rubric DROP COLUMN question_version");
        jdbc.execute("ALTER TABLE wrong_question DROP COLUMN consecutive_correct");
        jdbc.execute("ALTER TABLE file " + (mysql ? "DROP INDEX " : "DROP CONSTRAINT ") + "uk_file_rubric_owner");
        jdbc.execute("ALTER TABLE file DROP COLUMN export_active");
        jdbc.execute("ALTER TABLE file DROP COLUMN processing_status");
        jdbc.update("UPDATE user SET api_key='legacy-placeholder' WHERE id=1");
        jdbc.update("INSERT INTO rubric(id,title,class_name,create_id,is_private) VALUES "
                + "(1,'公开文件的私有来源','一班',1,1),(2,'历史班名','旧班名',1,0)");
        jdbc.update("INSERT INTO file(user_id,rubric_id,file_name,minio_key,is_private) VALUES(1,1,'a.html','key',0)");
        jdbc.update("INSERT INTO wrong_question(user_id,question_id,rubric_id,question_type,interval_days,"
                + "next_review_date,mastery_level,correct_count) VALUES(1,1,1,'calculation',578,?,2,10)",
                LocalDate.now().plusDays(578));
        assertEquals(14, upgrade());
        assertEquals("legacy-placeholder", jdbc.queryForObject("SELECT api_key FROM user_api_key", String.class));
        jdbc.update("UPDATE user_api_key SET api_key='newer-placeholder'");
        assertEquals(0, upgrade());
        assertEquals("newer-placeholder", jdbc.queryForObject("SELECT api_key FROM user_api_key", String.class));
        assertEquals(1, jdbc.queryForObject("SELECT class_id FROM rubric WHERE id=1", Integer.class));
        assertNull(jdbc.queryForObject("SELECT class_id FROM rubric WHERE id=2", Integer.class));
        assertEquals(0, jdbc.queryForObject("SELECT is_private FROM file", Integer.class));
        assertEquals(1, jdbc.queryForObject("SELECT processing_status FROM file", Integer.class));
        assertEquals(30, jdbc.queryForObject("SELECT interval_days FROM wrong_question", Integer.class));
        assertEquals(10, jdbc.queryForObject("SELECT correct_count FROM wrong_question", Integer.class));
        assertEquals(0, jdbc.queryForObject("SELECT consecutive_correct FROM wrong_question", Integer.class));
        assertEquals(LocalDate.now().plusDays(30), jdbc.queryForObject("SELECT next_review_date FROM wrong_question",
                LocalDate.class));
    }
}
