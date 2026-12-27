package pkqb.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;
import pkqb.pojo.entity.ProcessingTaskEntity;

/** 上传任务持久化，按条件更新状态和执行编号，避免旧执行者覆盖新结果。 */
@Mapper
public interface ProcessingTaskMapper extends BaseMapper<ProcessingTaskEntity> {
    /** 只在登记短事务中锁住容量检查，确保多个实例不能同时占用最后一个名额。 */
    @Select("SELECT id FROM upload_admission WHERE id=1 FOR UPDATE")
    Integer lockAdmission();

    /** 统计当前占用的名额及原件总字节数，不读取任何题目结果。 */
    @Select("SELECT COUNT(*) AS slots, COALESCE(SUM(file_size),0) AS bytesUsed FROM processing_task "
            + "WHERE status IN ('RECEIVING','QUEUED','RUNNING')")
    Capacity capacity();

    /** @param slots 已使用的接收及执行名额 @param bytesUsed 在途原件总字节数 */
    record Capacity(long slots, long bytesUsed) { }
}
